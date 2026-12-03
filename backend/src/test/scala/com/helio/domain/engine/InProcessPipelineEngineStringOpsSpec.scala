package com.helio.domain.engine

import com.helio.domain.model.{AssertionSink, TruncationSink}
import com.helio.domain.model.UserId
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.domain.model.{DataSourceId, Pipeline, PipelineId, DatasetSource}
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** Per-op engine behaviour: fillnull and stringops, plus the InProcessExecutionBackend parity check (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineStringOpsSpec extends AnyWordSpec with Matchers with HelioRouteTest  with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    // ── fillnull op (HEL-388) ──────────────────────────────────────────────────

    "fillnull: constant strategy fills only null cells" in {
      val rows = Seq(
        Map[String, Any]("region" -> null, "v" -> 1.0),
        Map[String, Any]("region" -> "east", "v" -> 2.0)
      )
      val cfg  = """{ "columns": ["region"], "strategy": "constant", "value": "unknown" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result shouldBe Seq(
        Map[String, Any]("region" -> "unknown", "v" -> 1.0),
        Map[String, Any]("region" -> "east", "v" -> 2.0)
      )
    }

    "fillnull: constant strategy treats a missing key as null" in {
      val rows = Seq(Map[String, Any]("v" -> 1.0))
      val cfg  = """{ "columns": ["region"], "strategy": "constant", "value": "unknown" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("region" -> "unknown", "v" -> 1.0))
    }

    "fillnull: constant strategy without a value fails with a descriptive error" in {
      val rows = Seq(Map[String, Any]("region" -> null))
      val cfg  = """{ "columns": ["region"], "strategy": "constant" }"""
      val step = makeStep("fillnull", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include("value")
    }

    "fillnull: columns not listed are untouched" in {
      val rows = Seq(Map[String, Any]("region" -> null, "other" -> null))
      val cfg  = """{ "columns": ["region"], "strategy": "constant", "value": "x" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("region" -> "x", "other" -> null))
    }

    "fillnull: forwardFill carries the last non-null value in original row order" in {
      val rows = Seq(
        Map[String, Any]("price" -> 10.0),
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> 20.0)
      )
      val cfg  = """{ "columns": ["price"], "strategy": "forwardFill" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result.map(_("price")) shouldBe Seq(10.0, 10.0, 10.0, 20.0)
    }

    "fillnull: forwardFill leaves a leading null region null" in {
      val rows = Seq(
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> 5.0)
      )
      val cfg  = """{ "columns": ["price"], "strategy": "forwardFill" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result.map(_("price")) shouldBe Seq(null, null, 5.0)
    }

    "fillnull: mean strategy imputes the column mean of non-null values" in {
      val rows = Seq(
        Map[String, Any]("price" -> 10.0),
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> 20.0)
      )
      val cfg  = """{ "columns": ["price"], "strategy": "mean" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result.map(_("price")) shouldBe Seq(10.0, 15.0, 20.0)
    }

    "fillnull: median strategy imputes the column median of non-null values" in {
      val rows = Seq(
        Map[String, Any]("price" -> 1.0),
        Map[String, Any]("price" -> 3.0),
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> 100.0)
      )
      val cfg  = """{ "columns": ["price"], "strategy": "median" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result.map(_("price")) shouldBe Seq(1.0, 3.0, 3.0, 100.0)
    }

    "fillnull: mode strategy imputes the most frequent value, ties broken by first-encountered" in {
      val rows = Seq(
        Map[String, Any]("region" -> "east"),
        Map[String, Any]("region" -> "west"),
        Map[String, Any]("region" -> null)
      )
      val cfg  = """{ "columns": ["region"], "strategy": "mode" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result.map(_("region")) shouldBe Seq("east", "west", "east")
    }

    "fillnull: all-null column stays null under a statistic strategy" in {
      val rows = Seq(
        Map[String, Any]("price" -> null),
        Map[String, Any]("price" -> null)
      )
      val cfg  = """{ "columns": ["price"], "strategy": "mean" }"""
      val step = makeStep("fillnull", cfg)
      val result = run(rows, step)
      result.map(_("price")) shouldBe Seq(null, null)
    }

    "fillnull: unsupported strategy fails with a descriptive error naming the invalid value" in {
      val rows = Seq(Map[String, Any]("a" -> null))
      val cfg  = """{ "columns": ["a"], "strategy": "bogus" }"""
      val step = makeStep("fillnull", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include("bogus")
    }

    // ── stringops op (HEL-389) ──────────────────────────────────────────────────

    "stringops: trim removes leading/trailing whitespace" in {
      val rows = Seq(Map[String, Any]("name" -> "  Ada  "))
      val cfg  = """{ "operation": "trim", "field": "name", "outputColumn": "name" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("name" -> "Ada"))
    }

    "stringops: upper converts to uppercase" in {
      val rows = Seq(Map[String, Any]("code" -> "ab-12"))
      val cfg  = """{ "operation": "upper", "field": "code", "outputColumn": "code" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("code" -> "AB-12"))
    }

    "stringops: lower converts to lowercase" in {
      val rows = Seq(Map[String, Any]("code" -> "AB-12"))
      val cfg  = """{ "operation": "lower", "field": "code", "outputColumn": "code" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("code" -> "ab-12"))
    }

    "stringops: split takes an indexed segment" in {
      val rows = Seq(Map[String, Any]("path" -> "a/b/c"))
      val cfg  = """{ "operation": "split", "field": "path", "separator": "/", "index": 1, "outputColumn": "segment" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("path" -> "a/b/c", "segment" -> "b"))
    }

    "stringops: split with an out-of-bounds index yields null" in {
      val rows = Seq(Map[String, Any]("path" -> "a/b/c"))
      val cfg  = """{ "operation": "split", "field": "path", "separator": "/", "index": 5, "outputColumn": "segment" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result.head("segment").asInstanceOf[AnyRef] shouldBe null
    }

    "stringops: split with a negative index yields null" in {
      val rows = Seq(Map[String, Any]("path" -> "a/b/c"))
      val cfg  = """{ "operation": "split", "field": "path", "separator": "/", "index": -1, "outputColumn": "segment" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result.head("segment").asInstanceOf[AnyRef] shouldBe null
    }

    "stringops: split missing separator fails at execute time before any row is processed" in {
      val rows = Seq(Map[String, Any]("path" -> "a/b/c"))
      val cfg  = """{ "operation": "split", "field": "path", "index": 1, "outputColumn": "segment" }"""
      val step = makeStep("stringops", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include("separator")
    }

    "stringops: split missing index fails at execute time before any row is processed" in {
      val rows = Seq(Map[String, Any]("path" -> "a/b/c"))
      val cfg  = """{ "operation": "split", "field": "path", "separator": "/", "outputColumn": "segment" }"""
      val step = makeStep("stringops", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include("index")
    }

    "stringops: extractRegex extracts the first capturing group" in {
      val rows = Seq(Map[String, Any]("email" -> "ada@example.com"))
      val cfg  = """{ "operation": "extractRegex", "field": "email", "pattern": "^([^@]+)@", "outputColumn": "localPart" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("email" -> "ada@example.com", "localPart" -> "ada"))
    }

    "stringops: extractRegex with no match yields null" in {
      val rows = Seq(Map[String, Any]("email" -> "not-an-email"))
      val cfg  = """{ "operation": "extractRegex", "field": "email", "pattern": "^([^@]+)@", "outputColumn": "localPart" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result.head("localPart").asInstanceOf[AnyRef] shouldBe null
    }

    "stringops: extractRegex pattern without a capturing group fails at execute time" in {
      val rows = Seq(Map[String, Any]("email" -> "ada@example.com"))
      val cfg  = """{ "operation": "extractRegex", "field": "email", "pattern": "[^@]+", "outputColumn": "localPart" }"""
      val step = makeStep("stringops", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include("[^@]+")
      ex.getMessage should include("capturing group")
    }

    "stringops: concat joins named fields with a separator" in {
      val rows = Seq(Map[String, Any]("first" -> "Ada", "last" -> "Lovelace"))
      val cfg  = """{ "operation": "concat", "fields": ["first", "last"], "separator": " ", "outputColumn": "fullName" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("first" -> "Ada", "last" -> "Lovelace", "fullName" -> "Ada Lovelace"))
    }

    "stringops: concat treats a missing/null field as an empty string, not whole-output null" in {
      val rows = Seq(Map[String, Any]("first" -> "Ada", "last" -> "Lovelace"))
      val cfg  = """{ "operation": "concat", "fields": ["first", "middle", "last"], "separator": " ", "outputColumn": "fullName" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result.head("fullName") shouldBe "Ada  Lovelace"
    }

    "stringops: a null/missing source field yields null for single-field operations" in {
      val rows = Seq(Map[String, Any]("name" -> null))
      val cfg  = """{ "operation": "trim", "field": "name", "outputColumn": "name" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result.head("name").asInstanceOf[AnyRef] shouldBe null
    }

    "stringops: outputColumn distinct from field appends a new column, preserving the source field" in {
      val rows = Seq(Map[String, Any]("code" -> "ab-12", "name" -> "foo"))
      val cfg  = """{ "operation": "upper", "field": "code", "outputColumn": "codeUpper" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("code" -> "ab-12", "codeUpper" -> "AB-12", "name" -> "foo"))
    }

    "stringops: row count is unchanged by the op" in {
      val rows = Seq(
        Map[String, Any]("name" -> "a"),
        Map[String, Any]("name" -> "b"),
        Map[String, Any]("name" -> "c")
      )
      val cfg  = """{ "operation": "upper", "field": "name", "outputColumn": "name" }"""
      val step = makeStep("stringops", cfg)
      val result = run(rows, step)
      result should have size 3
    }

    "stringops: unsupported operation fails at execute time" in {
      val rows = Seq(Map[String, Any]("code" -> "ab-12"))
      val cfg  = """{ "operation": "reverse", "field": "code", "outputColumn": "code" }"""
      val step = makeStep("stringops", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include("reverse")
      ex.getMessage should include("trim")
    }
  }

  // HEL-330 (design.md task 4.3): parity check — InProcessExecutionBackend.execute must
  // produce the exact same outcome as calling loadRowsWithStats + executeWithStepCounts
  // directly on the same inputs, since it's a verbatim wrapper (no logic change).
  "InProcessExecutionBackend" should {
    "produce the same rows/stepCounts/sourceRowCount/primaryStats as the direct engine calls (task 4.3)" in {
      val ds = DatasetSource(
        id        = DataSourceId("ds-backend-parity"),
        name      = "static-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val staticConfigJson =
        buildStaticConfig(Seq("name"), Seq(Map[String, Any]("name" -> "alice"), Map[String, Any]("name" -> "bob")))
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(Some(staticConfigJson))
      }
      val step = makeStep("rename", """{ "renames": { "name": "renamed" } }""")

      val pipeline = Pipeline(
        id                 = PipelineId("pipeline-parity"),
        name               = "pipe",
        lastRunStatus      = None,
        lastRunAt          = None,
        createdAt          = Instant.now(),
        updatedAt          = Instant.now(),
        ownerId            = UserId("00000000-0000-0000-0000-000000000001")
      )
      val stepRepo = new PipelineStepRepository(null)(ec)
      val backend = new InProcessExecutionBackend(engine, stepRepo)
      val backendOutcome = Await.result(
        backend.execute(pipeline, Vector((pipeline.id.value, ds)), Vector(step), mockRepo, new AssertionSink, new TruncationSink, Set.empty),
        5.seconds
      )

      val (directRows, directCounts) = Await.result(
        engine.loadRowsWithStats(ds, mockRepo).flatMap { case (sourceRows, primaryStats) =>
          engine.executeWithStepCounts(sourceRows, Seq(step), mockRepo).map { case (out, counts) =>
            (out, counts, sourceRows.size.toLong, primaryStats)
          }
        }.map { case (out, counts, _, _) => (out, counts) },
        5.seconds
      )
      val (_, directPrimaryStats) = Await.result(engine.loadRowsWithStats(ds, mockRepo), 5.seconds)

      backendOutcome.rows shouldBe directRows
      backendOutcome.stepCounts shouldBe directCounts
      backendOutcome.sourceRowCount shouldBe 2L
      backendOutcome.primaryStats shouldBe directPrimaryStats
    }
  }
}
