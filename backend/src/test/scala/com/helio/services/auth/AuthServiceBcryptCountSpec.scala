package com.helio.services.auth

import com.helio.api.protocols.auth.LoginRequest
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsBoolean

import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters._

/** HEL-1989: every failed password login performs exactly ONE bcrypt verification, counted deterministically through
 *  `AuthService`'s `verifyPassword` seam (no timing). Unknown-email and Google-only logins must verify against the
 *  shared `DummyHash`, so a failure for an account that does not exist or has no password costs the same as a wrong
 *  password. Mutations that turn this red: delete the dummy call in the no-hash branch (Google-only count 0) or in the
 *  unknown-email branch (unknown count 0). */
class AuthServiceBcryptCountSpec extends AnyWordSpec with Matchers with AuthServiceSupport {

  /** A service whose password check delegates to the real bcrypt and records every hash it was asked to verify. */
  private def counting(): (AuthService, ConcurrentLinkedQueue[String]) = {
    val hashes = new ConcurrentLinkedQueue[String]()
    val svc = new AuthService(
      userRepo,
      UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit),
      stateStore = oauthStateStore,
      verifyPassword = (password, hash) => { hashes.add(hash); AuthService.bcryptVerify(password, hash) }
    )
    (svc, hashes)
  }

  "AuthService.login" should {
    "verify exactly once against the dummy hash for an unknown email" in {
      cleanDb()
      val (svc, hashes) = counting()
      await(svc.login(LoginRequest("nobody@example.com", "whatever12345"))) shouldBe Left(ServiceError.Unauthorized())
      hashes.asScala.toList shouldBe List(AuthService.DummyHash)
    }

    "verify exactly once against the dummy hash for a Google-only account" in {
      cleanDb()
      val (svc, hashes) = counting()
      oauthUser(svc, googleProfile("sub-bcrypt-1", "google-only@example.com", Some(JsBoolean(true))))
      hashes.clear()
      await(svc.login(LoginRequest("google-only@example.com", "whatever12345"))) shouldBe Left(ServiceError.Unauthorized())
      hashes.asScala.toList shouldBe List(AuthService.DummyHash)
    }

    "verify exactly once, against the stored hash, for a wrong password" in {
      cleanDb()
      val (svc, hashes) = counting()
      register(svc, "wrong-pw@example.com")
      hashes.clear()
      await(svc.login(LoginRequest("wrong-pw@example.com", "not-the-password"))) shouldBe Left(ServiceError.Unauthorized())
      val seen = hashes.asScala.toList
      seen should have size 1
      seen.head should not be AuthService.DummyHash
    }

    "verify exactly once for a correct password (control)" in {
      cleanDb()
      val (svc, hashes) = counting()
      register(svc, "right-pw@example.com")
      hashes.clear()
      login(svc, "right-pw@example.com")
      hashes.asScala.toList should have size 1
    }
  }
}
