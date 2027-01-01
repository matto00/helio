package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import java.util.concurrent.TimeUnit
import scala.collection.mutable
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-1987 D5: how long one unit's waiting claim may wait. A request-bound unit shares ONE absolute deadline for every claim its request makes
 *  (the run's group claim and each secondary claim), so the waits together never pass it and the curated busy refusal reaches the client before
 *  Pekko's 20 s request timeout; a background unit waits at most its own wait per claim. A deadline already passed gives a zero wait, which
 *  `WeightedReadPool.acquire` turns into an immediate refusal. */
final class ClaimBudget private (deadline: Option[(Long, () => Long)], perClaim: FiniteDuration) {
  def remaining(): FiniteDuration = deadline.fold(perClaim) { case (at, clock) => math.max(0L, at - clock()).nanos }

  /** True for a request-bound budget (one absolute deadline shared by the request): only then is a queued root's in-unit wait bounded by it (an HTTP
   *  client is waiting). A background (per-claim) budget bounds pool acquisitions only; a queued root waits for its sibling, whose own read
   *  deadline bounds the wait (owner ruling C, 2026-12-06T10:03Z). */
  def boundsInUnitWait: Boolean = deadline.isDefined
}

object ClaimBudget {
  def requestDeadline(wait: FiniteDuration, clock: () => Long = () => System.nanoTime()): ClaimBudget =
    new ClaimBudget(Some((clock() + wait.toNanos, clock)), wait)

  def perClaim(wait: FiniteDuration): ClaimBudget = new ClaimBudget(None, wait)

  /** A request-bound unit's budget, started when the request's source work starts. */
  def request(): ClaimBudget = requestDeadline(SourceReadLimits.SourceRowsRequestWaitSeconds.seconds)

  /** A background unit's budget (scheduler, dataset-write auto-runs, Output backfill). */
  def background(): ClaimBudget = perClaim(SourceReadLimits.SourceRowsBackgroundWaitSeconds.seconds)
}

object SourceRowsPool {
  /** The per-instance pool every source read's kept rows are claimed from. A test injects its own. */
  lazy val shared: WeightedReadPool =
    new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
}

/** HEL-1987 D4, D4a: the ledger of one loader unit (a run's whole root set, or one standalone or secondary load). Standing constraint C1: the only
 *  waiting acquisition is [[claim]], made while the unit holds nothing; [[RowsAccount.charge]] never waits (granted from the unit's own free
 *  capacity or non-waiting from the pool, else refused at once), so no holder is ever part of a wait chain.
 *
 *  A GROUP (a run's root set; `group = true`) allots its claim among its roots deterministically (D4a): accounts are opened through
 *  [[claimAndOpen]] in the order the roots are started (the backend starts the file and dataset roots first, then the remote roots LARGEST CLAIM
 *  FIRST, ties by root position). A root starts when the group's free share covers its WHOLE claim (a root is never started with a fragment while
 *  a sibling is running: with a smaller share it would be refused busy for want of the sibling's slack) or when no sibling is running, in which case
 *  it takes whatever is free. It takes `min(its claim, the free share)`. A root that cannot start yet waits INSIDE the unit (not a pool
 *  acquisition, so C1 holds) for a sibling to finish, whose surplus returns to the group's free share, not to the pool. The queue is not a
 *  barrier: a smaller queued root whose whole claim fits starts ahead of a larger one that does not (owner ruling C). For a REQUEST-BOUND unit
 *  (an absolute shared deadline, [[ClaimBudget.boundsInUnitWait]]) the wait is bounded by the budget (past it the root is refused busy, so the
 *  client gets its 503 before the request timeout); for a BACKGROUND unit there is no in-unit bound: the root waits for its sibling, whose own
 *  read deadline (30 s SQL, 120 s REST paging) bounds the wait. A unit that is not a group returns a finished account's surplus to the pool at once.
 *
 *  No fragment: a root starts with less than its claim only when `running == 0`, i.e. alone in the unit, and then its share is everything the unit
 *  still has: the group claim minus what finished siblings kept, which is their real estimates. Letting a small root pass a large head does not
 *  change that: it starts only with its whole claim free.
 *
 *  No deadlock: a waiting root waits only for RUNNING siblings, which never wait (they grow by `tryGrow`, never by waiting) and end by their own read
 *  deadline, success or failure, each returning its share and draining the queue; when none is running the next waiting root starts at once. A
 *  large root is not starved by the small ones passing it: there are finitely many roots in the run, a small root runs only with its whole claim free,
 *  and the large root starts the moment `running == 0` or its claim is free. */
class RowsHold(val pool: WeightedReadPool, val budget: ClaimBudget, group: Boolean = false) { // not final: a spec spies on `grow`

  private final class Ticket(val want: Long, val promise: Promise[Option[RowsAccount]])

  private val lock                 = new Object
  private var held                 = 0L
  private var free                 = 0L
  private var closed               = false
  private var claimed              = false
  private var claimW               = 0L
  private var running              = 0
  private var pending: Acquisition = _
  private val tickets              = mutable.Queue.empty[Ticket]

  /** The one waiting acquisition: the unit's whole claim, capped at the pool capacity. A second waiting claim on a unit that holds (or is
   *  waiting) is a programming error. Completes `false` on a timeout, on close, and after close. */
  def claim(bytes: Long): Future[Boolean] = lock.synchronized {
    if (closed) Future.successful(false)
    else {
      if (claimed || pending != null) throw new IllegalStateException("a rows unit makes one waiting claim")
      val w = math.min(math.max(0L, bytes), pool.capacity)
      if (w == 0L) { claimed = true; Future.successful(true) }
      else {
        val acq = pool.acquire(w, budget.remaining())
        pending = acq
        acq.future.map { ok =>
          lock.synchronized {
            pending = null
            if (!ok) false
            else if (closed) { pool.release(w); false } // a grant that raced close is handed straight back
            else { held += w; free += w; claimW = w; claimed = true; true }
          }
        }(ExecutionContext.parasitic)
      }
    }
  }

  /** [[claim]] unless the unit already holds its (group) claim. */
  def claimIfEmpty(bytes: Long): Future[Boolean] = if (lock.synchronized(claimed)) Future.successful(true) else claim(bytes)

  /** A load's share of the unit, taken at once: up to `want` bytes of the unit's free capacity. */
  def open(want: Long): RowsAccount = lock.synchronized(take(want))

  /** The claim (unless the unit already has it) and then a load's account. With the claim already held (a group) the ticket is registered
   *  SYNCHRONOUSLY, so roots started in the backend's order take their turns in that order. `None`: the claim was refused (busy), or the wait for a
   *  sibling passed the unit's [[ClaimBudget]] (evaluation-2 CR2: a request-bound run's refusal must reach the client before the request timeout). */
  def claimAndOpen(claimBytes: Long)(implicit ec: ExecutionContext): Future[Option[RowsAccount]] =
    if (lock.synchronized(claimed)) openWhenReady(claimBytes)
    else claim(claimBytes).flatMap(ok => if (ok) openWhenReady(claimBytes) else Future.successful(None))

  private def openWhenReady(want: Long): Future[Option[RowsAccount]] = lock.synchronized {
    if (closed) Future.successful(Some(take(0L)))
    else if (canStart(want)) Future.successful(Some(take(want))) // a root that fits starts even while a larger one waits at the head (owner ruling C)
    else {
      val t = new Ticket(want, Promise[Option[RowsAccount]]())
      tickets.enqueue(t)
      if (budget.boundsInUnitWait) { // request-bound only: an HTTP client is waiting. A background unit waits for its sibling's own read deadline.
        val timeout = WeightedReadPool.timer.schedule(new Runnable {
          def run(): Unit = {
            val expired = lock.synchronized { val i = tickets.indexOf(t); if (i >= 0) { tickets.remove(i); true } else false }
            if (expired) { t.promise.trySuccess(None); drain() }
          }
        }, budget.remaining().toMillis, TimeUnit.MILLISECONDS)
        t.promise.future.onComplete(_ => timeout.cancel(false))(ExecutionContext.parasitic)
      }
      t.promise.future
    }
  }

  // A root starts when the free share covers its whole claim, or when nothing is running (so a unit can never wait for a sibling that does not exist).
  private def canStart(want: Long): Boolean = running == 0 || free >= want

  private def take(want: Long): RowsAccount = {
    val allot = if (closed) 0L else math.min(math.max(0L, want), free)
    free -= allot
    if (!closed) running += 1
    new RowsAccount(this, allot)
  }

  private def drain(): Unit = {
    val ready = mutable.ArrayBuffer.empty[(Ticket, RowsAccount)]
    lock.synchronized {
      // Queue order, but a ticket that cannot start is skipped, not a barrier: a smaller one behind it whose whole claim fits starts (owner ruling C).
      // On close every waiting root is started with an empty, refusing account.
      val it = tickets.iterator
      val started = mutable.ArrayBuffer.empty[Ticket]
      while (it.hasNext) {
        val t = it.next()
        if (closed || canStart(t.want)) { started += t; ready += ((t, if (closed) take(0L) else take(t.want))) }
      }
      started.foreach(t => tickets -= t)
    }
    ready.foreach { case (t, a) => t.promise.trySuccess(Some(a)) }
  }

  private[connectors] def grow(need: Long, fromFree: Long): Boolean = lock.synchronized {
    if (closed) false
    else {
      val fromFreeNow = math.min(math.max(0L, fromFree), free)
      val fromPool    = need - fromFreeNow
      if (fromPool > 0 && !pool.tryGrow(fromPool)) false
      else { free -= fromFreeNow; held += math.max(0L, fromPool); true }
    }
  }

  /** HEL-2346: as [[grow]], for bytes beside an account's allotment: from the free capacity first, then the pool, never waiting. Answers how
   *  much came from the free capacity, which [[repay]] takes back; `None`, with nothing changed, when there is no room. */
  private[connectors] def borrow(bytes: Long): Option[Long] = lock.synchronized {
    if (closed) None
    else {
      val fromFree = math.min(bytes, free)
      val fromPool = bytes - fromFree
      if (fromPool > 0 && !pool.tryGrow(fromPool)) None
      else { free -= fromFree; held += fromPool; Some(fromFree) }
    }
  }

  /** HEL-2346: returns borrowed bytes to where they came from. A no-op after close, which has returned everything. */
  private[connectors] def repay(toFree: Long, toPool: Long): Unit = {
    lock.synchronized {
      if (!closed) {
        free += toFree
        held -= toPool
        if (toPool > 0) pool.release(toPool)
      }
    }
    // A root that waits for the free share may fit now.
    if (toFree > 0) drain()
  }

  /** HEL-2215 D3b: a phase ends and `bytes` it charged are no longer held. The unit's claim is restored first (the claim is what the request's
   *  later non-waiting acquisitions rely on), the rest goes back to the pool at once. A no-op after close. */
  private[connectors] def giveBack(bytes: Long): Unit = {
    val toPool = lock.synchronized {
      if (closed) 0L
      else {
        val charged = math.max(0L, held - free)
        val r       = math.min(math.max(0L, bytes), charged)
        val refill  = math.min(r, math.max(0L, claimW - free))
        free += refill
        held -= (r - refill)
        r - refill
      }
    }
    if (toPool > 0) pool.release(toPool)
  }

  /** HEL-2239: `bytes` charged under the unit's claim are dropped for good. They go back to the pool, not to the claim as [[giveBack]] does, so a read
   *  the same request claims beside this unit can use them. A no-op after close. */
  private[connectors] def surrender(bytes: Long): Unit = {
    val toPool = lock.synchronized {
      if (closed) 0L
      else {
        val r = math.min(math.max(0L, bytes), math.max(0L, held - free))
        held -= r
        claimW = math.max(0L, claimW - r)
        r
      }
    }
    if (toPool > 0) pool.release(toPool)
  }

  /** An account ended with `surplus` bytes of allotment above what it charged: a group keeps them as free share for the roots still waiting,
   *  any other unit hands them back to the pool at once. */
  private[connectors] def accountEnded(surplus: Long): Unit = {
    lock.synchronized {
      if (!closed) {
        running = math.max(0, running - 1)
        if (surplus > 0) {
          if (group) free += surplus else { held -= surplus; pool.release(surplus) }
        }
      }
    }
    drain()
  }

  /** Idempotent: cancels a pending claim and returns everything held. After it every operation is refused or a no-op, and a root still waiting
   *  inside the unit is started with an empty (refusing) account. */
  def close(): Unit = {
    val (toRelease, cancel) = lock.synchronized {
      if (closed) (0L, null)
      else { closed = true; val h = held; held = 0L; free = 0L; (h, pending) }
    }
    if (cancel != null) cancel.cancel()
    if (toRelease > 0) pool.release(toRelease)
    drain()
  }

  /** Bytes the unit holds from the pool (granted and not released); for tests and evidence. */
  def heldBytes: Long = lock.synchronized(held)

  /** HEL-2239: what the unit would hold after charging `bytes` from its free capacity first: the request's own charges, which no retry can shrink. */
  def heldAfter(bytes: Long): Long = lock.synchronized(held + math.max(0L, bytes - free))
}

/** One load's account inside a [[RowsHold]]: a starting allotment and its growth. */
final class RowsAccount private[connectors] (hold: RowsHold, private var allot: Long) {

  private var used    = 0L
  private var settled = false

  // HEL-2346: a PostgreSQL read's driver bytes above its reserve, by where they came from, and the reserve kept free for the reader.
  private var aside      = 0L
  private var beyondOwn  = 0L
  private var beyondFree = 0L
  private var beyondPool = 0L

  /** Charges `bytes` of kept rows. From the allotment first, then (non-waiting) from the unit's free capacity and the pool. `false` = the pool is
   *  full right now (or the unit closed): the caller fails with the busy message and settles. */
  def charge(bytes: Long): Boolean = synchronized {
    if (settled || bytes < 0) false
    else {
      aside = 0 // HEL-2346: the first charge is the reserve that was set aside
      val need = used + beyondOwn + bytes - allot
      if (need <= 0) { used += bytes; true }
      else if (hold.grow(need, need)) { allot += need; used += bytes; true }
      else false
    }
  }

  /** HEL-2346: raises the allotment to `bytes`, without waiting. `false` = there is no room. */
  def raiseTo(bytes: Long): Boolean = synchronized {
    if (settled) false
    else {
      val need = bytes - allot
      if (need <= 0) true
      else if (hold.grow(need, need)) { allot += need; true }
      else false
    }
  }

  /** HEL-2346: keeps `bytes` of the allotment for the next [[charge]], out of reach of [[holdBeyond]]. */
  def setAside(bytes: Long): Unit = synchronized { aside = bytes }

  /** HEL-2346: makes the bytes held beside the kept rows `target`. More comes from the allotment's unused share, then the unit's free
   *  capacity, then the pool, without waiting; less goes back in the reverse order. `false` = there is no room, and nothing changed. */
  def holdBeyond(target: Long): Boolean = synchronized {
    val more = target - (beyondOwn + beyondFree + beyondPool)
    if (settled) more <= 0
    else if (more > 0) {
      val own  = math.min(more, math.max(0L, allot - used - aside - beyondOwn))
      val rest = more - own
      val free = if (rest == 0) Some(0L) else hold.borrow(rest)
      free.foreach { fromFree =>
        beyondOwn += own
        beyondFree += fromFree
        beyondPool += rest - fromFree
      }
      free.isDefined
    } else {
      val toPool = math.min(-more, beyondPool)
      val toFree = math.min(-more - toPool, beyondFree)
      beyondPool -= toPool
      beyondFree -= toFree
      beyondOwn -= -more - toPool - toFree
      if (toPool > 0 || toFree > 0) hold.repay(toFree, toPool)
      true
    }
  }

  /** HEL-2346: the bytes held beside the kept rows now. */
  def heldBeside: Long = synchronized(beyondOwn + beyondFree + beyondPool)

  /** HEL-2346: the most the unit's pool holds. */
  def poolCapacity: Long = hold.pool.capacity

  /** Ends the load: the allotment above what was charged goes back (to the group's free share, or to the pool for a single-load unit): the
   *  claim shrinks to the estimate. The charged bytes stay held until the unit closes. A no-op the second time and after close. */
  def settle(): Unit = {
    holdBeyond(0L) // HEL-2346: nothing is held beside the kept rows once the load ends
    val surplus = synchronized {
      if (settled) -1L
      else { settled = true; val s = allot - used; allot = used; s }
    }
    if (surplus >= 0) hold.accountEnded(surplus)
  }

  /** Returns `bytes` previously charged (the read no longer holds them): they become surplus that [[settle]] gives back. */
  def refund(bytes: Long): Unit = synchronized { if (!settled) used = math.max(0L, used - bytes) }

  def charged: Long = synchronized(used)
}

/** The shape of every kind's load: claim, open an account (starting once the unit's free share covers `startMin`, default one first chunk), read,
 *  settle. A null `hold` is a standalone load with its own unit on `pool` under a request budget; a given hold is the caller's unit (a run's
 *  group, or a secondary's). */
object RowsUnit {

  def run[A](hold: RowsHold, claimBytes: Long, pool: WeightedReadPool = SourceRowsPool.shared)(
      f: RowsAccount => Future[Either[String, A]]
  )(implicit ec: ExecutionContext): Future[Either[String, A]] = {
    val own  = hold == null
    val unit = if (own) new RowsHold(pool, ClaimBudget.request()) else hold
    unit.claimAndOpen(claimBytes).flatMap {
      case None =>
        if (own) unit.close()
        Future.successful(Left(SourceReadLimits.SourceRowsBusyMessage))
      case Some(acct) =>
        val out = try f(acct) catch { case e: Throwable => Future.failed(e) }
        out.transform { r => acct.settle(); if (own) unit.close(); r }
    }
  }
}
