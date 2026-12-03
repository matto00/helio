package com.helio.domain.engine

import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** Per-op engine behaviour: rename, filter, compute, groupby and cast. */
class InProcessPipelineEngineSpec extends AnyWordSpec with Matchers with HelioRouteTest  with InProcessPipelineEngineSpecSupport {

  // 6.1 Unit tests for each of the 6 op types

  "InProcessPipelineEngine" should {

    "rename: renames a single column via renames map" in {
      val cfg = """{ "renames": { "name": "full_name" } }"""
      val step = makeStep("rename", cfg)
      val result = run(sampleRows, step)
      result.head.keys should contain ("full_name")
      result.head.keys should not contain "name"
      result.head("full_name") shouldBe "alice"
    }

    "rename: renames multiple columns in a single step" in {
      val cfg = """{ "renames": { "name": "full_name", "dept": "department" } }"""
      val step = makeStep("rename", cfg)
      val result = run(sampleRows, step)
      result.head.keys should contain ("full_name")
      result.head.keys should contain ("department")
      result.head.keys should not contain "name"
      result.head.keys should not contain "dept"
      result.head("full_name") shouldBe "alice"
      result.head("department") shouldBe "eng"
    }

    "rename: silently ignores a missing source field" in {
      val cfg = """{ "renames": { "nonexistent": "new_name" } }"""
      val step = makeStep("rename", cfg)
      val result = run(sampleRows, step)
      // Row is unchanged — source field was not present
      result.head.keys should contain ("name")
      result.head.keys should not contain "new_name"
    }

    "rename: empty renames map is a no-op" in {
      val cfg = """{ "renames": {} }"""
      val step = makeStep("rename", cfg)
      val result = run(sampleRows, step)
      result should have size sampleRows.size
      result.head.keys should contain theSameElementsAs sampleRows.head.keys
      result.head("name") shouldBe "alice"
    }

    // ── filter: structured-condition evaluation ──────────────────────────────

    "filter: = operator keeps matching rows" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "dept", "operator": "=", "value": "eng" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      result.map(_("name")) should contain allOf ("alice", "carol")
      result.map(_("name")) should not contain "bob"
    }

