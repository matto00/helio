package com.helio.api.account

import ch.qos.logback.classic.{Level, Logger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.infrastructure.persistence.account.{AccountDeletionJobRepository, AccountOwnedRowsRepository, AccountSharedRowsRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.services.account.{AccountDeletionService, AccountDeletionSteps, ProviderRevocation}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testsupport.AccountDeletionHarness
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._

import java.time.{Duration, Instant}
import scala.concurrent.duration._
import scala.concurrent.{Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-562 D7/D12 (task 4.3): two workers, a lost lease, a provider that never answers, growing pauses, and what is logged
 *  about a job that fails or is old: its id and step, never who it is about. */
class AccountDeletionRetrySpec extends AccountDeletionHarness {

  private def closed(name: String): Account = {
    val account = register(name)
    browser(HttpMethods.POST, "/api/account/deletion", account.session, Some(s"""{"password":"${account.password}"}""")) ~> routes ~> check {
      status shouldBe StatusCodes.Accepted
    }
    account
  }

  private def jobOf(account: Account, column: String): String =
    text(s"SELECT $column::text FROM account_deletions WHERE user_id = '${account.id}'").head

  /** Every line of the job runner while `body` runs, with its level. */
  private def logged(body: => Unit): Vector[(Level, String)] = {
    val logger   = LoggerFactory.getLogger(classOf[AccountDeletionService]).asInstanceOf[Logger]
    val appender = new ListAppender[ILoggingEvent]
    appender.start()
    logger.addAppender(appender)
    try body finally logger.detachAppender(appender)
    appender.list.asScala.toVector.map(e => e.getLevel -> e.getFormattedMessage)
  }

  private def neverNames(lines: Vector[(Level, String)], account: Account): Unit = {
    val name = account.email.takeWhile(_ != '@')
    lines.foreach { case (_, line) => line should (not include account.id and not include account.email and not include name) }
  }

  "Account deletion jobs" should {

    "be claimed by one of two instances that ask at once" in {
      val account = closed("together")
      clock.later(11)
      val release = Promise[Unit]()
      val hold: String => Future[Unit] = step => if (step == "providers") release.future else Future.unit
      val runs = Vector(api.accountDeletionJob(clock, hold), api.accountDeletionJob(clock, hold)).map(_.runPass())
      // One pass finds nothing to claim and ends while the other is still held.
      await(Future.firstCompletedOf(runs)) shouldBe false
      release.success(())
      runs.map(await(_)).sorted shouldBe Vector(false, true)
      count(s"users WHERE id = '${account.id}'") shouldBe 0
    }

    "stop a worker whose lease another one has taken, at its next step" in {
      // A name that no log line's own words contain.
      val account = closed("zylka")
      clock.later(11)
      val release = Promise[Unit]()
      val reached = Promise[Unit]()
      var stepsAfter = Vector.empty[String]
      var done: Future[Boolean] = null
      val lines = logged {
        done = api.accountDeletionJob(clock, step => {
          stepsAfter = stepsAfter :+ step
          if (step == "dashboards") { reached.success(()); release.future } else Future.unit
        }).runPass()
        await(reached.future)
        clock.later(11)
        // The second worker takes the job over and stops in the middle, so the job is still there when the first resumes.
        val second = Promise[Unit]()
        val _ = api.accountDeletionJob(clock, step => if (step == "providers") { second.success(()); Promise[Unit]().future } else Future.unit).runPass()
        await(second.future)
        release.success(())
        await(done) shouldBe false
      }
      stepsAfter.last shouldBe "dashboards"
      lines.filter(_._1 == Level.WARN).map(_._2).mkString should include("lost its lease")
      neverNames(lines, account)
      jobOf(account, "attempts") shouldBe "2"
      clock.later(11)
      await(api.accountDeletionJob(clock).runPass()) shouldBe true
    }

    "run another account's job, and still report an old one, while one job of this process is held" in {
      val held  = closed("mxbrt")
      clock.later(11)
      val release = Promise[Unit]()
      val reached = Promise[Unit]()
      var first = true
      val job = api.accountDeletionJob(clock, step => if (first && step == "providers") { first = false; reached.success(()); release.future } else Future.unit)
      val slow = job.runPass()
      await(reached.future)
      // Already due (the clock runs ahead), while the held job's lease still holds.
      val next = closed("vkzpo")
      await(job.runPass()) shouldBe true
      count(s"users WHERE id = '${next.id}'") shouldBe 0
      count(s"users WHERE id = '${held.id}'") shouldBe 1

      // A day on, the same instance reports the held job although it is still busy with it, and takes it over.
      clock.later(24 * 60)
      val lines = logged { await(job.runPass()) shouldBe true; () }
      lines.filter(_._2.contains("hours old")).map(_._1) shouldBe Vector(Level.ERROR)
      release.success(())
      await(slow) shouldBe false
    }

    "go on when a provider never answers" in {
      val account = closed("hanging")
      clock.later(11)
      val audit       = new AuditEventRepository(ctx)
      val jobs        = new AccountDeletionJobRepository(ctx, audit)
      val sources     = new DataSourceRepository(ctx)
      val credentials = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))
      val steps = new AccountDeletionSteps(
        new AccountOwnedRowsRepository(ctx), new AccountSharedRowsRepository(ctx), jobs, new PipelineRepository(ctx, sources), sources,
        new ConnectorRepository(ctx, credentials), new StoredObjectDeletionRepository(ctx), files,
        Seq(ProviderRevocation("twitch", _ => Promise[Unit]().future)), clock, system.toTyped.classicSystem.scheduler, 200.millis
      )
      await(new AccountDeletionService(jobs, steps, clock).runPass()) shouldBe true
      count(s"users WHERE id = '${account.id}'") shouldBe 0
    }

    "wait 1 minute doubled per failed attempt up to 6 hours, and log an error from the third failure and for an old job" in {
      val account = closed("qorvex")
      val failing = api.accountDeletionJob(clock, step => if (step == "sources") Future.failed(new IllegalStateException(account.email)) else Future.unit)
      val waits   = Vector(1L, 2L, 4L, 8L, 16L, 32L, 64L, 128L, 256L, 360L, 360L)
      clock.later(11)
      val lines = logged {
        waits.zipWithIndex.foreach { case (minutes, i) =>
          await(failing.runPass()) shouldBe false
          jobOf(account, "attempts") shouldBe s"${i + 1}"
          val pause = text(s"SELECT round(extract(epoch FROM (not_before - requested_at)))::text FROM account_deletions WHERE user_id = '${account.id}'").head.toLong
          val sinceRequest = Duration.between(Instant.now(), clock.now()).getSeconds
          (pause - sinceRequest) shouldBe (minutes * 60 +- 30)
          clock.later(minutes + 1)
        }
      }
      val failures = lines.filter(_._2.contains("failed at step sources"))
      failures.map(_._1) shouldBe Vector(Level.WARN, Level.WARN) ++ Vector.fill(9)(Level.ERROR)
      failures.foreach(_._2 should include(jobOf(account, "id")))
      neverNames(lines, account)

      // By now more than 24 hours have passed: one error for the old job, not one per pass.
      clock.later(24 * 60)
      val old = logged {
        val job = api.accountDeletionJob(clock, step => if (step == "sources") Future.failed(new IllegalStateException("x")) else Future.unit)
        await(job.runPass())
        await(job.runPass())
        clock.later(61)
        await(job.runPass())
        ()
      }
      val overdue = old.filter(_._2.contains("hours old"))
      overdue should have size 2
      overdue.foreach { case (level, line) => level shouldBe Level.ERROR; line should (include(jobOf(account, "id")) and include("sources")) }
      neverNames(old, account)
    }
  }
}
