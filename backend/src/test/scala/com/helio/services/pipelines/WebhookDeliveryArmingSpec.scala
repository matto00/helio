package com.helio.services.pipelines

import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model._
import com.helio.testsupport.WebhookAutoRunSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** HEL-604 task 4.6 (design D7a, "Durable"): a delivery's arming is marked by its payload id, and one that never
 *  completed is redone by a scheduler tick while it is 30 seconds to 10 minutes old. */
class WebhookDeliveryArmingSpec extends AnyWordSpec with Matchers with WebhookAutoRunSupport {

  private def seed(): (UserId, DataSourceId, PipelineId) = {
    cleanDb()
    val owner  = seedUser()
    val source = seedWebhook(owner)
    (owner, source, seedPipeline(owner, source))
  }

  /** Leaves the source's delivery unarmed, received at `receivedAt`. */
  private def lose(source: DataSourceId, receivedAt: Instant): UUID = {
    val ts = Timestamp.from(receivedAt)
    await(db.run(sqlu"UPDATE webhook_payloads SET run_armed = false, received_at = $ts WHERE data_source_id = ${source.value}"))
    UUID.fromString(await(db.run(sql"SELECT id::text FROM webhook_payloads WHERE data_source_id = ${source.value}".as[String].head)))
  }

  private def armed(source: DataSourceId): Boolean =
    await(db.run(sql"SELECT run_armed FROM webhook_payloads WHERE data_source_id = ${source.value}".as[Boolean].head))

  private def eventually(check: => Boolean): Unit =
    pollUntil(Instant.now().plusSeconds(10))(check) shouldBe true

  "a lost arm" should {
    "be redone once it is 30 seconds old, and no longer after 10 minutes" in {
      val deliveries = newInstance(debounceSeconds = 1L).trigger.deliveries
      for ((age, redone) <- Vector(10L -> false, 31L -> true, 599L -> true, 601L -> false)) {
        val (_, source, pid) = seed()
        lose(source, t0)
        await(deliveries.healLost(() => t0.plusSeconds(age)))
        withClue(s"$age s old: ") {
          armed(source) shouldBe redone
          row(pid).isDefined shouldBe redone
        }
      }
    }

    "be redone by the scheduler tick" in {
      val instance         = newInstance(debounceSeconds = 1L)
      val (_, source, pid) = seed()
      lose(source, Instant.now().minusSeconds(60))
      await(instance.scheduler.tickAndAwaitRuns())
      eventually(armed(source))
      // The run may already have been submitted by the deadline wake.
      eventually(row(pid).isDefined || runCount(pid) > 0)
    }

    "not delay the tick while its arming waits" in {
      val instance             = newInstance(debounceSeconds = 1L)
      val (owner, source, pid) = seed()
      lose(source, Instant.now().minusSeconds(60))
      val holder = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        holder.setAutoCommit(false)
        holder.createStatement().execute(s"SELECT pg_advisory_xact_lock(hashtext('webhook-auto-run:${owner.value}'))")
        await(instance.scheduler.tickAndAwaitRuns())
        armed(source) shouldBe false
        holder.commit()
      } finally holder.close()
      eventually(armed(source))
      eventually(row(pid).isDefined || runCount(pid) > 0)
    }
  }

  "arming a delivery" should {
    "mark only that payload, not the one that replaced it" in {
      val instance             = newInstance(debounceSeconds = 1L)
      val (owner, source, pid) = seed()
      val replaced             = lose(source, t0)
      await(db.run(sqlu"""UPDATE webhook_payloads SET id = gen_random_uuid(), seq = 2 WHERE data_source_id = ${source.value}"""))
      await(instance.trigger.deliveries.delivered(source, owner, replaced, () => t0))
      armed(source) shouldBe false
      row(pid).isDefined shouldBe true
    }

    "leave the delivery unarmed and log it when one pipeline cannot be evaluated, after arming the others" in {
      val (owner, source, first) = seed()
      val second                 = seedPipeline(owner, source)
      val payload                = lose(source, t0)
      val arming = new WebhookDeliveryArming(
        pipelineRootRepo, pipelineRepo, dataSourceRepo, plainRepo,
        pid => if (pid == first) Future.failed(new IllegalStateException("evaluation")) else Future.successful(Vector.empty)
      )
      val logger   = LoggerFactory.getLogger(classOf[WebhookDeliveryArming]).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      logger.addAppender(appender)
      try await(arming.delivered(source, owner, payload, () => t0))
      finally { logger.detachAppender(appender); () }
      armed(source) shouldBe false
      row(first) shouldBe None
      row(second).isDefined shouldBe true
      appender.list.asScala.map(_.getFormattedMessage).exists(_.contains(first.value)) shouldBe true
    }
  }
}
