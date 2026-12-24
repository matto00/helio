package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaCharge, SchemaReadLimits, SourceReadLimits}

import java.util.concurrent.{ScheduledFuture, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicLong}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Success
import scala.util.control.NonFatal

/** HEL-2215 D3e: the units one HTTP request has open (a converse hop runs its tool calls concurrently). Only the request's first unit, opened while
 *  the request holds nothing, may wait for its up-front claim; a unit opened while a sibling is open claims without waiting (standing constraint C3). */
final class SchemaSiblings {
  private val open = new AtomicInteger(0)

  /** True when this is the request's first open unit. */
  private[connectors] def enter(): Boolean = open.getAndIncrement() == 0
  private[connectors] def leave(): Unit    = { open.decrementAndGet(); () }
}

/** One phase's sub-charge, given back to the pool once when the phase ends (D3b). */
final class SchemaPhase private[connectors] (give: () => Unit) {
  private val done = new AtomicBoolean(false)
  def release(): Unit = if (done.compareAndSet(false, true)) give()
}

/** The [[SchemaCharge]] of one inference on a [[SchemaUnit]]. */
final class UnitSchemaCharge private[connectors] (unit: SchemaUnit) extends SchemaCharge {
  private val heldTotal = new AtomicLong(0L)

  def around[A](columns: Int, columnNameChars: Long)(build: => A): Either[String, A] = {
    val peak = SchemaReadLimits.buildBytes(columns, columnNameChars)
    val held = SchemaReadLimits.heldBytes(columns, columnNameChars)
    unit.charge(peak).map { _ =>
      try {
        val a = build
        unit.giveBack(peak - held) // the build peak is always above the at-rest part: swap the one for the other, no second acquisition
        heldTotal.addAndGet(held)
        a
      } catch { case t: Throwable => unit.giveBack(peak); throw t }
    }
  }

  /** Gives the held part back (a dry-run or check phase ended); once. */
  def release(): Unit = unit.giveBack(heldTotal.getAndSet(0L))
}

/** HEL-2215 D3: the request a unit belongs to: when it started (`System.nanoTime`) and how long its route may run. The unit's up-front wait is counted from
 *  `startNanos`, so a unit opened late (a refinement's preview after its model call) is refused busy before the request timeout. */
final case class RequestWindow(startNanos: Long, timeout: FiniteDuration)

object RequestWindow {

  /** Pekko's default `request-timeout`, which every route but converse runs under. */
  val DefaultTimeout: FiniteDuration = 20.seconds

  /** A request that starts now (the call is the request's entry). A caller that opens its unit late captures this at ITS entry and passes it on. */
  def starting(timeout: FiniteDuration = DefaultTimeout): RequestWindow = RequestWindow(System.nanoTime(), timeout)
}

object SchemaUnit {

  /** The converse route's own request timeout (HEL-2038); `AssistantConversationRoutes.DefaultConverseRequestTimeout` is this value. */
  val ConverseRequestTimeout: FiniteDuration = 270.seconds

  /** D4: no charge outlives this: the request timeout (20 s) plus the 60 s send deadline. */
  val MaxOpen: FiniteDuration = 80.seconds

  /** D4a: the user's open units, a NEW instance keyed by the calling user (not the connector-owner slots of `DefaultReadPools`). */
  lazy val userSlots: PrincipalSlots = new PrincipalSlots(SourceReadLimits.PerPrincipalSlots)
}

/** HEL-2215 D3: the request-scoped, lazily opened unit every REST inference charges its column list to, over a [[RowsHold]] on the source rows pool.
 *  [[open]] takes the small up-front claim (the only acquisition that may wait, bounded by the request's own timeout); every later charge, phase
 *  charge, SQL claim and in-request run claim is non-waiting (C3). [[close]] is idempotent and also runs at [[SchemaUnit.MaxOpen]] on its own. */
