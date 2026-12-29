package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** HEL-1961 D4b: the reservations ONE default-limit read holds, created at the read's outermost scope and passed down through the paging
 *  loop, the retrier and the issuer. A read holds, one page at a time, a per-principal slot and a body reservation (before the request is
 *  issued) and then the page's parse reservation (until its rows are extracted and the next request is about to be issued).
 *
 *  [[finish]] (the outermost future completing, whatever the outcome) closes the holder: idempotent; a request after it is refused and
 *  issues nothing; a waiter pending at close is cancelled; a grant racing close is released at once. It releases the parse reservation of
 *  a page whose extraction is over or never began (a page whose extraction has begun, see [[extracting]], keeps it until the extraction ends; once
 *  closed, a page can no longer begin extraction), and NEVER a reservation that in-flight work still holds (a body buffering, a parse building its AST):
 *  that is released by the page path itself when the work ends. An opt-in read ([[ReadReservations.unreserved]]) and `Off` (a test seam)
 *  reserve nothing.
 *
 *  It also carries what of the read is still in flight ([[track]], [[idle]]), so capacity held for the whole read outlives its answer when a
 *  request has not ended yet. */
final class ReadReservations private (pools: Option[DefaultReadPools], tracking: Boolean) {

  private val work = new OpenWork

  /** Notes a request (or the paging loop) of this read as open until `done` completes. `Off` is shared by every caller and notes nothing. */
  private[connectors] def track(done: Future[Any]): Unit = if (tracking) work.track(done)

  private[connectors] def idle: Future[Unit] = work.idle

  /** The tenant whose slots this read takes: the connector owner, or the ephemeral caller. Set before the first request. */
  @volatile var principal: String = ReadReservations.Anonymous

  private val lock                            = new Object
  private var closed                          = false
  private var heldParse                       = 0L // a finished page's parse reservation, kept until its rows are extracted
  private var extractingNow                   = false // a page's rows are being extracted: finish must not release its reservation
  private var pending: Option[Acquisition]    = None

  def enabled: Boolean = pools.isDefined

  private[connectors] def isClosed: Boolean = lock.synchronized(closed)

  /** Takes the principal slot, then the body reservation weighted by `bodyLimit`, each bounded by `maxWait`. First releases the previous
   *  page's parse reservation (the next request is about to be issued). `Left` is the curated reason; nothing is held then. */
  def begin(bodyLimit: Long, maxWait: () => Option[FiniteDuration])(implicit ec: ExecutionContext): Future[Either[String, PageHold]] =
    pools match {
      case None => Future.successful(Left("no reservations"))
      case Some(p) =>
        releaseHeldParse(p)
        val who = principal
        step(p.slots.acquire(who, bound(p, maxWait)), SourceReadLimits.PerPrincipalBusyMessage, () => p.slots.release(who)).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_) =>
            val w = math.min(bodyLimit, p.body.capacity)
            // An exception from the body pool (or its acquire) must give the slot back too: it is not an outcome `step` can see.
            Future.fromTry(Try(p.body.acquire(w, bound(p, maxWait)))).flatMap(acq => step(acq, LargeReadGate.BusyMessage, () => p.body.release(w))).transform {
              case Success(Right(_))  => Success(Right(new PageHold(this, p, who, w)))
              case Success(Left(err)) => p.slots.release(who); Success(Left(err))
              case Failure(e)         => p.slots.release(who); Failure(e)
            }
        }
    }

  private def bound(p: DefaultReadPools, maxWait: () => Option[FiniteDuration]): FiniteDuration =
    ReadReservations.waitBound(maxWait, p.acquireTimeout)

  /** Waits for one acquisition, registering it so a close cancels it; a grant that arrives after close is released at once. */
  private def step(acq: Acquisition, busy: String, undo: () => Unit)(implicit ec: ExecutionContext): Future[Either[String, Unit]] = {
    val rejected = lock.synchronized { if (closed) true else { pending = Some(acq); false } }
    if (rejected) { acq.cancel(); acq.future.map { granted => if (granted) undo(); Left(ReadReservations.ClosedMessage) } }
    else acq.future.map { granted =>
      val nowClosed = lock.synchronized { pending = None; closed }
      if (granted && nowClosed) { undo(); Left(ReadReservations.ClosedMessage) }
      else if (granted) Right(())
      else Left(if (nowClosed) ReadReservations.ClosedMessage else busy)
    }
  }

  /** A page's parse reservation, parsed: kept for its extraction (or released at once if the read already ended). */
  private[connectors] def parsed(p: DefaultReadPools, weight: Long): Unit = {
    val release = lock.synchronized { if (closed) true else { heldParse += weight; false } }
    if (release) p.parse.release(weight)
  }

  /** Runs `body`, a page's row extraction, as in-flight work, and returns its result; `None` (and `body` never runs) when the read was already
   *  closed. The closed check and entering extraction are one step under the lock, so [[finish]] either runs first (this returns `None`, the page
   *  is dropped, its parse reservation already released) or sees the extraction in flight and leaves the page's parse reservation held until `body`
   *  ends. A read that is not closed when this is entered keeps the page's reservation until `body` returns, however late the close arrives. */
  def extracting[A](body: => A): Option[A] = {
    val enter = lock.synchronized { if (closed) false else { extractingNow = true; true } }
    if (!enter) None
    else
      try Some(body)
      finally {
        val release = lock.synchronized { extractingNow = false; closed }
        if (release) pools.foreach(releaseHeldParse)
      }
  }

  private def releaseHeldParse(p: DefaultReadPools): Unit = {
    val w = lock.synchronized { val h = heldParse; heldParse = 0L; h }
    if (w > 0) p.parse.release(w)
  }

  private[connectors] def register(acq: Acquisition): Boolean = lock.synchronized { if (closed) false else { pending = Some(acq); true } }
  private[connectors] def clearPending(): Boolean = lock.synchronized { pending = None; closed }

  /** The outermost future of the read completed: close, cancel a waiter, release an extracted page's parse reservation. */
  def finish(): Unit = pools.foreach { p =>
    val cancelled = lock.synchronized { closed = true; val c = pending; pending = None; c }
    cancelled.foreach(_.cancel())
    if (!lock.synchronized(extractingNow)) releaseHeldParse(p)
  }
}

