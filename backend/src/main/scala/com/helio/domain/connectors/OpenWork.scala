package com.helio.domain.connectors

import scala.concurrent.{ExecutionContext, Future, Promise}

/** The parts of one read that may still be receiving or holding bytes (its paging loop and each of its requests). Capacity that covers the
 *  whole read is released on [[idle]], which can be later than the read's answer. */
private[connectors] final class OpenWork {

  private val lock    = new Object
  private var open    = 0
  private var waiting = List.empty[Promise[Unit]]

  /** `work` is open until it completes. Its end is noted on the completing thread, so an [[idle]] taken after work that is already over is
   *  already complete. */
  def track(work: Future[Any]): Unit = {
    lock.synchronized(open += 1)
    work.onComplete(_ => ended())(ExecutionContext.parasitic)
  }

  /** Completes when nothing tracked is open. */
  def idle: Future[Unit] = lock.synchronized {
    if (open == 0) Future.unit
    else {
      val p = Promise[Unit]()
      waiting ::= p
      p.future
    }
  }

  private def ended(): Unit = {
    val done = lock.synchronized {
      open -= 1
      if (open > 0) Nil else { val w = waiting; waiting = Nil; w }
    }
    done.foreach(_.trySuccess(()))
  }
}
