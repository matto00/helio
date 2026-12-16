package com.helio.services.ratelimit

import com.helio.testsupport.MutableClock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Duration

/** HEL-837 D4 and D2 rows T5 and T8: a bounded per-address store with an atomic /64 plus /48 charge. */
class BoundedRateLimiterSpec extends AnyWordSpec with Matchers {

  private val Window = 3600

  private def acquire(l: BoundedRateLimiter, key: String, wide: Option[String] = None, limit: Int = 2): RateLimitResult =
    l.tryAcquireWithWide(key, wide, limit, Window)

  private def allowed(r: RateLimitResult): Boolean = r == RateLimitResult.Allowed

  "a single key" should {
    "allow the limit and refuse the next, with a Retry-After inside the window" in {
      val l = new BoundedRateLimiter(new MutableClock)
      allowed(acquire(l, "a")) shouldBe true
      allowed(acquire(l, "a")) shouldBe true
      acquire(l, "a") match {
        case RateLimitResult.Exceeded(s) => s should (be >= 1L and be <= Window.toLong)
        case other                       => fail(s"expected a refusal, got $other")
      }
    }
    "start a new window once the old one has elapsed" in {
      val clock = new MutableClock
      val l     = new BoundedRateLimiter(clock)
      (1 to 3).foreach(_ => acquire(l, "a"))
      clock.advance(Duration.ofSeconds(Window.toLong))
      allowed(acquire(l, "a")) shouldBe true
    }
    "keep keys apart" in {
      val l = new BoundedRateLimiter(new MutableClock)
      (1 to 3).foreach(_ => acquire(l, "a"))
      allowed(acquire(l, "b")) shouldBe true
    }
  }

  "T5 the /64 and its /48" should {
    "refuse once the /48 has used eight times the limit, though every /64 stays under it" in {
      val l       = new BoundedRateLimiter(new MutableClock)
      val results = (1 to 17).map(i => acquire(l, s"p$i", Some("w")))
      results.take(16).forall(allowed) shouldBe true
      allowed(results(16)) shouldBe false
    }
    "not charge the /48 for a request its /64 refuses" in {
      val l = new BoundedRateLimiter(new MutableClock)
      val first = (1 to 40).map(_ => acquire(l, "p1", Some("w")))
      first.count(allowed) shouldBe 2
      // 38 refusals did not touch the /48: the other /64s of it still have its whole budget (16 - 2 = 14 more).
      val others = (2 to 15).map(i => acquire(l, s"p$i", Some("w")))
      others.forall(allowed) shouldBe true
    }
    "not create or charge the /64 when the /48 is exhausted" in {
      val l = new BoundedRateLimiter(new MutableClock)
      (1 to 16).foreach(i => acquire(l, s"p$i", Some("w")))
      val before = l.size
      allowed(acquire(l, "fresh", Some("w"))) shouldBe false
      l.size shouldBe before
    }
    "not overflow the /48 budget for a very large limit" in {
      val l = new BoundedRateLimiter(new MutableClock)
      val results = (1 to 5).map(i => acquire(l, s"p$i", Some("w"), limit = Int.MaxValue))
      results.forall(allowed) shouldBe true
      allowed(acquire(l, "p1", Some("w"), limit = 300000000)) shouldBe true
    }
    "leave a /64 of another /48 untouched" in {
      val l = new BoundedRateLimiter(new MutableClock)
      (1 to 20).foreach(i => acquire(l, s"p$i", Some("w")))
      allowed(acquire(l, "q1", Some("other"))) shouldBe true
    }
  }

  "T8 the key bound" should {
    "never hold more than the maximum, however many keys arrive" in {
      val l = new BoundedRateLimiter(new MutableClock, maxKeys = 100)
      for (i <- 1 to 1000) {
        acquire(l, s"k$i")
        l.size should be <= 100
      }
    }
    "never exceed the maximum when a request inserts two keys (/64 and /48)" in {
      val l = new BoundedRateLimiter(new MutableClock, maxKeys = 10)
      for (i <- 1 to 300) {
        acquire(l, s"p$i", Some(s"w${i % 7}"))
        l.size should be <= 10
      }
    }
    "still count a new key when the store is full of live ones" in {
      val l = new BoundedRateLimiter(new MutableClock, maxKeys = 50)
      for (i <- 1 to 500) acquire(l, s"k$i")
      allowed(acquire(l, "last")) shouldBe true
      allowed(acquire(l, "last")) shouldBe true
      allowed(acquire(l, "last")) shouldBe false
    }
    "drop expired windows first when full, so live keys survive" in {
      val clock = new MutableClock
      val l     = new BoundedRateLimiter(clock, maxKeys = 20)
      (1 to 10).foreach(i => acquire(l, s"old$i"))
      clock.advance(Duration.ofSeconds(Window.toLong))
      (1 to 10).foreach(i => acquire(l, s"live$i"))
      acquire(l, "live1"); acquire(l, "live10") // the oldest and the newest live key are now at their limit (2)
      allowed(acquire(l, "x1")) shouldBe true
      // this insert needs room: the expired windows go, and no live one (not even the oldest) is touched
      allowed(acquire(l, "live1")) shouldBe false
      allowed(acquire(l, "live10")) shouldBe false
    }
  }

  "the sweep" should {
    "drop every expired window without any traffic" in {
      val clock = new MutableClock
      val l     = new BoundedRateLimiter(clock)
      (1 to 50).foreach(i => acquire(l, s"k$i", Some(s"w$i")))
      l.size should be > 0
      clock.advance(Duration.ofSeconds(Window.toLong - 1))
      l.sweep()
      l.size should be > 0
      clock.advance(Duration.ofSeconds(1))
      l.sweep()
      l.size shouldBe 0
    }
  }

  "first refusals" should {
    "count a key once per window and reset on drain" in {
      val l = new BoundedRateLimiter(new MutableClock)
      (1 to 10).foreach(_ => acquire(l, "a"))
      (1 to 10).foreach(_ => acquire(l, "b"))
      l.drainFirstRefusals() shouldBe 2
      (1 to 10).foreach(_ => acquire(l, "a"))
      l.drainFirstRefusals() shouldBe 0
    }
  }
}
