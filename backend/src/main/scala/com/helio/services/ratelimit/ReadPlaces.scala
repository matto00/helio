package com.helio.services.ratelimit

import scala.collection.mutable
import scala.concurrent.{Future, Promise}
import scala.util.control.NoStackTrace

/** HEL-2276 D7: at most `max` joint reads at work at a time per account, across its requests, so one account never holds a
 *  whole database pool. A place is given back when BOTH its work has ended and its answer has left the server's hands, so a
 *  timed-out read keeps it while its query still runs, and finished bodies never pile up past `max`. Waiters are served in
 *  the order they asked. */
final class ReadPlaces(val max: Int = 3) {

  private final class Account {
    var taken: Int                              = 0
    val waiting: mutable.Queue[Promise[Place]] = mutable.Queue.empty
  }

  private val accounts = mutable.Map.empty[String, Account]

  /** One place. Both calls are needed to give it back; each is safe to repeat. */
  final class Place private[ReadPlaces] (account: String) {
    private var worked    = false
    private var delivered = false
    private var released  = false

    def workEnded(): Unit      = settle { worked = true }
    def answerSent(): Unit     = settle { delivered = true }
    private def settle(mark: => Unit): Unit = ReadPlaces.this.synchronized {
      mark
      if (worked && delivered && !released) {
        released = true
        giveBack(account)
      }
    }
  }

  /** A place now or later, and the function that withdraws the request while it is still waiting. */
  def acquire(account: String): (Future[Place], () => Unit) = synchronized {
    val state = accounts.getOrElseUpdate(account, new Account)
    val asked = Promise[Place]()
    if (state.taken < max) {
      state.taken += 1
      asked.success(new Place(account))
    } else state.waiting.enqueue(asked)
    asked.future -> { () =>
      synchronized {
        if (asked.tryFailure(ReadPlaces.Withdrawn)) state.waiting.dequeueFirst(_ eq asked)
        ()
      }
    }
  }

  def inUse(account: String): Int = synchronized(accounts.get(account).fold(0)(_.taken))

  private def giveBack(account: String): Unit = {
    val state = accounts(account)
    if (state.waiting.nonEmpty) state.waiting.dequeue().success(new Place(account))
    else {
      state.taken -= 1
      if (state.taken == 0) accounts.remove(account)
      ()
    }
  }
}

object ReadPlaces {
  /** The request for a place was taken back (the connection closed); nothing was run. */
  case object Withdrawn extends RuntimeException("withdrawn") with NoStackTrace
}
