package com.helio.testsupport

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Future, Promise}

/** Holds each caller until `parties` of them have arrived, so a spec can put two callers at the same point of a race without a
 *  sleep. Once opened it lets every later caller straight through. */
final class Rendezvous(parties: Int) {
  private val arrived = new AtomicInteger(0)
  private val open    = Promise[Unit]()

  def arrive(): Future[Unit] = {
    if (arrived.incrementAndGet() >= parties) open.trySuccess(())
    open.future
  }
}