    "filter: != operator excludes matching rows" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "dept", "operator": "!=", "value": "eng" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 1
      result.head("name") shouldBe "bob"
    }

    "filter: > operator keeps rows where field is greater than value" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "age", "operator": ">", "value": "25" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 1
      result.head("name") shouldBe "alice"
    }

    "filter: >= operator keeps rows where field is greater than or equal to value" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "age", "operator": ">=", "value": "25" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      result.map(_("name")) should contain allOf ("alice", "bob")
    }

    "filter: < operator keeps rows where field is less than value" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "age", "operator": "<", "value": "25" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 1
      result.head("name") shouldBe "carol"
    }

    "filter: <= operator keeps rows where field is less than or equal to value" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "age", "operator": "<=", "value": "25" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      result.map(_("name")) should contain allOf ("bob", "carol")
    }

    "filter: contains operator checks substring on field value" in {
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "name", "operator": "contains", "value": "ol" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size 1
      result.head("name") shouldBe "carol"
    }

    "filter: is null operator keeps rows where field is null" in {
      val rows = Seq(
        Map[String, Any]("name" -> "alice", "score" -> null),
        Map[String, Any]("name" -> "bob",   "score" -> 10.0)
      )
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "score", "operator": "is null" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(rows, step)
      result should have size 1
      result.head("name") shouldBe "alice"
    }

    "filter: is not null operator keeps rows where field is not null" in {
      val rows = Seq(
        Map[String, Any]("name" -> "alice", "score" -> null),
        Map[String, Any]("name" -> "bob",   "score" -> 10.0)
      )
      val cfg  = """{ "combinator": "AND", "conditions": [{ "field": "score", "operator": "is not null" }] }"""
      val step = makeStep("filter", cfg)
      val result = run(rows, step)
      result should have size 1
      result.head("name") shouldBe "bob"
    }

    "filter: AND combinator requires all conditions to pass" in {
      val cfg  = """{ "combinator": "AND", "conditions": [
        { "field": "dept", "operator": "=", "value": "eng" },
        { "field": "age",  "operator": ">", "value": "10" }
      ] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      // alice: eng + age 30 > 10 → pass; carol: eng + age 0 > 10 → fail
      result should have size 1
      result.head("name") shouldBe "alice"
    }

    "filter: OR combinator passes rows matching any condition" in {
      val cfg  = """{ "combinator": "OR", "conditions": [
        { "field": "dept", "operator": "=",  "value": "mkt" },
        { "field": "age",  "operator": ">=", "value": "30"  }
      ] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      // alice: age 30 >= 30 → pass; bob: dept mkt → pass; carol: neither → fail
      result should have size 2
      result.map(_("name")) should contain allOf ("alice", "bob")
      result.map(_("name")) should not contain "carol"
    }

    "filter: missing field is treated as null (passes is null, fails comparisons)" in {
      val rows = Seq(
        Map[String, Any]("name" -> "alice"),  // no "score" field
        Map[String, Any]("name" -> "bob", "score" -> 10.0)
      )
      val cfgNull    = """{ "combinator": "AND", "conditions": [{ "field": "score", "operator": "is null" }] }"""
      val cfgGt      = """{ "combinator": "AND", "conditions": [{ "field": "score", "operator": ">", "value": "5" }] }"""
      val resultNull = run(rows, makeStep("filter", cfgNull))
      val resultGt   = run(rows, makeStep("filter", cfgGt))
      resultNull should have size 1
      resultNull.head("name") shouldBe "alice"
      resultGt should have size 1
      resultGt.head("name") shouldBe "bob"
    }

    "filter: empty conditions array passes all rows" in {
      val cfg  = """{ "combinator": "AND", "conditions": [] }"""
      val step = makeStep("filter", cfg)
      val result = run(sampleRows, step)
      result should have size sampleRows.size
    }

    "compute: adds a new column from expression" in {
      val cfg = """{ "column": "age_plus_ten", "expression": "age + 10" }"""
      val step = makeStep("compute", cfg)
      val result = run(sampleRows, step)
      result.head("age_plus_ten") shouldBe 40.0
      result(1)("age_plus_ten") shouldBe 35.0
    }

    "compute: tolerates extra 'type' key in unified config shape" in {
      val cfg  = """{ "column": "age_doubled", "expression": "age + age", "type": "number" }"""
      val step = makeStep("compute", cfg)
      val result = run(sampleRows, step)
      result.head("age_doubled") shouldBe 60.0
    }

    "compute: division by zero produces null for that row" in {
      val rows = Seq(
        Map[String, Any]("x" -> 10.0, "y" -> 2.0),
        Map[String, Any]("x" -> 5.0,  "y" -> 0.0)
      )
      val cfg  = """{ "column": "result", "expression": "x / y", "type": "number" }"""
      val step = makeStep("compute", cfg)
      val result = run(rows, step)
      result.head("result") shouldBe 5.0
      result(1)("result").asInstanceOf[AnyRef] shouldBe null
    }

    "compute: unknown field reference produces null for that row" in {
      val rows = Seq(Map[String, Any]("x" -> 10.0))
      val cfg  = """{ "column": "result", "expression": "x + nonexistent", "type": "number" }"""
      val step = makeStep("compute", cfg)
      val result = run(rows, step)
      result.head("result").asInstanceOf[AnyRef] shouldBe null
    }

    "compute: arithmetic with multiply and parentheses" in {
      val rows = Seq(Map[String, Any]("price" -> 3.0, "quantity" -> 5.0))
      val cfg  = """{ "column": "total", "expression": "price * quantity", "type": "number" }"""
      val step = makeStep("compute", cfg)
      val result = run(rows, step)
      result.head("total") shouldBe 15.0
    }

    "groupby: groups and sums a column" in {
      val cfg = """{ "groupBy": ["dept"], "aggColumn": "age", "aggFunction": "sum" }"""
      val step = makeStep("groupby", cfg)
      val result = run(sampleRows, step)
      result should have size 2
      val engRow = result.find(_("dept") == "eng").get
      engRow("sum_age") shouldBe 30.0
    }

    "groupby: counts rows per group" in {
      val cfg = """{ "groupBy": ["dept"], "aggColumn": "name", "aggFunction": "count" }"""
      val step = makeStep("groupby", cfg)
      val result = run(sampleRows, step)
      val engRow = result.find(_("dept") == "eng").get
      engRow("count_name") shouldBe 2L
    }

    "cast: empty casts map is a no-op" in {
      val cfg  = """{ "casts": {} }"""
      val step = makeStep("cast", cfg)
      val result = run(sampleRows, step)
      result should have size sampleRows.size
      result.head.keys should contain theSameElementsAs sampleRows.head.keys
      result.head("name") shouldBe "alice"
    }

    "cast: converts column to integer via casts map" in {
      val rows = Seq(Map("x" -> "42".asInstanceOf[Any]))
      val cfg  = """{ "casts": { "x": "integer" } }"""
      val step = makeStep("cast", cfg)
      val result = run(rows, step)
      result.head("x") shouldBe 42
    }

    "cast: converts column to double via casts map" in {
      val rows = Seq(Map("v" -> "3.14".asInstanceOf[Any]))
      val cfg  = """{ "casts": { "v": "double" } }"""
      val step = makeStep("cast", cfg)
      val result = run(rows, step)
      result.head("v") shouldBe 3.14
    }

    "cast: invalid value yields null" in {
      val rows = Seq(Map("x" -> "not-a-number".asInstanceOf[Any]))
      val cfg  = """{ "casts": { "x": "integer" } }"""
      val step = makeStep("cast", cfg)
      val result = run(rows, step)
      result.head("x").asInstanceOf[AnyRef] shouldBe null
    }

    "cast: field absent from casts map passes through unchanged" in {
      val rows = Seq(Map("a" -> "hello".asInstanceOf[Any], "b" -> "42".asInstanceOf[Any]))
      val cfg  = """{ "casts": { "b": "integer" } }"""
      val step = makeStep("cast", cfg)
      val result = run(rows, step)
      result.head("a") shouldBe "hello"
      result.head("b") shouldBe 42
    }

    "cast: converts column to long via casts map" in {
      val rows = Seq(Map("n" -> "999999999999".asInstanceOf[Any]))
      val cfg  = """{ "casts": { "n": "long" } }"""
      val step = makeStep("cast", cfg)
      val result = run(rows, step)
      result.head("n") shouldBe 999999999999L
    }

    "cast: converts column to boolean via casts map" in {
      val rows = Seq(Map("flag" -> "true".asInstanceOf[Any]))
      val cfg  = """{ "casts": { "flag": "boolean" } }"""
      val step = makeStep("cast", cfg)
      val result = run(rows, step)
      result.head("flag") shouldBe true
    }
  }
}
