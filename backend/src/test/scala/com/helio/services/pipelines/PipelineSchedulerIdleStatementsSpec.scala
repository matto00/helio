package com.helio.services.pipelines

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.time.Instant
import scala.jdk.CollectionConverters._

/** HEL-2258: with no enabled live schedule, a tick issues the same statements as before live schedules existed: the
 *  orphaned-run reaper's and the one candidate read. A GUARD: it passes on the code before the change too. */
class PipelineSchedulerIdleStatementsSpec extends AnyWordSpec with Matchers with PipelineSchedulerServiceFixture {

  private def statements(body: => Unit): Vector[String] = {
    val logger   = LoggerFactory.getLogger("slick.jdbc.JdbcBackend.statement").asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    val prior    = logger.getLevel
    logger.setLevel(Level.DEBUG)
    appender.start(); logger.addAppender(appender)
    try { body; appender.list.asScala.toVector.map(_.getFormattedMessage) }
    finally { logger.detachAppender(appender); logger.setLevel(prior) }
  }

  "A tick with no enabled live schedule" should {
    "run the reaper's statement and one candidate read, and nothing else" in {
      cleanDb(); seedUser()
      fakeClock.set(Instant.parse("2026-03-01T00:00:00Z"))
      seedSchedule(seedStaticPipeline(), nextRunAt = Some(fakeClock.now().plusSeconds(600)), expression = "30m")

      val issued = statements(await(service.tick()))

      withClue(issued.mkString("\n", "\n", "\n")) {
        issued should have size 2
        issued.count(_.contains("pipeline_schedules")) shouldBe 1
        issued.count(_.contains("pipeline_runs")) shouldBe 1
      }
    }
  }
}
