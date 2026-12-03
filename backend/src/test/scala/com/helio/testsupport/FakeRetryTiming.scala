package com.helio.testsupport

import com.helio.domain.connectors.RestRetryTiming

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.Future
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._

/** HEL-597: the retry/throttle clock and sleep as a test sees them. A `sleep` records its length and advances the fake
 *  clock instead of waiting, so a test of a minute-long backoff takes no real time. `jitter` is the fixed jitter drawn
 *  (capped just below the bound the code asks for); `WallBase` is a whole second so an HTTP-date is exact. */
final class FakeRetryTiming {
  val WallBase: Long = 1796205600000L // 2026-12-02T10:00:00Z

  private val clock  = new AtomicLong(0)
  private val slept  = new ConcurrentLinkedQueue[Long]()
  private val jitter = new AtomicLong(0)

  def now: Long                 = clock.get
  def wall: Long                = WallBase + clock.get
  def advance(ms: Long): Unit   = { clock.addAndGet(ms); () }
  def setJitter(ms: Long): Unit = jitter.set(ms)
  def sleeps: Vector[Long]      = slept.asScala.toVector
  def reset(): Unit             = { clock.set(0); slept.clear(); jitter.set(0) }

  val timing: RestRetryTiming = RestRetryTiming(
    nowMillis    = () => clock.get,
    wallMillis   = () => WallBase + clock.get,
    sleep        = (d: FiniteDuration) => { slept.add(d.toMillis); clock.addAndGet(d.toMillis); Future.unit },
    jitterMillis = bound => math.min(jitter.get, math.max(0L, bound - 1))
  )
}
