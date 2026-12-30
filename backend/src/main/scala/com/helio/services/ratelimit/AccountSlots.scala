package com.helio.services.ratelimit

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** HEL-2276: at most `max` things open at once per account, per backend instance (shared run streams, joint reads).
 *  The key is the resolved user id, so a session and every access token of one user share it. */
final class AccountSlots(val max: Int) {

  private val held = new ConcurrentHashMap[String, Integer]()

  /** A place, as the function that gives it back (safe to call more than once), or `None` when all `max` are taken. */
  def tryAcquire(account: String): Option[() => Unit] = {
    var taken = false
    held.compute(account, (_, n) => {
      val current = if (n == null) 0 else n.intValue
      if (current >= max) n
      else { taken = true; current + 1 }
    })
    if (!taken) None
    else {
      val released = new AtomicBoolean(false)
      Some { () =>
        if (released.compareAndSet(false, true))
          held.computeIfPresent(account, (_, n) => if (n.intValue <= 1) null else n.intValue - 1)
        ()
      }
    }
  }

  def inUse(account: String): Int = Option(held.get(account)).fold(0)(_.intValue)
}
