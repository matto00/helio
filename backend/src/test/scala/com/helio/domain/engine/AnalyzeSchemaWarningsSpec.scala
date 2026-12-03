package com.helio.domain.engine

import com.helio.domain.engine.AnalyzeSchemaWarningsTestSupport.{Missing, codes, f, node, warnings}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1235: schema-only, non-blocking analyze warnings (missing referenced field, join-key type
 *  mismatch, join column rename). Every case runs the REAL `analyzeNodes` and feeds its
 *  projections to the pass, exactly as `PipelineService` does.
 *
 *  Task 1.1 (D3 exclusion list), verified against `PipelineAnalyzeService`: ops that ALREADY
 *  report an unknown field as a blocking `validationError` and are therefore never checked by the
 *  warning pass: compute (ExpressionEvaluator.validate), convertformat, analyzewithai,
 *  generatetext, splittext, extractheadings, chunkbytokencount, pivot, unpivot, assert.
 *  The checked ops (the reference table in `AnalyzeSchemaWarnings.referencedFields`) are filter,
 *  sort, dedupe, select, rename, cast, datebucket, window, fillnull, stringops, aggregate, groupby,
 *  lookup (sourceKey) and join (joinKey). */
class AnalyzeSchemaWarningsSpec extends AnyWordSpec with Matchers {

  // ---------------------------------------------------------------- missing field

