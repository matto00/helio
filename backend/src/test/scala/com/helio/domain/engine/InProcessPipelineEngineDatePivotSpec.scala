package com.helio.domain.engine

import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** Per-op engine behaviour: datebucket and pivot (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineDatePivotSpec extends AnyWordSpec with Matchers with HelioRouteTest  with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    // HEL-378: datebucket — floors a timestamp field to the start of a
    // granularity bucket. See spec.md for the exact scenarios these mirror.

    "datebucket: floors to day" in {
      val rows = Seq(Map("ts" -> "2026-03-17T14:32:00Z".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "day" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe "2026-03-17"
    }

    "datebucket: floors to the Monday of the ISO week (week boundary policy: Monday, not Sunday)" in {
      val rows = Seq(Map("ts" -> "2026-03-19".asInstanceOf[Any])) // a Thursday
      val cfg  = """{ "field": "ts", "granularity": "week" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe "2026-03-16"
    }

    "datebucket: floors to the first of the month" in {
      val rows = Seq(Map("ts" -> "2026-03-17".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "month" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe "2026-03-01"
    }

    "datebucket: floors to the start of the quarter" in {
      val rows = Seq(Map("ts" -> "2026-08-05".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "quarter" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe "2026-07-01"
    }

    "datebucket: floors to the start of the year" in {
      val rows = Seq(Map("ts" -> "2026-08-05".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "year" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe "2026-01-01"
    }

    "datebucket: parses epoch-seconds input" in {
      val rows = Seq(Map("ts" -> "1771286400".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "day" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe a [String]
      result.head("ts").asInstanceOf[String] should fullyMatch regex """\d{4}-\d{2}-\d{2}"""
    }

    "datebucket: parses epoch-milliseconds input (magnitude > 10 digits)" in {
      val rows = Seq(Map("ts" -> "1771286400000".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "day" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts") shouldBe "2026-02-17"
    }

    "datebucket: outputColumn writes to a new field, preserving the source field" in {
      val rows = Seq(Map("ts" -> "2026-03-17T00:00:00Z".asInstanceOf[Any], "name" -> "foo"))
      val cfg  = """{ "field": "ts", "granularity": "month", "outputColumn": "ts_month" }"""
      val step = makeStep("datebucket", cfg)
      val result = run(rows, step)
      result.head("ts")       shouldBe "2026-03-17T00:00:00Z"
      result.head("ts_month") shouldBe "2026-03-01"
      result.head("name")     shouldBe "foo"
    }

    // HEL-639: a single-row, all-unparseable input now trips the zero-parse-rate
    // guard and fails execution (design.md decision 2) rather than silently
    // succeeding with an all-null bucketing — this is the intentional guard
    // behavior change, not a regression. See DateBucketStepSpec for the
    // partially-parseable case, which still nulls only the unparseable row.
    "datebucket: an all-unparseable input fails execution instead of silently yielding null" in {
      val rows = Seq(Map("ts" -> "not-a-date".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "day" }"""
      val step = makeStep("datebucket", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include ("ts")
    }

    "datebucket: unsupported granularity fails at execute time with a descriptive error" in {
      val rows = Seq(Map("ts" -> "2026-03-17".asInstanceOf[Any]))
      val cfg  = """{ "field": "ts", "granularity": "fortnight" }"""
      val step = makeStep("datebucket", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include ("fortnight")
      ex.getMessage should include ("day")
      ex.getMessage should include ("week")
      ex.getMessage should include ("month")
      ex.getMessage should include ("quarter")
      ex.getMessage should include ("year")
    }

    // HEL-375: pivot — reshapes long rows into wide rows grouped by index.
    // See spec.md for the exact scenarios these mirror.

    "pivot: basic pivot with sum" in {
      val rows = Seq(
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 10.0),
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 5.0),
        Map[String, Any]("region" -> "west", "product" -> "gadgets", "revenue" -> 7.0),
        Map[String, Any]("region" -> "east", "product" -> "widgets", "revenue" -> 3.0)
      )
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"sum"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result should have size 2
      val west = result.find(_("region") == "west").get
      west("revenue_widgets") shouldBe 15.0
      west("revenue_gadgets") shouldBe 7.0
      val east = result.find(_("region") == "east").get
      east("revenue_widgets") shouldBe 3.0
      east.keys should not contain "revenue_gadgets"
    }

    "pivot: count agg counts non-null values cells" in {
      val rows = Seq(
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 10.0),
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> null)
      )
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"count"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result.head("revenue_widgets") shouldBe 1L
    }

    "pivot: avg agg averages numeric values" in {
      val rows = Seq(
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 10.0),
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 20.0)
      )
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"avg"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result.head("revenue_widgets") shouldBe 15.0
    }

    "pivot: min agg returns the minimum numeric value" in {
      val rows = Seq(
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 10.0),
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 3.0)
      )
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"min"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result.head("revenue_widgets") shouldBe 3.0
    }

    "pivot: max agg returns the maximum numeric value" in {
      val rows = Seq(
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 10.0),
        Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 3.0)
      )
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"max"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result.head("revenue_widgets") shouldBe 10.0
    }

    "pivot: first agg returns the raw (un-coerced) values cell of the first matching row" in {
      val rows = Seq(
        Map[String, Any]("region" -> "west", "status" -> "open", "label" -> "Needs Review"),
        Map[String, Any]("region" -> "west", "status" -> "open", "label" -> "Second Label")
      )
      val cfg  = """{"index":["region"],"column":"status","values":"label","agg":"first"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result.head("label_open") shouldBe "Needs Review"
    }

    "pivot: rows with a null column value don't block their index group's output row" in {
      val rows = Seq(Map[String, Any]("region" -> "west", "product" -> null, "revenue" -> 10.0))
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"sum"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result should have size 1
      result.head("region") shouldBe "west"
      result.head.keys.count(_.startsWith("revenue_")) shouldBe 0
    }

    "pivot: unsupported agg fails at execute time with a descriptive error" in {
      val rows = Seq(Map[String, Any]("region" -> "west", "product" -> "widgets", "revenue" -> 10.0))
      val cfg  = """{"index":["region"],"column":"product","values":"revenue","agg":"median"}"""
      val step = makeStep("pivot", cfg)
      val ex = intercept[StepExecutionException](run(rows, step))
      ex.getMessage should include ("median")
      ex.getMessage should include ("sum")
      ex.getMessage should include ("count")
      ex.getMessage should include ("avg")
      ex.getMessage should include ("min")
      ex.getMessage should include ("max")
      ex.getMessage should include ("first")
    }

    "pivot: value column wins on collision with an index field name" in {
      // Index field is literally named "revenue_west"; pivoting product="west"
      // on values="revenue" also produces a "revenue_west" value column —
      // design.md decision 2: the later-computed value column wins.
      val rows = Seq(
        Map[String, Any]("revenue_west" -> "placeholder", "product" -> "west", "revenue" -> 10.0)
      )
      val cfg  = """{"index":["revenue_west"],"column":"product","values":"revenue","agg":"sum"}"""
      val step = makeStep("pivot", cfg)
      val result = run(rows, step)

      result.head("revenue_west") shouldBe 10.0
    }
  }
}
