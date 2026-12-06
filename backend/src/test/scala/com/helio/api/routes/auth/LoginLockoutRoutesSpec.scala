package com.helio.api.routes.auth

import com.helio.api._
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Duration

/** HEL-499 4.1-4.4: lockout behaviour through the real `ApiRoutes` tree. */
class LoginLockoutRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with LoginLockoutRoutesSupport {

  private val Msg15 = """{"message":"Too many sign-in attempts. Try again in 15 minutes."}"""

  private def failTimes(email: String, n: Int, pw: String = "wrong-password"): Unit =
    (1 to n).foreach(_ => login(email, pw)._1 shouldBe 401)

  "password login" should {
    "refuse the attempt after the maximum with 429, Retry-After and no cookie, even with the correct password" in {
      cleanDb()
      registerAndLogin("lock1@example.com")
      failTimes("lock1@example.com", 5)
      val (st, retry, body, cookie) = login("lock1@example.com", "password123")
      st shouldBe 429
      retry shouldBe Some("900")
      body shouldBe Msg15
      cookie shouldBe false
    }

    "accept the correct password again once the cooldown has elapsed" in {
      cleanDb()
      registerAndLogin("lock2@example.com")
      failTimes("lock2@example.com", 5)
      login("lock2@example.com", "password123")._1 shouldBe 429
      now = now.plus(Duration.ofSeconds(901))
      val (st, _, _, cookie) = login("lock2@example.com", "password123")
      st shouldBe 200
      cookie shouldBe true
    }

    "treat a window that expires as a new window" in {
      cleanDb()
      registerAndLogin("lock3@example.com")
      failTimes("lock3@example.com", 4)
      now = now.plus(Duration.ofSeconds(901))
      failTimes("lock3@example.com", 4)
      login("lock3@example.com", "password123")._1 shouldBe 200
    }

    "lock an unknown email with the same status, headers and body as a known one" in {
      cleanDb()
      registerAndLogin("known@example.com")
      failTimes("known@example.com", 5)
      failTimes("nobody@example.com", 5)
      val known   = login("known@example.com", "password123")
      val unknown = login("nobody@example.com", "password123")
      known shouldBe unknown
      known._1 shouldBe 429
    }

    "fail a Google-only account with the same 401 body as an unknown email" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), 'gonly@example.com', 'sub-gonly')"))
      val g = login("gonly@example.com", "whatever1")
      val u = login("nobody2@example.com", "whatever1")
      g._1 shouldBe 401
      g shouldBe u
    }

    "key the lock on the normalized email" in {
      cleanDb()
      registerAndLogin("case@example.com")
      failTimes("  CASE@example.com ", 5)
      login("case@example.com", "password123")._1 shouldBe 429
    }

    "reset the count when a session is established" in {
      cleanDb()
      registerAndLogin("reset@example.com")
      failTimes("reset@example.com", 4)
      login("reset@example.com", "password123")._1 shouldBe 200
      attemptCount("reset@example.com") shouldBe None
      failTimes("reset@example.com", 4)
    }

    "hold across two independently constructed backends on one database" in {
      cleanDb()
      registerAndLogin("two@example.com")
      (1 to 5).foreach(_ => login("two@example.com", "wrong-password", apiRoutes)._1 shouldBe 401)
      login("two@example.com", "password123", otherInstanceRoutes)._1 shouldBe 429
    }
  }

  "an MFA-enrolled account" should {
    "neither count nor reset on a correct password that yields a challenge" in {
      cleanDb()
      val token = registerAndLogin("mfa1@example.com")
      enableMfa(token)
      failTimes("mfa1@example.com", 3)
      login("mfa1@example.com", "password123")._1 shouldBe 200
      attemptCount("mfa1@example.com") shouldBe Some(3)
    }

    "get 429 and no challenge when locked, even with the correct password" in {
      cleanDb()
      val token = registerAndLogin("mfa2@example.com")
      enableMfa(token)
      failTimes("mfa2@example.com", 5)
      challengeCount() shouldBe 0
      login("mfa2@example.com", "password123")._1 shouldBe 429
      challengeCount() shouldBe 0
    }

    "count failed mfa/verify codes and refuse a valid code at the maximum" in {
      cleanDb()
      val token  = registerAndLogin("mfa3@example.com")
      val secret = enableMfa(token)
      val ch     = challengeFor("mfa3@example.com")
      (1 to 5).foreach(_ => verify(ch, "000000")._1 should (be(401)))
      attemptCount("mfa3@example.com") shouldBe Some(5)
      val (st, retry, body, cookie) = verify(ch, totpCodeFor(secret))
      st shouldBe 429
      retry shouldBe Some("900")
      body shouldBe Msg15
      cookie shouldBe false
    }

    "reset the count when verify establishes a session" in {
      cleanDb()
      val token  = registerAndLogin("mfa4@example.com")
      val secret = enableMfa(token)
      failTimes("mfa4@example.com", 2)
      val ch = challengeFor("mfa4@example.com")
      verify(ch, "000000")._1 shouldBe 401
      verify(ch, totpCodeFor(secret))._1 shouldBe 200
      attemptCount("mfa4@example.com") shouldBe None
    }

    "refuse verify with 429 for a challenge issued by a Google sign-in on a locked email" in {
      cleanDb()
      val token  = registerAndLogin("mfa5@example.com")
      val secret = enableMfa(token)
      // A challenge exactly as `completeOAuth` -> `finishLogin` issues it: created through the password path before the lock.
      val ch = challengeFor("mfa5@example.com")
      failTimes("mfa5@example.com", 5)
      verify(ch, totpCodeFor(secret))._1 shouldBe 429
    }
  }
}
