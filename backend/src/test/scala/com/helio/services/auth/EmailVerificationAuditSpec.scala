package com.helio.services.auth

import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.email.{AppOrigin, EmailLinkDelivery}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.services.audit.AuditService
import com.helio.testkit.RecordingEmailSender
import org.apache.pekko.actor.ActorSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.duration.DurationInt

/** HEL-1715: the audit rules, against a REAL `AuditService` writing to `audit_events` (the other specs pass a null service).
 *  `auth.email_verification.sent` is written when the provider accepted the link and when its outcome is unknown (the email may
 *  have gone out), never for a rejected send; `auth.email_verified` is written by a successful confirm and by no refusal. */
class EmailVerificationAuditSpec extends AnyWordSpec with Matchers with AuthServiceSupport {

  private val classic = ActorSystem("hel1715-audit")
  private val sender  = new RecordingEmailSender()

  override def afterAll(): Unit = { classic.terminate(); super.afterAll() }

  // `db` is assigned in `beforeAll`, after construction, so the collaborators are built on first use.
  private lazy val service: EmailVerificationService = {
    val ctx = new DbContext(db, db)
    new EmailVerificationService(
      userRepo,
      new EmailLinkTokenRepository(ctx),
      AppOrigin.parse("https://app.helio.test").toOption.map(EmailLinkDelivery(sender, _)),
      auditService = new AuditService(new AuditEventRepository(ctx)),
      scheduler = classic.scheduler,
      sendDeadline = 2.seconds
    )
  }

  private def freshUser(email: String): AuthenticatedUser = {
    cleanDb(); sender.reset()
    await(db.run(sqlu"TRUNCATE TABLE email_link_tokens"))
    register(serviceWith(Set.empty), email)
    AuthenticatedUser(await(userRepo.findByEmail(email)).get.id)
  }

  // The audit write is fire-and-forget, so wait for it to settle before counting what was (not) written.
  private def count(user: AuthenticatedUser, action: String): Int = {
    Thread.sleep(600)
    await(db.run(sql"SELECT count(*) FROM audit_events WHERE action = $action AND resource_id = ${user.id.value}".as[Int].head))
  }

  private val Sent     = "auth.email_verification.sent"
  private val Verified = "auth.email_verified"

  "The sent audit event" should {
    "be written once when the provider accepts the link" in {
      val user = freshUser("audit-accepted@helio.test")
      await(service.send(user)) shouldBe Right(())
      count(user, Sent) shouldBe 1
    }

    "be written when the outcome is unknown, since the email may have gone out" in {
      val user = freshUser("audit-unknown@helio.test")
      sender.behavior = RecordingEmailSender.Unknown
      await(service.send(user)) shouldBe a[Left[_, _]]
      count(user, Sent) shouldBe 1
    }

    "never be written for a rejected send" in {
      val user = freshUser("audit-rejected@helio.test")
      sender.behavior = RecordingEmailSender.Reject
      await(service.send(user)) shouldBe a[Left[_, _]]
      count(user, Sent) shouldBe 0
    }
  }

  "The verified audit event" should {
    "be written by a successful confirm and by no refusal" in {
      val user = freshUser("audit-confirm@helio.test")
      await(service.send(user)) shouldBe Right(())
      val raw = sender.lastToken.get
      await(service.confirm("not-a-real-token")) shouldBe a[Left[_, _]]
      count(user, Verified) shouldBe 0
      await(service.confirm(raw)) shouldBe Right(())
      count(user, Verified) shouldBe 1
      await(service.confirm(raw)) shouldBe a[Left[_, _]]
      count(user, Verified) shouldBe 1
    }
  }
}
