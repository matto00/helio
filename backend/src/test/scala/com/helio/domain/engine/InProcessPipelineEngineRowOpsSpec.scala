package com.helio.domain.engine

import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** Per-op engine behaviour: select, aggregate, limit, sort and dedupe (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineRowOpsSpec extends AnyWordSpec with Matchers with HelioRouteTest  with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    "select: retains only specified fields" in {
      val cfg  = """{ "fields": ["name", "dept"] }"""
      val step = makeStep("select", cfg)
      val result = run(sampleRows, step)
      result should have size 3
      result.head.keys should contain theSameElementsAs Seq("name", "dept")
      result.head("name") shouldBe "alice"
      result.head.keys should not contain "age"
    }

    // HEL-599 acceptance criteria / task 5.8: a dotted column produced by nested-JSON row
    // materialisation is an exact key, so `select`'s key-set intersection (SelectStep.scala:50)
    // retains it exactly like any other field — this was the field report's failing case
    // ("select with dotted fields silently drops them"), now unblocked once the column exists.
    "select: retains a dotted column produced by nested-JSON flattening" in {
      val nestedRows = Seq(Map("player_id" -> "8800", "stats.pts_ppr" -> 33.7, "team" -> "DAL"))
      val cfg        = """{ "fields": ["player_id", "stats.pts_ppr"] }"""
      val step       = makeStep("select", cfg)
      val result     = run(nestedRows, step)
      result.head.keys should contain theSameElementsAs Seq("player_id", "stats.pts_ppr")
      result.head("stats.pts_ppr") shouldBe 33.7
    }

    "select: silently omits missing fields" in {
      val cfg  = """{ "fields": ["name", "nonexistent"] }"""
      val step = makeStep("select", cfg)
      val result = run(sampleRows, step)
      result.head.keys should contain ("name")
      result.head.keys should not contain "nonexistent"
    }

    "select: returns empty maps when fields list is empty" in {
      val cfg  = """{ "fields": [] }"""
      val step = makeStep("select", cfg)
      val result = run(sampleRows, step)
      result should have size 3
      result.head.keys shouldBe empty
    }

    // ── aggregate op ────────────────────────────────────────────────────────

    "aggregate: groups and sums a numeric column" in {
      val cfg = """{ "groupBy": [{"name":"dept","type":"string"}],
                    "aggregations": [{"alias":"total_age","fn":"sum","field":"age"}] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      val engRow = result.find(_("dept") == "eng").get
      engRow("total_age") shouldBe (30.0 + 0.0)
      val mktRow = result.find(_("dept") == "mkt").get
      mktRow("total_age") shouldBe 25.0
    }

    "aggregate: computes avg of a numeric column per group" in {
      val cfg = """{ "groupBy": [{"name":"dept","type":"string"}],
                    "aggregations": [{"alias":"avg_age","fn":"avg","field":"age"}] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      val engRow = result.find(_("dept") == "eng").get
      engRow("avg_age") shouldBe (30.0 / 2)
    }

    "aggregate: computes min and max of a numeric column" in {
      val cfg = """{ "groupBy": [{"name":"dept","type":"string"}],
                    "aggregations": [
                      {"alias":"min_age","fn":"min","field":"age"},
                      {"alias":"max_age","fn":"max","field":"age"}
                    ] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(sampleRows, step)
      val engRow = result.find(_("dept") == "eng").get
      engRow("min_age") shouldBe 0.0
      engRow("max_age") shouldBe 30.0
    }

    "aggregate: counts non-null values per group" in {
      val rows = Seq(
        Map[String, Any]("dept" -> "eng", "score" -> 10.0),
        Map[String, Any]("dept" -> "eng", "score" -> null),
        Map[String, Any]("dept" -> "mkt", "score" -> 5.0)
      )
      val cfg = """{ "groupBy": [{"name":"dept","type":"string"}],
                    "aggregations": [{"alias":"n","fn":"count","field":"score"}] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(rows, step)
      val engRow = result.find(_("dept") == "eng").get
      engRow("n") shouldBe 1L  // only non-null counted
      val mktRow = result.find(_("dept") == "mkt").get
      mktRow("n") shouldBe 1L
    }

    "aggregate: empty groupBy collapses all rows into one group" in {
      val cfg = """{ "groupBy": [],
                    "aggregations": [{"alias":"total","fn":"sum","field":"age"}] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(sampleRows, step)
      result should have size 1
      result.head("total") shouldBe (30.0 + 25.0 + 0.0)
    }

    "aggregate: null-safe — skips null values for sum/avg/min/max" in {
      val rows = Seq(
        Map[String, Any]("dept" -> "eng", "score" -> null),
        Map[String, Any]("dept" -> "eng", "score" -> null)
      )
      val cfg = """{ "groupBy": [{"name":"dept","type":"string"}],
                    "aggregations": [
                      {"alias":"total","fn":"sum","field":"score"},
                      {"alias":"avg","fn":"avg","field":"score"},
                      {"alias":"mn","fn":"min","field":"score"},
                      {"alias":"mx","fn":"max","field":"score"}
                    ] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(rows, step)
      result should have size 1
      result.head("total") shouldBe 0.0         // sum of empty seq
      result.head("avg").asInstanceOf[AnyRef]   shouldBe null
      result.head("mn").asInstanceOf[AnyRef]    shouldBe null
      result.head("mx").asInstanceOf[AnyRef]    shouldBe null
    }

    "aggregate: malformed config — missing aggregations key yields empty agg map" in {
      val cfg = """{ "groupBy": [{"name":"dept","type":"string"}] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(sampleRows, step)
      // No aggregation columns — each group row only has the groupBy key
      result should have size 2
      result.head.keys should contain ("dept")
    }

    "aggregate: malformed config — missing groupBy key treats all rows as one group" in {
      val cfg = """{ "aggregations": [{"alias":"total","fn":"sum","field":"age"}] }"""
      val step   = makeStep("aggregate", cfg)
      val result = run(sampleRows, step)
      result should have size 1
      result.head("total") shouldBe (30.0 + 25.0 + 0.0)
    }

    // ── limit op ─────────────────────────────────────────────────────────────

    "limit: truncates output to N rows" in {
      val cfg  = """{ "count": 2 }"""
      val step = makeStep("limit", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      result.head("name") shouldBe "alice"
      result(1)("name") shouldBe "bob"
    }

    "limit: count greater than total rows returns all rows" in {
      val cfg  = """{ "count": 100 }"""
      val step = makeStep("limit", cfg)
      val result = run(sampleRows, step)
      result should have size sampleRows.size
    }

    "limit: count = 0 is a no-op and returns all rows" in {
      val cfg  = """{ "count": 0 }"""
      val step = makeStep("limit", cfg)
      val result = run(sampleRows, step)
      result should have size sampleRows.size
    }

    // ── sort op ──────────────────────────────────────────────────────────────

    "sort: sorts rows ascending by a string column" in {
      val cfg  = """{ "sortBy": [{ "field": "name", "direction": "asc" }] }"""
      val step = makeStep("sort", cfg)
      val result = run(sampleRows, step)
      result.map(_("name")) shouldBe Seq("alice", "bob", "carol")
    }

    "sort: sorts rows descending by a string column" in {
      val cfg  = """{ "sortBy": [{ "field": "name", "direction": "desc" }] }"""
      val step = makeStep("sort", cfg)
      val result = run(sampleRows, step)
      result.map(_("name")) shouldBe Seq("carol", "bob", "alice")
    }

    "sort: multi-column sort — primary key takes precedence" in {
      val rows = Seq(
        Map[String, Any]("dept" -> "eng", "name" -> "carol"),
        Map[String, Any]("dept" -> "mkt", "name" -> "alice"),
        Map[String, Any]("dept" -> "eng", "name" -> "alice")
      )
      val cfg  = """{ "sortBy": [
        { "field": "dept", "direction": "asc" },
        { "field": "name", "direction": "asc" }
      ] }"""
      val step   = makeStep("sort", cfg)
      val result = run(rows, step)
      // Primary: dept asc (eng before mkt); Secondary: name asc within dept
      result.map(r => (r("dept"), r("name"))) shouldBe Seq(
        ("eng", "alice"),
        ("eng", "carol"),
        ("mkt", "alice")
      )
    }

    "sort: nulls sort last for ascending direction" in {
      val rows = Seq(
        Map[String, Any]("name" -> "bob",  "score" -> 10.0),
        Map[String, Any]("name" -> "alice","score" -> null),
        Map[String, Any]("name" -> "carol","score" -> 5.0)
      )
      val cfg  = """{ "sortBy": [{ "field": "score", "direction": "asc" }] }"""
      val step = makeStep("sort", cfg)
      val result = run(rows, step)
      result.map(_("name")) shouldBe Seq("carol", "bob", "alice")
    }

    "sort: nulls sort last for descending direction" in {
      val rows = Seq(
        Map[String, Any]("name" -> "bob",  "score" -> 10.0),
        Map[String, Any]("name" -> "alice","score" -> null),
        Map[String, Any]("name" -> "carol","score" -> 5.0)
      )
      val cfg  = """{ "sortBy": [{ "field": "score", "direction": "desc" }] }"""
      val step = makeStep("sort", cfg)
      val result = run(rows, step)
      result.map(_("name")) shouldBe Seq("bob", "carol", "alice")
    }

    "sort: empty sortBy array is a no-op" in {
      val cfg  = """{ "sortBy": [] }"""
      val step = makeStep("sort", cfg)
      val result = run(sampleRows, step)
      result should have size sampleRows.size
      result.map(_("name")) shouldBe sampleRows.map(_("name"))
    }

    // ── dedupe op (HEL-382) ────────────────────────────────────────────────────

    "dedupe: whole-row distinct removes exact-duplicate rows, preserving first-seen order" in {
      val rows = Seq(
        Map[String, Any]("a" -> 1.0, "b" -> 2.0),
        Map[String, Any]("a" -> 1.0, "b" -> 2.0),
        Map[String, Any]("a" -> 1.0, "b" -> 3.0)
      )
      val cfg  = """{ "keys": [], "keep": "first" }"""
      val step = makeStep("dedupe", cfg)
      val result = run(rows, step)
      result shouldBe Seq(
        Map[String, Any]("a" -> 1.0, "b" -> 2.0),
        Map[String, Any]("a" -> 1.0, "b" -> 3.0)
      )
    }

    "dedupe: key-set dedupe with keep=first keeps the first occurrence per key" in {
      val rows = Seq(
        Map[String, Any]("id" -> 1.0, "v" -> "a"),
        Map[String, Any]("id" -> 2.0, "v" -> "b"),
        Map[String, Any]("id" -> 1.0, "v" -> "c")
      )
      val cfg  = """{ "keys": ["id"], "keep": "first" }"""
      val step = makeStep("dedupe", cfg)
      val result = run(rows, step)
      result shouldBe Seq(
        Map[String, Any]("id" -> 1.0, "v" -> "a"),
        Map[String, Any]("id" -> 2.0, "v" -> "b")
      )
    }

    "dedupe: key-set dedupe with keep=last keeps the last occurrence per key, at its original position" in {
      val rows = Seq(
        Map[String, Any]("id" -> 1.0, "v" -> "a"),
        Map[String, Any]("id" -> 2.0, "v" -> "b"),
        Map[String, Any]("id" -> 1.0, "v" -> "c")
      )
      val cfg  = """{ "keys": ["id"], "keep": "last" }"""
      val step = makeStep("dedupe", cfg)
      val result = run(rows, step)
      result shouldBe Seq(
        Map[String, Any]("id" -> 2.0, "v" -> "b"),
        Map[String, Any]("id" -> 1.0, "v" -> "c")
      )
    }

    "dedupe: null values for a key field collapse together" in {
      val rows = Seq(
        Map[String, Any]("region" -> null, "v" -> 1.0),
        Map[String, Any]("region" -> null, "v" -> 2.0)
      )
      val cfg  = """{ "keys": ["region"], "keep": "first" }"""
      val step = makeStep("dedupe", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("region" -> null, "v" -> 1.0))
    }

    "dedupe: missing keep field defaults to first" in {
      val rows = Seq(
        Map[String, Any]("id" -> 1.0, "v" -> "a"),
        Map[String, Any]("id" -> 1.0, "v" -> "b")
      )
      val cfg  = """{ "keys": ["id"] }"""
      val step = makeStep("dedupe", cfg)
      val result = run(rows, step)
      result shouldBe Seq(Map[String, Any]("id" -> 1.0, "v" -> "a"))
    }

    "dedupe: preserves the relative order of surviving rows (stable filter)" in {
      val rows = Seq(
        Map[String, Any]("id" -> 3.0, "v" -> "x"),
        Map[String, Any]("id" -> 1.0, "v" -> "y"),
        Map[String, Any]("id" -> 2.0, "v" -> "z"),
        Map[String, Any]("id" -> 1.0, "v" -> "w")
      )
      val cfg  = """{ "keys": ["id"], "keep": "first" }"""
      val step = makeStep("dedupe", cfg)
      val result = run(rows, step)
      result.map(_("id")) shouldBe Seq(3.0, 1.0, 2.0)
    }
  }
}
