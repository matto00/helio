package com.helio.services.auth

import java.util.concurrent.atomic.AtomicInteger

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1716: counts the fire-and-forget email jobs (a reset request's job, a sign-up's verification send) that have started and not
 *  finished. The answer to the caller never waits for them (that is the point of design D1); a test that must not leave one running
 *  into the next test's cleanup polls [[count]] (the test support trait owns the waiting loop) instead of sleeping for a guessed time. */
object InFlightJobs {
  private val running = new AtomicInteger(0)

  /** Counts `job` from this call (synchronously, before the caller answers) until its future completes, whatever the outcome. */
  def track[T](job: => Future[T])(implicit ec: ExecutionContext): Future[T] = {
    running.incrementAndGet()
    val started = try job catch { case e: Throwable => running.decrementAndGet(); throw e }
    started.onComplete(_ => running.decrementAndGet())
    started
  }

  def count: Int = running.get
}
