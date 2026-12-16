package com.helio.services.auth

import com.helio.api.protocols.auth.GoogleProfile
import com.helio.domain.model.UserTier
import com.helio.infrastructure.email.{AppOrigin, EmailLinkDelivery}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.testkit.RecordingEmailSender
import org.apache.pekko.actor.ActorSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.duration.DurationInt

/** HEL-1715: owner tier stays Google-only (HEL-1852) and the welcome email goes out exactly once, for a confirm and for a
 *  newly created Google account, never for a returning sign-in. Service level, so the owner allowlist is really configured. */
class EmailVerificationOwnerAndWelcomeSpec extends AnyWordSpec with Matchers with AuthServiceSupport {

  private val Allowlisted = "allow-listed@helio.test"
  private val classic     = ActorSystem("hel1715-owner")
  private val sender      = new RecordingEmailSender()

  override def afterAll(): Unit = { classic.terminate(); super.afterAll() }

  private def verification: EmailVerificationService =
    new EmailVerificationService(
      userRepo,
      new EmailLinkTokenRepository(new DbContext(db, db)),
      AppOrigin.parse("https://app.helio.test").toOption.map(EmailLinkDelivery(sender, _)),
      auditService = null,
      scheduler = classic.scheduler,
      sendDeadline = 2.seconds
    )

  private def authWith(v: EmailVerificationService): AuthService =
    new AuthService(userRepo, UserTierConfig(Set(Allowlisted), 50), None, null, oauthStateStore, emailVerification = Some(v))

  private def tierOf(email: String): UserTier = await(userRepo.findByEmail(email)).get.tier

  "An allowlisted password account" should {
    "be free before verification, after verification and after a later login" in {
      cleanDb(); sender.reset()
      val v       = verification
      val service = authWith(v)
      register(service, Allowlisted)
      tierOf(Allowlisted) shouldBe UserTier.Free
      Thread.sleep(300)
      val raw = sender.lastToken.get
      await(v.confirm(raw)) shouldBe a[Right[_, _]]
      tierOf(Allowlisted) shouldBe UserTier.Free
      login(service, Allowlisted)
      tierOf(Allowlisted) shouldBe UserTier.Free
    }
  }

  "The welcome email" should {
    "go out once for a Google-created account and not for a returning sign-in, with no verification email" in {
      cleanDb(); sender.reset()
      val service = authWith(verification)
      val profile = GoogleProfile("sub-welcome", Some("g-welcome@helio.test"), Some("G"), None, emailVerified = true)
      await(service.completeOAuth(profile)) shouldBe a[Right[_, _]]
      Thread.sleep(300)
      sender.sent should have size 1
      sender.sent.head.text should include("https://app.helio.test/home")
      sender.sent.head.text should not include "token="
      await(service.completeOAuth(profile)) shouldBe a[Right[_, _]]
      Thread.sleep(300)
      sender.sent should have size 1
      await(userRepo.findByEmail("g-welcome@helio.test")).get.emailVerifiedAt shouldBe defined
    }

    "repair a Google account that has no verification time, silently" in {
      cleanDb(); sender.reset()
      val service = authWith(verification)
      val profile = GoogleProfile("sub-repair", Some("g-repair@helio.test"), None, None, emailVerified = true)
      await(service.completeOAuth(profile))
      Thread.sleep(300)
      sender.reset()
      await(db.run(sqlu"UPDATE users SET email_verified_at = NULL WHERE google_id = 'sub-repair'"))
      await(service.completeOAuth(profile))
      Thread.sleep(300)
      await(userRepo.findByEmail("g-repair@helio.test")).get.emailVerifiedAt shouldBe defined
      sender.sent shouldBe empty
    }

    "not repair a Google account whose stored email differs from the verified profile email" in {
      cleanDb(); sender.reset()
      val service = authWith(verification)
      val first   = GoogleProfile("sub-moved", Some("g-old@helio.test"), None, None, emailVerified = true)
      await(service.completeOAuth(first))
      await(db.run(sqlu"UPDATE users SET email_verified_at = NULL WHERE google_id = 'sub-moved'"))
      val moved = GoogleProfile("sub-moved", Some("g-new@helio.test"), None, None, emailVerified = true)
      await(service.completeOAuth(moved))
      await(userRepo.findByEmail("g-old@helio.test")).get.emailVerifiedAt shouldBe None
    }

    "never overwrite a verification that committed after the returning sign-in read the row" in {
      cleanDb(); sender.reset()
      val service = authWith(verification)
      val profile = GoogleProfile("sub-race", Some("g-race@helio.test"), None, None, emailVerified = true)
      await(service.completeOAuth(profile))
      val stale = await(userRepo.findByEmail("g-race@helio.test")).get.copy(emailVerifiedAt = None)
      await(userRepo.updateReturningGoogleUser(stale, None, ownerEligible = false, markVerified = false))
      await(userRepo.findByEmail("g-race@helio.test")).get.emailVerifiedAt shouldBe defined
    }
  }

  "The Google repair write" should {
    "leave a verification time that is already set untouched, even when asked to repair from a stale NULL read" in {
      cleanDb(); sender.reset()
      val service = authWith(verification)
      val profile = GoogleProfile("sub-filter", Some("g-filter@helio.test"), None, None, emailVerified = true)
      await(service.completeOAuth(profile))
      await(db.run(sqlu"UPDATE users SET email_verified_at = '2020-01-02 03:04:05+00' WHERE google_id = 'sub-filter'"))
      val committed = await(userRepo.findByEmail("g-filter@helio.test")).get.emailVerifiedAt
      val stale     = await(userRepo.findByEmail("g-filter@helio.test")).get.copy(emailVerifiedAt = None)
      await(userRepo.updateReturningGoogleUser(stale, None, ownerEligible = false, markVerified = true))
      await(userRepo.findByEmail("g-filter@helio.test")).get.emailVerifiedAt shouldBe committed
    }
  }

  "The welcome send" should {
    "survive a sender that throws and a sender whose Future fails, and a confirm still answers verified" in {
      cleanDb(); sender.reset()
      val v       = verification
      val service = authWith(v)
      register(service, "welcome-throws@helio.test")
      Thread.sleep(300)
      val raw = sender.lastToken.get
      sender.behavior = RecordingEmailSender.Throw
      await(v.confirm(raw)) shouldBe a[Right[_, _]]
      sender.behavior = RecordingEmailSender.Fail
      noException should be thrownBy v.sendWelcome("welcome-throws@helio.test")
      sender.behavior = RecordingEmailSender.Throw
      noException should be thrownBy v.sendWelcome("welcome-throws@helio.test")
    }
  }
}
