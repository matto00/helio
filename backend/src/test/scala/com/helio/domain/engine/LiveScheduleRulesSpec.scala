package com.helio.domain.engine

import com.helio.domain.connectors.ConnectorRegistry
import com.helio.domain.model.PipelineStep
import com.helio.domain.util.ScheduleCadence
import com.helio.services.pipelines.LiveScheduleConfig
import com.helio.domain.model.ScheduleKind
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** HEL-2258 D1/D5/D6: the pure rules of live schedules. */
class LiveScheduleRulesSpec extends AnyWordSpec with Matchers {

  private def codes(
      stepOps: Seq[String] = Nil,
      roots: Seq[String] = Seq("dataset"),
      stepSources: Seq[String] = Nil,
      rows: Option[Long] = None
  ): Seq[String] =
    LiveScheduleRules.check(LiveScheduleRules.Input(stepOps, roots, stepSources, rows)).map(_.code)

  "Every step type" should {
    "be either allowed or refused" in {
      val refused = Set("analyzewithai", "generatetext", "upsertsource", "convertformat")
      PipelineStep.Registry.keySet.foreach { op =>
        withClue(op)(codes(stepOps = Seq(op)).nonEmpty shouldBe refused(op))
      }
      refused.subsetOf(PipelineStep.Registry.keySet) shouldBe true
      // An op the estimator has not classified would be refused without anyone deciding it.
      PipelineStep.Registry.keySet.flatMap(op => codes(stepOps = Seq(op))) should not contain "unclassified-op"
      codes(stepOps = Seq("teleport")) shouldBe Seq("unclassified-op")
    }
  }

  "Every source kind" should {
    "be on exactly one side, and every kind billed per read refused" in {
      val registered = ConnectorRegistry.all.map(_.kind).toSet
      (LiveScheduleRules.AllowedSourceKinds intersect LiveScheduleRules.RefusedSourceKinds) shouldBe empty
      (LiveScheduleRules.AllowedSourceKinds union LiveScheduleRules.RefusedSourceKinds) shouldBe registered
      registered.filter(ConnectorRegistry.billedPerRead).subsetOf(LiveScheduleRules.RefusedSourceKinds) shouldBe true
    }

    "be checked for a root and for a source a step reads, an unknown kind included" in {
      codes(roots = Seq("rest_api", "sql", "twitch", "csv", "webhook")) shouldBe empty
      Seq("bigquery", "snowflake", "gcs", "s3", "carrier-pigeon").foreach { kind =>
        withClue(kind) {
          codes(roots = Seq(kind)) shouldBe Seq("source-kind")
          codes(stepSources = Seq(kind)) shouldBe Seq("source-kind")
        }
      }
    }
  }

  "The limits" should {
    "allow 20 steps and 1,000 rows, and refuse one more" in {
      codes(stepOps = Seq.fill(20)("filter")) shouldBe empty
      codes(stepOps = Seq.fill(21)("filter")) shouldBe Seq("too-many-steps")
      codes(rows = Some(1000)) shouldBe empty
      codes(rows = Some(1001)) shouldBe Seq("too-many-rows")
      codes(rows = None) shouldBe empty
    }
  }

  "A live schedule" should {
    "be an interval under 60 seconds" in {
      Seq("5s", "05s", "59s", "1s").foreach(e => withClue(e)(ScheduleCadence.isLive(ScheduleKind.Interval, e) shouldBe true))
      Seq("60s", "100s", "1m", "5m", "1h", "1d", "5s ", "5s\n").foreach(e => withClue(e)(ScheduleCadence.isLive(ScheduleKind.Interval, e) shouldBe false))
      ScheduleCadence.isLive(ScheduleKind.Cron, "5s") shouldBe false
    }

    "be next due one period after its due time, or after now when that has passed" in {
      val due = Instant.parse("2026-03-01T00:00:00Z")
      ScheduleCadence.nextLive(due, due.plusSeconds(1), 5) shouldBe due.plusSeconds(5)
      ScheduleCadence.nextLive(due, due.plusSeconds(5), 5) shouldBe due.plusSeconds(10)
      ScheduleCadence.nextLive(due, due.plusSeconds(60), 5) shouldBe due.plusSeconds(65)
    }
  }

  "The live limits" should {
    "default to 0, 3 and 10 per tier and 16 runs per backend, and read the environment" in {
      LiveScheduleConfig.fromEnv(Map.empty) shouldBe LiveScheduleConfig(0, 3, 10, 16)
      LiveScheduleConfig.fromEnv(Map(
        "LIVE_SCHEDULES_MAX_FREE" -> "1", "LIVE_SCHEDULES_MAX_BETA" -> "0", "LIVE_SCHEDULES_MAX_OWNER" -> "x",
        "LIVE_RUNS_MAX_CONCURRENT" -> "0"
      )) shouldBe LiveScheduleConfig(1, 0, 10, 16)
    }
  }
}