object ReadReservations {
  val Anonymous: String     = "anonymous"
  val ClosedMessage: String = "The read ended before this request was issued"

  val Off: ReadReservations = new ReadReservations(None, tracking = false)

  /** One opt-in read's holder: it reserves nothing (the read holds the large-read permit) but tracks its requests. */
  def unreserved(): ReadReservations = new ReadReservations(None, tracking = true)

  /** How long a wait may last: the time left in the paging budget (plus a few ms, so a wait that ends by its bound ends AFTER the deadline,
   *  never a hair before it) capped at the pool timeout; none left is no wait. */
  def waitBound(timeLeft: () => Option[FiniteDuration], cap: FiniteDuration): FiniteDuration =
    timeLeft().fold(Duration.Zero)(left => if (left <= Duration.Zero) Duration.Zero else (left + 5.millis).min(cap))

  def apply(pools: DefaultReadPools): ReadReservations = new ReadReservations(Some(pools), tracking = true)
}

/** One page's reservations: the principal slot and the body reservation (taken before the request), then the parse reservation. Every
 *  outcome ends in [[releaseAll]] (idempotent), which releases whatever the page still owns; a parse reservation handed to the read for
 *  extraction ([[parsed]]) is the read's, released before the next request or at its end. */
final class PageHold(reads: ReadReservations, pools: DefaultReadPools, who: String, bodyWeight: Long) {

  private val lock       = new Object
  private var slot       = true
  private var body       = bodyWeight
  private var parse      = 0L

  /** Shrinks the body reservation to the declared `Content-Length` (never grown again). */
  def shrinkBody(contentLength: Option[Long]): Unit = contentLength.foreach { n =>
    val diff = lock.synchronized { val d = if (n >= 0 && n < body) body - n else 0L; body -= d; d }
    if (diff > 0) pools.body.release(diff)
  }

  /** Reserves the page's estimate from the parse pool; on a grant the body reservation and the slot are released (the body is priced in
   *  the estimate). `false` when the pool stayed busy or the read ended. */
  def budgetBytes: Long = pools.budgetBytes

  def toParse(estimate: Long, maxWait: () => Option[FiniteDuration])(implicit ec: ExecutionContext): Future[Boolean] = {
    val acq = pools.parse.acquire(estimate, ReadReservations.waitBound(maxWait, pools.acquireTimeout))
    if (!reads.register(acq)) { acq.cancel(); acq.future.map { g => if (g) pools.parse.release(estimate); false } }
    else acq.future.map { granted =>
      val closed = reads.clearPending()
      if (granted && closed) { pools.parse.release(estimate); false }
      else if (granted) { lock.synchronized { parse = estimate }; releaseBodyAndSlot(); true }
      else false
    }
  }

  private def releaseBodyAndSlot(): Unit = {
    val (b, s) = lock.synchronized { val r = (body, slot); body = 0L; slot = false; r }
    if (b > 0) pools.body.release(b)
    if (s) pools.slots.release(who)
  }

  /** HEL-609 D6: adds to a held parse reservation without waiting; `false` when the pool has no room. [[releaseAll]] gives it back. */
  def tryAdd(weight: Long): Boolean = lock.synchronized {
    val granted = pools.parse.tryGrow(weight)
    if (granted) parse += weight
    granted
  }

  /** The page parsed: its parse reservation passes to the read until its rows are extracted. */
  def parsed(): Unit = {
    val w = lock.synchronized { val p = parse; parse = 0L; p }
    if (w > 0) reads.parsed(pools, w)
  }

  def releaseAll(): Unit = {
    releaseBodyAndSlot()
    val w = lock.synchronized { val p = parse; parse = 0L; p }
    if (w > 0) pools.parse.release(w)
  }
}