final class SchemaUnit(
    pool: WeightedReadPool,
    principal: String,
    slots: PrincipalSlots,
    siblings: SchemaSiblings,
    window: RequestWindow = RequestWindow.starting(),
    waitCap: FiniteDuration = SourceReadLimits.SourceRowsRequestWaitSeconds.seconds,
    maxOpen: FiniteDuration = SchemaUnit.MaxOpen
) {

  private val lock                                       = new Object
  private var opening: Option[Future[Either[String, Unit]]] = None
  private var hold: RowsHold                             = _
  private var closed                                     = false
  private var haveSlot                                   = false
  private var entered                                    = false
  private var backstop: ScheduledFuture[_]               = _
  private var charges: Vector[UnitSchemaCharge]          = Vector.empty
  private var openedAtNanos                              = 0L

  private val busy = Left(SourceReadLimits.SourceRowsBusyMessage)

  /** How long the unit may still stay open before its own backstop closes it: the whole [[SchemaUnit.MaxOpen]] until it is opened (D4). */
  def remainingOpen: FiniteDuration = lock.synchronized {
    if (openedAtNanos == 0L) maxOpen else math.max(0L, maxOpen.toNanos - (System.nanoTime() - openedAtNanos)).nanos
  }

  /** D7: the save stage's extra (`saveBytes`) is a phase sub-charge: taken before `write` starts, given back once when it completes. A pool without room
   *  for it (or a closed unit) is the busy refusal and `write` never runs. */
  def saving[A](columns: Int, columnNameChars: Long)(write: => Future[A])(implicit ec: ExecutionContext): Future[Either[String, A]] =
    phase(SchemaReadLimits.saveBytes(columns, columnNameChars)) match {
      case Left(message) => Future.successful(Left(message))
      case Right(phase) =>
        val done = try write catch { case NonFatal(e) => Future.failed(e) }
        done.transform { r => phase.release(); r }.map(Right(_))
    }

  /** The unit's first call opens it (idempotent): the per-user slot without waiting, then the up-front claim. */
  def open()(implicit ec: ExecutionContext): Future[Either[String, Unit]] = openedWith(SchemaReadLimits.SchemaClaimBytes)

  /** HEL-2239 D4: opens the unit AND charges `bytes` (the lists a response carries). A unit not yet open makes its one waiting acquisition
   *  `max(bytes, SchemaClaimBytes)` instead of the small claim; an open one takes a plain [[charge]]. More than the whole pool is too wide, without opening. */
  def openFor(bytes: Long)(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    if (bytes > pool.capacity) Future.successful(Left(SchemaReadLimits.TooWideMessage))
    else openedWith(math.max(bytes, SchemaReadLimits.SchemaClaimBytes)).map(_.flatMap(_ => charge(bytes)))

  private def openedWith(claimBytes: Long)(implicit ec: ExecutionContext): Future[Either[String, Unit]] = lock.synchronized {
    opening.getOrElse { val f = start(claimBytes); opening = Some(f); f }
  }

  /** The whole pool: a caller that admits work by a share of it (HEL-2239) measures against this. */
  def capacity: Long = pool.capacity

  /** What the unit holds from the pool now (0 until opened): the request's own charges, for a claim it takes beside the unit ([[sqlRowsClaim]]). */
  def heldBytes: Long = lock.synchronized(if (hold == null || closed) 0L else hold.heldBytes)

  private def start(claimBytes: Long)(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    if (closed) Future.successful(busy)
    else {
      openedAtNanos = System.nanoTime()
      backstop = WeightedReadPool.timer.schedule(new Runnable { def run(): Unit = close() }, maxOpen.toMillis, TimeUnit.MILLISECONDS)
      val first = siblings.enter(); entered = true
      if (!slots.acquire(principal, Duration.Zero).future.value.exists(_ == Success(true))) {
        close()
        Future.successful(Left(SourceReadLimits.PerPrincipalBusyMessage))
      } else {
        haveSlot = true
        val elapsed = (System.nanoTime() - window.startNanos).nanos
        val wait    = if (first) (window.timeout - 1.second - elapsed).min(waitCap).max(Duration.Zero) else Duration.Zero
        val h       = new RowsHold(pool, ClaimBudget.perClaim(wait))
        lock.synchronized { hold = h }
        h.claim(claimBytes).map { ok =>
          if (ok) Right(()) else { close(); busy }
        }
      }
    }

  /** True once opened and until closed. */
  def isOpen: Boolean = lock.synchronized(hold != null && !closed)

  /** Charges `bytes` without waiting: larger than the whole pool is too wide, and so is (HEL-2239, own charges) one that would not fit even if the request
   *  were alone, because of what the unit already holds (a retry could not help). Otherwise a pool without room (or a closed unit) is busy. */
  def charge(bytes: Long): Either[String, Unit] = {
    val h = lock.synchronized(if (closed) null else hold)
    if (bytes > pool.capacity) Left(SchemaReadLimits.TooWideMessage)
    else if (h != null && h.grow(bytes, bytes)) Right(())
    else if (h != null && h.heldAfter(bytes) > pool.capacity) Left(SchemaReadLimits.TooWideMessage)
    else busy
  }

  /** A phase's sub-charge: [[SchemaPhase.release]] hands it back to the pool (D3b). */
  def phase(bytes: Long): Either[String, SchemaPhase] =
    charge(bytes).map { _ =>
      val h = lock.synchronized(hold)
      new SchemaPhase(() => h.giveBack(bytes))
    }

  /** D2: the building transient, charged before `f` and given back when it returns or throws. */
  def build[A](bytes: Long)(f: => A): Either[String, A] =
    phase(bytes).map { p => try f finally p.release() }

  /** D2: one inference's charge. [[UnitSchemaCharge.around]] takes the whole building peak before the list is built, and keeps only the at-rest
   *  held part when it returns; [[UnitSchemaCharge.release]] hands the held part back when the phase it served ends (D3b). */
  def schemaCharge(): UnitSchemaCharge = {
    val c = new UnitSchemaCharge(this)
    lock.synchronized { charges = charges :+ c }
    c
  }

  /** D3b: runs a phase (the apply dry run, a patch-set's `resolveChecked`, an assistant's `checkStale`) whose schemas are discarded; every inference
   *  charge made on this unit while it runs is given back when its future completes, before the next phase's charges. The phases of one request
   *  are sequential, so "since the phase began" is exactly the phase's own charges. */
  def releasingPhase[A](f: => Future[A])(implicit ec: ExecutionContext): Future[A] = {
    val mark = lock.synchronized(charges.size)
    val done = (try f catch { case NonFatal(e) => Future.failed(e) })
    done.transform { r =>
      val mine = lock.synchronized { val (keep, drop) = charges.splitAt(mark); charges = keep; drop }
      mine.foreach(_.release())
      r
    }
  }

  private var states: Vector[(SchemaPhase, Long)] = Vector.empty // each state's parsed part, and the bytes its copy keeps
  private var statesKept                          = 0L
  private var brief                               = 0L

  /** HEL-2239 D7: [[openFor]] for a list a patch-set's resolved state is built from: `kept` bytes live as long as the state does, `parsed` bytes only until
   *  the returned phase is released, which hands them back to the pool. [[releasingPhase]] gives neither back (the states live on into the apply); a
   *  caller that discards the states does, with [[discardingStates]]. */
  def openForState(kept: Long, parsed: Long)(implicit ec: ExecutionContext): Future[Either[String, SchemaPhase]] =
    openFor(kept + parsed).map(_.map { _ =>
      val part = new SchemaPhase(() => { lock.synchronized { statesKept -= parsed; brief = math.max(brief, parsed) }; surrender(parsed) })
      lock.synchronized { statesKept += kept + parsed; states = states :+ (part -> kept) }
      part
    })

  /** What the request's resolved states hold now, unreleased parsed lists included. */
  def stateBytes: Long = lock.synchronized(statesKept)

  /** HEL-2239: the largest parsed list a state charge has given back, so a set of steps can be judged whole. */
  def largestBrief: Long = lock.synchronized(brief)

  /** Runs a check whose resolved states are dropped when it ends. What they held goes back to the pool, not to the unit's claim, and [[stateBytes]] and
   *  [[largestBrief]] are what they were: whatever the request does next is judged as if the check had not run. */
  def discardingStates[A](f: => Future[A])(implicit ec: ExecutionContext): Future[A] = {
    val (mark, briefBefore) = lock.synchronized(states.size -> brief)
    val done                = (try f catch { case NonFatal(e) => Future.failed(e) })
    done.transform { r =>
      val mine = lock.synchronized { val (keep, drop) = states.splitAt(mark); states = keep; drop }
      mine.foreach { case (part, kept) =>
        part.release()
        lock.synchronized { statesKept -= kept }
        surrender(kept)
      }
      lock.synchronized { brief = briefBefore }
      r
    }
  }

  /** HEL-2239 D6: gives back the held part of every inference charged so far, for a caller that has dropped those lists and needs the room for another. */
  def releaseSchemaCharges(): Unit = {
    val mine = lock.synchronized { val all = charges; charges = Vector.empty; all }
    mine.foreach(_.release())
  }

  private[connectors] def giveBack(bytes: Long): Unit = { val h = lock.synchronized(hold); if (h != null) h.giveBack(bytes) }

  private def surrender(bytes: Long): Unit = { val h = lock.synchronized(hold); if (h != null) h.surrender(bytes) }

  /** D3c: the claim a SQL read in this request uses. Once the unit is open it never waits; before that it is today's waiting claim. */
  def sqlRowsClaim: SqlRowsClaim = if (isOpen) SqlRowsClaim(pool, () => ClaimBudget.perClaim(Duration.Zero)) else SqlRowsClaim.default

  /** [[sqlRowsClaim]], except that a unit that is not open leaves the caller's own (configured) claim in place. */
  def sqlRowsClaimOr(own: SqlRowsClaim): SqlRowsClaim = if (isOpen) sqlRowsClaim else own

  /** D3d: the budget a run started inside this request takes its group claim with: zero-wait once the unit is open. */
  def runClaimBudget(): ClaimBudget = if (isOpen) ClaimBudget.perClaim(Duration.Zero) else ClaimBudget.request()

  /** Idempotent: returns everything held, the per-user slot and the request-level sibling count. */
  def close(): Unit = {
    val (h, slot, enter, timer) = lock.synchronized {
      if (closed) (null, false, false, null)
      else { closed = true; (hold, haveSlot, entered, backstop) }
    }
    if (timer != null) timer.cancel(false)
    if (h != null) h.close()
    if (slot) slots.release(principal)
    if (enter) siblings.leave()
  }
}
