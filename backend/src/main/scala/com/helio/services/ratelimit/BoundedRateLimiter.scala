package com.helio.services.ratelimit

import com.helio.domain.util.Clock

import java.time.{Duration, Instant}
import java.util.{LinkedHashMap => JLinkedHashMap}
import scala.collection.mutable.ArrayBuffer

/** Per-address fixed-window limiter with a hard bound on stored keys (HEL-837 D4, D2 T5 and T8).
 *
 *  One instance per policy. Entries sit in window-start order, so "oldest" is the head. When a new key does not fit, ONE
 *  pass drops every expired window and notes the oldest tenth; if that is still not enough the oldest tenth goes, so a
 *  flood of keys never locks anyone out (a new key is always counted, fresh). A pass is O(keys), so at the cap, when keys
 *  arrive as fast as they expire, an insert scans the store (at most 20,000 entries); there is no amortised bound.
 *  `sweep()` drops expired windows with no traffic, called by a timer of the actor system.
 *
 *  A request over its limit is refused WITHOUT being charged again, and a request refused by its /64 is not charged to the
 *  /48, so one noisy /64 cannot use up the budget its neighbours share. All state sits behind one lock: every operation is
 *  a few map steps, and a request holds it for microseconds. */
final class BoundedRateLimiter(clock: Clock, maxKeys: Int = BoundedRateLimiter.DefaultMaxKeys) extends RateLimiter {

  private final class Window(val start: Instant, val seconds: Int) {
    var count: Int         = 0
    var refused: Boolean   = false
    def expired(now: Instant): Boolean = !now.isBefore(start.plusSeconds(seconds.toLong))
  }

  private val windows       = new JLinkedHashMap[String, Window]()
  private var firstRefusals = 0L

  override def reset(key: String): Unit = synchronized { windows.remove(key); () }

  override def tryAcquire(key: String, limit: Int, windowSeconds: Int): RateLimitResult =
    tryAcquireWithWide(key, None, limit, windowSeconds)

  /** Charges `key`, and `wide` (at `wideFactor` times the limit) in the same atomic step; see the class comment. */
  def tryAcquireWithWide(
      key: String,
      wide: Option[String],
      limit: Int,
      windowSeconds: Int,
      wideFactor: Int = BoundedRateLimiter.WideFactor
  ): RateLimitResult = synchronized {
    val now        = clock.now()
    val primary    = live(key, now)
    val wideWindow = wide.flatMap(live(_, now))
    if (primary.exists(_.count >= limit)) refuse(primary.get, now)
    else if (wideWindow.exists(_.count.toLong >= limit.toLong * wideFactor)) refuse(wideWindow.get, now)
    else {
      val needed = (if (primary.isEmpty) 1 else 0) + (if (wide.isDefined && wideWindow.isEmpty) 1 else 0)
      if (needed > 0) makeRoom(needed, now, protect = Set(key) ++ wide)
      charge(key, windowSeconds, now)
      wide.foreach(charge(_, windowSeconds, now))
      RateLimitResult.Allowed
    }
  }

  /** Drops every expired window; the actor system's scheduler calls it every minute. */
  def sweep(): Unit = synchronized {
    val now = clock.now()
    val it  = windows.values().iterator()
    while (it.hasNext) if (it.next().expired(now)) it.remove()
  }

  def size: Int = synchronized(windows.size())

  /** Keys first refused in some window since the last call (a count, never the keys). */
  def drainFirstRefusals(): Long = synchronized { val n = firstRefusals; firstRefusals = 0L; n }

  private def live(key: String, now: Instant): Option[Window] =
    Option(windows.get(key)).filterNot(_.expired(now))

  private def charge(key: String, windowSeconds: Int, now: Instant): Unit = {
    val existing = windows.get(key)
    if (existing != null && !existing.expired(now)) existing.count += 1
    else {
      windows.remove(key) // an expired one moves to the end with its new window start
      val fresh = new Window(now, windowSeconds)
      fresh.count = 1
      windows.put(key, fresh)
    }
  }

  private def refuse(w: Window, now: Instant): RateLimitResult = {
    if (!w.refused) { w.refused = true; firstRefusals += 1 }
    val elapsed = Duration.between(w.start, now).getSeconds
    RateLimitResult.Exceeded(math.max(1L, w.seconds.toLong - elapsed))
  }

  /** Makes room for `needed` new keys in one pass: expired windows go; the oldest tenth (never the request's own keys) is
   *  noted and removed only if expiry alone did not free enough. */
  private def makeRoom(needed: Int, now: Instant, protect: Set[String]): Unit =
    if (windows.size() + needed > maxKeys) {
      val wanted     = math.max(maxKeys / 10, needed + 1)
      val candidates = ArrayBuffer.empty[String]
      val it         = windows.entrySet().iterator()
      while (it.hasNext) {
        val e = it.next()
        if (e.getValue.expired(now)) it.remove()
        else if (candidates.size < wanted && !protect.contains(e.getKey)) candidates += e.getKey
      }
      if (windows.size() + needed > maxKeys) candidates.foreach(k => windows.remove(k))
    }
}

object BoundedRateLimiter {
  val DefaultMaxKeys: Int = 20000
  val WideFactor: Int     = 8
}
