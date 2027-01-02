package com.helio.api.account

import ch.qos.logback.classic.{Level, Logger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.infrastructure.email.EmailSendFailure
import com.helio.infrastructure.persistence.account.{AccountDeletionJobRepository, AccountOwnedRowsRepository, AccountSharedRowsRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.services.account.{AccountDeletionService, AccountDeletionSteps, StuckDeletionNotice}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.RecordingEmailSender
import com.helio.testsupport.AccountDeletionHarness
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.duration._
import scala.concurrent.{Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-2351: the owner gets one email a day about a deletion that is unfinished after 24 hours, whatever the sender does, and
 *  the deletion goes on as before. */
class AccountDeletionStuckNoticeSpec extends AccountDeletionHarness with BeforeAndAfterEach with Eventually {

  implicit override val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds), Span(50, Millis))

  private var appender: ListAppender[ILoggingEvent] = _
  private var accounts: Vector[Account]             = Vector.empty

  private def loggers: Seq[Logger] =
    Seq(classOf[AccountDeletionService], classOf[StuckDeletionNotice]).map(LoggerFactory.getLogger(_).asInstanceOf[Logger])

  override def beforeEach(): Unit = {
    super.beforeEach()
    val _ = run(sqlu"DELETE FROM account_deletions")
    clock.reset()
    mail.reset()
    accounts = Vector.empty
    appender = new ListAppender[ILoggingEvent]
    appender.start()
    loggers.foreach(_.addAppender(appender))
  }

  override def afterEach(): Unit = {
    loggers.foreach(_.detachAppender(appender))
    super.afterEach()
  }

  /** The appender adds to its list under its own lock, and the send's outcome is logged from another thread. */
  private def events: Vector[ILoggingEvent] = appender.synchronized(appender.list.asScala.toVector)

  private def lines: Vector[String] = events.map(_.getFormattedMessage)

  /** Error lines of the notice itself. */
  private def noticeErrors: Vector[String] =
    events.filter(e => e.getLevel == Level.ERROR && e.getLoggerName == classOf[StuckDeletionNotice].getName).map(_.getFormattedMessage)

  private def closed(name: String): Account = {
    val account = register(name)
    browser(HttpMethods.POST, "/api/account/deletion", account.session, Some(s"""{"password":"${account.password}"}""")) ~> routes ~> check {
      status shouldBe StatusCodes.Accepted
    }
    accounts = accounts :+ account
    account
  }

  private def jobOf(account: Account, column: String): String =
    text(s"SELECT $column::text FROM account_deletions WHERE user_id = '${account.id}'").head

  /** Minutes from now (this spec's clock) to the next email that names the job. */
  private def nextNoticeIn(account: Account): Long = {
    val at = text(s"SELECT coalesce(round(extract(epoch FROM owner_notice_after)), 0)::bigint::text FROM account_deletions WHERE user_id = '${account.id}'")
      .head.toLong
    math.round((at - clock.now().getEpochSecond) / 60.0)
  }

  private def failingAtSources: String => Future[Unit] =
    step => if (step == "sources") Future.failed(new IllegalStateException("source refused")) else Future.unit

  private def pass(job: AccountDeletionService): Boolean = await(job.runPass())

  /** Neither an email nor a log line says who a deletion is about, or who is told. */
  private def nobodyIsNamed(): Unit = {
    val captured = lines
    captured should not be empty
    val said    = captured ++ mail.sent.flatMap(m => Seq(m.subject, m.text))
    val secrets = accounts.flatMap(a => Seq(a.id, a.email, a.email.takeWhile(_ != '@'))) ++ OwnerList
    for (line <- said; secret <- secrets) line should not include secret
  }

  /** A job built by hand, for the settings `ApiRoutes` cannot be given. */
  private def jobWithout(sender: Option[RecordingEmailSender], owners: Set[String], afterStep: String => Future[Unit]): AccountDeletionService = {
    val jobs        = new AccountDeletionJobRepository(ctx, new AuditEventRepository(ctx))
    val sources     = new DataSourceRepository(ctx)
    val credentials = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))
    val steps = new AccountDeletionSteps(
      new AccountOwnedRowsRepository(ctx), new AccountSharedRowsRepository(ctx), jobs, new PipelineRepository(ctx, sources), sources,
      new ConnectorRepository(ctx, credentials), new StoredObjectDeletionRepository(ctx), files, Seq.empty, clock,
      system.toTyped.classicSystem.scheduler, 200.millis
    )
    new AccountDeletionService(jobs, steps, clock, new StuckDeletionNotice(jobs, sender, owners, clock), afterStep = afterStep)
  }

  "The owner" should {

    "get one email after 24 hours about a deletion that keeps failing, and one a day after that" in {
      val account = closed("qorvex")
      val job     = deletionJob(failingAtSources)
      clock.later(11)
      pass(job) shouldBe false
      clock.later(23 * 60)
      pass(job) shouldBe false
      mail.sent shouldBe empty

      clock.later(60)
      val tries = jobOf(account, "attempts")
      pass(job) shouldBe false
      mail.sent should have size 1
      val sent = mail.sent.head
      sent.to.toSet shouldBe OwnerList
      sent.subject shouldBe "Helio: an account deletion is stuck"
      sent.text should include(s"Job: ${jobOf(account, "id")}")
      sent.text should include("Stopped at step: sources")
      sent.text should include("Waiting for: 1 day")
      sent.text should include(s"Tries so far: $tries\n")

      clock.later(7 * 60)
      pass(job)
      pass(deletionJob(failingAtSources))
      clock.later(16 * 60)
      pass(job)
      mail.sent should have size 1
      nextNoticeIn(account) should be(60L +- 2)
      clock.later(61)
      pass(job)
      mail.sent should have size 2
      nobodyIsNamed()
    }

    "be told the step of a deletion that hangs without failing" in {
      val account = closed("zylka")
      val reached = Promise[Unit]()
      clock.later(11)
      val held = deletionJob(step => if (step == "providers") { reached.trySuccess(()); Promise[Unit]().future } else Future.unit).runPass()
      await(reached.future)
      held.isCompleted shouldBe false

      clock.later(24 * 60)
      val id = jobOf(account, "id")
      pass(deletionJob()) shouldBe true
      mail.sent.map(_.text).mkString should (include(s"Job: $id") and include("Stopped at step: providers"))
      lines.filter(_.contains("hours old")).mkString should (include(id) and include("providers"))
      nobodyIsNamed()
    }

    "get one email when two instances ask at the same moment" in {
      val account = closed("vkzpo")
      val jobs    = Vector(deletionJob(failingAtSources), deletionJob(failingAtSources))
      (1 to 5).foreach { round =>
        clock.later(24 * 60 + 1)
        jobs.map(_.runPass()).foreach(await(_))
        withClue(s"round $round: ")(mail.sent should have size round.toLong)
      }
      mail.sent.foreach(_.text should include(s"Job: ${jobOf(account, "id")}"))
      nobodyIsNamed()
    }

    "get one email that lists both of two stuck deletions" in {
      val first  = closed("mxbrt")
      val second = closed("hjqpw")
      clock.later(25 * 60)
      pass(deletionJob(failingAtSources))
      mail.sent should have size 1
      mail.sent.head.subject shouldBe "Helio: 2 account deletions are stuck"
      mail.sent.head.text should (include(jobOf(first, "id")) and include(jobOf(second, "id")))
      nobodyIsNamed()
    }

    "be tried again after an hour when the email is refused, while the deletion goes on" in {
      val account = closed("wnfdl")
      mail.behavior = RecordingEmailSender.Reject
      @volatile var broken = true
      val job = deletionJob(step => if (broken) failingAtSources(step) else Future.unit)
      clock.later(25 * 60)
      pass(job) shouldBe false
      mail.sent should have size 1
      eventually(nextNoticeIn(account) should be(60L +- 2))
      eventually(noticeErrors should have size 1)
      noticeErrors.head should include(jobOf(account, "id"))

      clock.later(50)
      val tries = jobOf(account, "attempts").toInt
      pass(job) shouldBe false
      mail.sent should have size 1
      jobOf(account, "attempts").toInt shouldBe tries + 1
      clock.later(11)
      pass(job)
      mail.sent should have size 2
      eventually(noticeErrors should have size 2)
      eventually(nextNoticeIn(account) should be(60L +- 2))
      broken = false
      clock.later(6 * 60 + 1)
      pass(job) shouldBe true
      count(s"users WHERE id = '${account.id}'") shouldBe 0
      nobodyIsNamed()
    }

    Seq(("no email sender", "tbnqz", false, OwnerList), ("no owner address", "lcvxm", true, Set.empty[String])).foreach {
      case (what, name, withSender, owners) =>
        s"get nothing and have it logged with $what, while the deletion goes on" in {
          val account = closed(name)
          @volatile var broken = true
          val job = jobWithout(Option.when(withSender)(mail), owners, step => if (broken) failingAtSources(step) else Future.unit)
          clock.later(25 * 60)
          pass(job) shouldBe false
          eventually(nextNoticeIn(account) should be(60L +- 2))
          eventually(noticeErrors should have size 1)
          noticeErrors.head should include(jobOf(account, "id"))
          clock.later(50)
          pass(job) shouldBe false
          noticeErrors should have size 1
          clock.later(11)
          pass(job)
          eventually(noticeErrors should have size 2)
          eventually(nextNoticeIn(account) should be(60L +- 2))
          mail.sent shouldBe empty
          broken = false
          clock.later(6 * 60 + 1)
          pass(job) shouldBe true
          nobodyIsNamed()
        }
    }

    Seq(
      ("the connection fails", "gbrtk", RecordingEmailSender.Unknown),
      ("the send's future fails", "pmzqd", RecordingEmailSender.Fail),
      ("the send throws at the call", "rskwn", RecordingEmailSender.Throw)
    ).foreach { case (what, name, behavior) =>
      s"wait a day for the next email when $what, while the deletion goes on" in {
        val account = closed(name)
        mail.behavior = behavior
        val job = deletionJob(failingAtSources)
        clock.later(25 * 60)
        pass(job) shouldBe false
        mail.sent should have size 1
        eventually(noticeErrors should have size 1)
        noticeErrors.head should include(jobOf(account, "id"))
        jobOf(account, "attempts") shouldBe "1"
        nextNoticeIn(account) should be(24L * 60 +- 2)

        clock.later(23 * 60)
        pass(job)
        mail.sent should have size 1
        jobOf(account, "attempts") shouldBe "2"
        clock.later(61)
        pass(job)
        mail.sent should have size 2
        eventually(noticeErrors should have size 2)
        nobodyIsNamed()
      }
    }

    "keep the next email of a later claim when an earlier send is refused only after it" in {
      val account = closed("dkwpt")
      val job     = deletionJob(failingAtSources)
      mail.behavior = RecordingEmailSender.Hold
      clock.later(25 * 60)
      pass(job) shouldBe false
      clock.later(25 * 60)
      mail.behavior = RecordingEmailSender.Accept
      pass(job) shouldBe false
      mail.sent should have size 2

      mail.release(Left(EmailSendFailure.Rejected("provider said no")))
      eventually(noticeErrors should have size 1)
      // The release is asked for right after that line; there is nothing to wait for when it changes nothing.
      Thread.sleep(500)
      nextNoticeIn(account) should be(24L * 60 +- 2)
      nobodyIsNamed()
    }

    "not hold up a deletion when the provider never answers" in {
      val account = closed("fjdlx")
      mail.behavior = RecordingEmailSender.Never
      clock.later(25 * 60)
      pass(deletionJob()) shouldBe true
      mail.sent should have size 1
      count(s"users WHERE id = '${account.id}'") shouldBe 0
      nobodyIsNamed()
    }
  }
}