  "missing referenced field" should {

    "warn for count(amount) over a step whose output is (category,total) -- the HEL-1069 shape" in {
      val roots = Map("L" -> Vector(f("category"), f("amount", "float")))
      val steps = Vector(
        node("s1", None, 0, "aggregate",
          """{"groupBy":[{"name":"category","type":"string"}],"aggregations":[{"alias":"total","fn":"sum","field":"amount"}]}"""),
        node("s2", Some("s1"), 1, "aggregate",
          """{"groupBy":[],"aggregations":[{"alias":"n","fn":"count","field":"amount"}]}""")
      )
      val projections = PipelineAnalyzeService.analyzeNodes(steps, roots)
      projections("s2").validationError shouldBe None
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("s2" -> Missing)
      ws.head.message should include("'amount'")
      ws.head.message should include("not found in this step's inferred input schema")
      ws.head.message should include("available: category, total")
    }

    // One row per reference-table op: a missing field warns, a present one does not.
    val tableRows: Vector[(String, String, String, String)] = Vector(
      ("filter", """{"combinator":"AND","conditions":[{"field":"%s","operator":"=","value":"1"}]}""", "a", "nope"),
      ("sort", """{"sortBy":[{"field":"%s","direction":"asc"}]}""", "a", "nope"),
      ("dedupe", """{"keys":["%s"],"keep":"first"}""", "a", "nope"),
      ("select", """{"fields":["%s"]}""", "a", "nope"),
      ("rename", """{"renames":{"%s":"z"}}""", "a", "nope"),
      ("cast", """{"casts":{"%s":"integer"}}""", "a", "nope"),
      ("datebucket", """{"field":"%s","granularity":"day"}""", "a", "nope"),
      ("window", """{"partitionBy":["%s"],"orderBy":[],"function":"row_number","outputColumn":"rn"}""", "a", "nope"),
      ("window", """{"partitionBy":[],"orderBy":[{"field":"%s","direction":"asc"}],"function":"row_number","outputColumn":"rn"}""", "a", "nope"),
      ("window", """{"partitionBy":[],"orderBy":[],"function":"lag","field":"%s","outputColumn":"rn"}""", "a", "nope"),
      ("fillnull", """{"columns":["%s"],"strategy":"constant","value":"0"}""", "a", "nope"),
      ("stringops", """{"operation":"upper","field":"%s","outputColumn":"o"}""", "a", "nope"),
      ("stringops", """{"operation":"concat","fields":["%s"],"outputColumn":"o"}""", "a", "nope"),
      ("aggregate", """{"groupBy":[{"name":"%s","type":"string"}],"aggregations":[]}""", "a", "nope"),
      ("aggregate", """{"groupBy":[],"aggregations":[{"alias":"t","fn":"sum","field":"%s"}]}""", "a", "nope"),
      ("groupby", """{"groupBy":["%s"],"aggColumn":"a","aggFunction":"count"}""", "a", "nope"),
      ("groupby", """{"groupBy":["a"],"aggColumn":"%s","aggFunction":"count"}""", "a", "nope"),
      ("lookup", """{"secondaryInput":{"kind":"source","dataSourceId":"ds"},"sourceKey":"%s","lookupKey":"k","columns":["c"]}""", "a", "nope")
    )
    tableRows.zipWithIndex.foreach { case ((op, template, present, absent), idx) =>
      s"check $op reference variant #$idx" in {
        val roots = Map("L" -> Vector(f("a"), f("b")))
        def run(name: String) = warnings(Vector(node("s", None, 0, op, template.format(name))), roots)
        run(present) shouldBe empty
        val ws = run(absent)
        codes(ws) shouldBe Vector("s" -> Missing)
        ws.head.message should include(s"'$absent'")
      }
    }

    "never treat a 'no field' value as a reference" in {
      val roots = Map("L" -> Vector(f("a")))
      val cases = Vector(
        "aggregate" -> """{"groupBy":[],"aggregations":[{"alias":"n","fn":"count","field":""}]}""",
        "filter"    -> """{"combinator":"AND","conditions":[{"field":"","operator":"=","value":"1"}]}""",
        "window"    -> """{"partitionBy":[],"orderBy":[],"function":"rank","outputColumn":"rn"}""",
        "groupby"   -> """{"groupBy":["a"],"aggColumn":"","aggFunction":"count"}""",
        "dedupe"    -> """{"keys":[],"keep":"first"}"""
      )
      cases.foreach { case (op, cfg) =>
        withClue(op) { warnings(Vector(node("s", None, 0, op, cfg)), roots) shouldBe empty }
      }
    }

    "not warn for output-only names (aliases, new column names)" in {
      val roots = Map("L" -> Vector(f("a")))
      warnings(Vector(node("s", None, 0, "stringops", """{"operation":"upper","field":"a","outputColumn":"brand_new"}""")), roots) shouldBe empty
    }

    "emit one warning per distinct missing field" in {
      val roots = Map("L" -> Vector(f("a")))
      val ws = warnings(Vector(node("s", None, 0, "select", """{"fields":["x","x","y","a"]}""")), roots)
      ws.map(_.message.contains("'x'")) should contain(true)
      ws should have size 2
    }

    "cap the available-field list" in {
      val roots = Map("L" -> (1 to 30).map(i => f(s"c$i")).toVector)
      val ws = warnings(Vector(node("s", None, 0, "select", """{"fields":["nope"]}""")), roots)
      ws.head.message should include("c20")
      ws.head.message should not include "c21,"
      ws.head.message should include("…")
    }

    "not warn for a disabled step" in {
      val roots = Map("L" -> Vector(f("a")))
      warnings(Vector(node("s", None, 0, "select", """{"fields":["nope"]}""", enabled = false)), roots) shouldBe empty
    }

    "not warn for a step that carries a validationError" in {
      val roots = Map("L" -> Vector(f("a")))
      val steps = Vector(node("s", None, 0, "aggregate",
        """{"groupBy":[],"aggregations":[{"alias":"t","fn":"bogus","field":"nope"}]}"""))
      PipelineAnalyzeService.analyzeNodes(steps, roots)("s").validationError should not be empty
      warnings(steps, roots) shouldBe empty
    }

    "not double-report an op whose analyze path already errors on an unknown field" in {
      val roots = Map("L" -> Vector(f("a", "string-body")))
      val splitText = node("s", None, 0, "splittext", """{"field":"nope"}""")
      val pivot = node("p", None, 1, "pivot", """{"index":["nope"],"column":"a","values":"a","agg":"sum"}""")
      val projections = PipelineAnalyzeService.analyzeNodes(Vector(splitText, pivot), roots)
      projections("s").validationError.exists(_.contains("Unknown field")) shouldBe true
      projections("p").validationError.exists(_.contains("Unknown field")) shouldBe true
      warnings(Vector(splitText, pivot), roots) shouldBe empty
    }

    "not warn when the input schema is empty" in {
      warnings(Vector(node("s", None, 0, "select", """{"fields":["nope"]}""")), Map("L" -> Vector.empty)) shouldBe empty
    }

    // D3a completeness negatives (a)-(g)

    "(a) not warn for a secondary-only column after a union with an UNRESOLVED source-kind secondary" in {
      val roots = Map("L" -> Vector(f("a")))
      val steps = Vector(
        node("u", None, 0, "union", """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":"ds"}}"""),
        node("s", Some("u"), 1, "select", """{"fields":["only_in_secondary"]}""")
      )
      warnings(steps, roots) shouldBe empty
    }

    // HEL-1520. Red on base and under EITHER mutation: M-proj (remove `union` from sourceDependencyOf --
    // the projection then lacks `only_in_secondary`, so the first assertion warns) or M-ids (remove it
    // from secondarySourceIdOf -- the source is then not name-complete, so the second assertion no
    // longer warns). Both were run; each reddens this test.
    "a union with a RESOLVED source-kind secondary is name-complete: warns on a column in neither input, not on a source-only one" in {
      val roots = Map("L" -> Vector(f("a")))
      val sec   = Map("ds" -> Vector(f("only_in_secondary")))
      val u     = node("u", None, 0, "union", """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":"ds"}}""")
      warnings(Vector(u, node("s", Some("u"), 1, "select", """{"fields":["only_in_secondary"]}""")), roots, sec) shouldBe empty
      codes(warnings(Vector(u, node("s", Some("u"), 1, "select", """{"fields":["in_neither"]}""")), roots, sec)) shouldBe
        Vector("s" -> Missing)
    }

    "(b) not warn for a right-side column after a join with an unresolvable source secondary" in {
      val roots = Map("L" -> Vector(f("id")))
      val steps = Vector(
        node("j", None, 0, "join", """{"joinKey":"id","joinType":"inner","secondaryInput":{"kind":"source","dataSourceId":"ds"}}"""),
        node("s", Some("j"), 1, "select", """{"fields":["right_only"]}""")
      )
      warnings(steps, roots) shouldBe empty
    }

    "(c) not warn for a source column after an empty root feeds a column-adding step" in {
      val steps = Vector(
        node("st", None, 0, "stringops", """{"operation":"upper","field":"x","outputColumn":"o"}"""),
        node("s", Some("st"), 1, "select", """{"fields":["source_col"]}""")
      )
      warnings(steps, Map("L" -> Vector.empty)) shouldBe empty
    }

    "(d) not warn for a descendant of a step with a validationError" in {
      val roots = Map("L" -> Vector(f("a")))
      val steps = Vector(
        node("bad", None, 0, "aggregate", """{"groupBy":[],"aggregations":[{"alias":"t","fn":"bogus","field":"a"}]}"""),
        node("s", Some("bad"), 1, "select", """{"fields":["nope"]}""")
      )
      warnings(steps, roots) shouldBe empty
    }

    "(e) an aggregate under an incomplete input resets name-completeness (its child DOES warn)" in {
      val steps = Vector(
        node("agg", None, 0, "aggregate", """{"groupBy":[],"aggregations":[{"alias":"total","fn":"count","field":""}]}"""),
        node("ok", Some("agg"), 1, "select", """{"fields":["total"]}"""),
        node("s", Some("agg"), 2, "select", """{"fields":["missing_alias"]}""")
      )
      val ws = warnings(steps, Map("L" -> Vector.empty))
      codes(ws) shouldBe Vector("s" -> Missing)
    }

    "(g) not warn for a data-derived column after a pivot" in {
      val roots = Map("L" -> Vector(f("region"), f("year"), f("sales", "float")))
      val steps = Vector(
        node("p", None, 0, "pivot", """{"index":["region"],"column":"year","values":"sales","agg":"sum"}"""),
        node("s", Some("p"), 1, "select", """{"fields":["sales_2024"]}""")
      )
      PipelineAnalyzeService.analyzeNodes(steps, roots)("p").validationError shouldBe None
      warnings(steps, roots) shouldBe empty
    }
  }
}
