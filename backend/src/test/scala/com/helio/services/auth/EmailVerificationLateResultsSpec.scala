package com.helio.services.auth

import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.email.{AppOrigin, EmailLinkDelivery, EmailSendFailure}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.testkit.RecordingEmailSender
import org.apache.pekko.actor.ActorSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.duration.DurationInt

/** HEL-1715: a provider answer that arrives AFTER the send deadline is still applied. The deadline answers "may still arrive" and
 *  leaves the new link live; a late acceptance then replaces the older links, a late rejection discards the new token, and a link
 *  whose send never got an answer still verifies. */
class EmailVerificationLateResultsSpec extends AnyWordSpec with Matchers with AuthServiceSupport {

  private val classic = ActorSystem("hel1715-late")
  private val sender  = new RecordingEmailSender()

  override def afterAll(): Unit = { classic.terminate(); super.afterAll() }

  // `db` is assigned in `beforeAll`, after construction, so the service is built on first use.
  private lazy val service: EmailVerificationService =
    new EmailVerificationService(
      userRepo,
      new EmailLinkTokenRepository(new DbContext(db, db)),
      AppOrigin.parse("https://app.helio.test").toOption.map(EmailLinkDelivery(sender, _)),
      auditService = null,
      scheduler = classic.scheduler,
      sendDeadline = 300.millis
    )

  private def fresh(email: String): (AuthenticatedUser, String) = {
    cleanDb(); sender.reset()
    await(db.run(sqlu"TRUNCATE TABLE email_link_tokens"))
    val auth = serviceWith(Set.empty)
    register(auth, email)
    val user = AuthenticatedUser(await(userRepo.findByEmail(email)).get.id)
    // Sign-up here sends nothing (this AuthService has no verification collaborator): issue the first link by hand and age it.
    await(service.send(user)) shouldBe Right(())
    val first = sender.lastToken.get
    await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
    (user, first)
  }

  private def liveRows: Int =
    await(db.run(sql"SELECT count(*) FROM email_link_tokens WHERE consumed_at IS NULL AND superseded_at IS NULL".as[Int].head))

  private def allRows: Int = await(db.run(sql"SELECT count(*) FROM email_link_tokens".as[Int].head))

  private def eventually(check: => Boolean): Unit = {
    val until = System.currentTimeMillis() + 5000
    while (!check && System.currentTimeMillis() < until) Thread.sleep(50)
    check shouldBe true
  }

  "A provider answer after the deadline" should {
    "supersede the older links when it is an acceptance" in {
      val (user, first) = fresh("late-accept@helio.test")
      sender.behavior = RecordingEmailSender.Hold
      await(service.send(user)) shouldBe Left(VerificationSendError.MayStillArrive)
      val second = sender.lastToken.get
      liveRows shouldBe 2
      sender.release(Right(()))
      eventually(liveRows == 1)
      await(service.confirm(first)) shouldBe Left(VerificationConfirmError.Expired)
      await(service.confirm(second)) shouldBe Right(())
    }

    "discard the new token when it is a rejection, keeping the earlier link" in {
      val (user, first) = fresh("late-reject@helio.test")
      sender.behavior = RecordingEmailSender.Hold
      await(service.send(user)) shouldBe Left(VerificationSendError.MayStillArrive)
      val second = sender.lastToken.get
      allRows shouldBe 2
      sender.release(Left(EmailSendFailure.Rejected("provider said no")))
      eventually(allRows == 1)
      await(service.confirm(second)) shouldBe Left(VerificationConfirmError.Invalid)
      await(service.confirm(first)) shouldBe Right(())
    }

    "leave a link whose send was never answered usable" in {
      val (user, _) = fresh("late-never@helio.test")
      sender.behavior = RecordingEmailSender.Never
      await(service.send(user)) shouldBe Left(VerificationSendError.MayStillArrive)
      val second = sender.lastToken.get
      await(service.confirm(second)) shouldBe Right(())
    }
  }
}
