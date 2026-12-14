package com.helio.services.ratelimit

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2093: [[RateLimiter.reset]] clears exactly one key's window and nothing else. */
class InMemoryRateLimiterResetSpec extends AnyWordSpec with Matchers {

  "InMemoryRateLimiter.reset" should {

    "start the key's next window empty" in {
      val limiter = new InMemoryRateLimiter()
      limiter.tryAcquire("a", limit = 1, windowSeconds = 60) shouldBe RateLimitResult.Allowed
      limiter.tryAcquire("a", limit = 1, windowSeconds = 60) shouldBe a[RateLimitResult.Exceeded]
      limiter.reset("a")
      limiter.tryAcquire("a", limit = 1, windowSeconds = 60) shouldBe RateLimitResult.Allowed
    }

    "leave every other key's window untouched" in {
      val limiter = new InMemoryRateLimiter()
      for (k <- Seq("a", "b")) limiter.tryAcquire(k, limit = 1, windowSeconds = 60)
      limiter.reset("a")
      limiter.tryAcquire("b", limit = 1, windowSeconds = 60) shouldBe a[RateLimitResult.Exceeded]
    }

    "be a no-op for an unknown key" in {
      val limiter = new InMemoryRateLimiter()
      noException should be thrownBy limiter.reset("never-seen")
    }
  }
}
