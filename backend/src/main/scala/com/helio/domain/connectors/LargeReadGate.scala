package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import java.util.concurrent.{Executors, ScheduledExecutorService, ThreadFactory, TimeUnit}
import scala.collection.mutable
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.control.NonFatal

/** HEL-1012 D5: the per-instance pool of large-read permits. A REST read whose effective body limit exceeds the server default is an
 *  opt-in read that can hold a large body, its parsed document and every row at once (`measurements.md`); `permits` of them may run
 *  at a time per instance, so their worst cases together stay within the share of the heap measured for them.
 *
 *  [[withPermit]] is the ONE combinator. A read at or below the default limit takes no permit. Otherwise it waits at most `acquireTimeout`
 *  (as a `Future`, parking no thread) and then fails with [[LargeReadGate.BusyMessage]]; the permit is released exactly once, when the
 *  future the read returned completes, whatever the outcome. The caller wraps the OUTERMOST scope in which the read's bytes, parsed
 *  document and rows exist, so one permit covers every page and retry of one read and nothing nests. */
class LargeReadGate(permits: Int = SourceReadLimits.LargeReadPermits, acquireTimeout: FiniteDuration = 30.seconds) {

  private val lock                      = new Object
  private var available                 = permits
  private val waiters                   = mutable.Queue.empty[Promise[Boolean]]

  def withPermit[A](limit: Long, systemDefault: Long)(read: => Future[Either[String, A]])(implicit ec: ExecutionContext): Future[Either[String, A]] =
    if (limit <= systemDefault) run(read)
    else
      acquire().flatMap {
        case false => Future.successful(Left(LargeReadGate.BusyMessage))
        case true  => run(read).transform { result => release(); result }
      }

  private def run[A](read: => Future[A]): Future[A] =
    try read catch { case NonFatal(e) => Future.failed(e) }

  private def acquire(): Future[Boolean] = lock.synchronized {
    if (available > 0) { available -= 1; Future.successful(true) }
    else {
      val waiter = Promise[Boolean]()
      waiters.enqueue(waiter)
      LargeReadGate.timer.schedule(
        new Runnable { def run(): Unit = { lock.synchronized(waiters.dequeueFirst(_ eq waiter)); waiter.trySuccess(false); () } },
        acquireTimeout.toMillis,
        TimeUnit.MILLISECONDS
      )
      waiter.future
    }
  }

  private def release(): Unit = lock.synchronized {
    var handed = false
    while (!handed && waiters.nonEmpty) handed = waiters.dequeue().trySuccess(true)
    if (!handed) available += 1
  }
}

object LargeReadGate {

  val BusyMessage: String = "Server busy with other large source reads; try again shortly"

  /** The pool every production driver shares: one per process, `LargeReadPermits` permits. */
  lazy val shared: LargeReadGate = new LargeReadGate()

  private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(new ThreadFactory {
    def newThread(r: Runnable): Thread = { val t = new Thread(r, "large-read-gate-timeout"); t.setDaemon(true); t }
  })
}
