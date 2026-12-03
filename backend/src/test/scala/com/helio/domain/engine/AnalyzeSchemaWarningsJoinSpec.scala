package com.helio.domain.engine

import com.helio.domain.engine.AnalyzeSchemaWarningsTestSupport.{Missing, Renamed, TypeMismatch, codes, f, laneJoin, node, warnings}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Join key type mismatch and join column rename warnings (split out of AnalyzeSchemaWarningsSpec). */
class AnalyzeSchemaWarningsJoinSpec extends AnyWordSpec with Matchers {

  // ---------------------------------------------------------------- join key type mismatch

  "join key type mismatch" should {

    "warn for a string key (CSV) joined to an integer key" in {
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("id", "integer")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("join" -> TypeMismatch)
      ws.head.message should include("'id'")
      ws.head.message should include("string")
      ws.head.message should include("integer")
    }

    "warn when the secondary is a resolved source-kind schema" in {
      val steps = Vector(node("join", None, 0, "join",
        """{"joinKey":"id","joinType":"inner","secondaryInput":{"kind":"source","dataSourceId":"ds"}}"""))
      val ws = warnings(steps, Map("L" -> Vector(f("id", "string"))), Map("ds" -> Vector(f("id", "integer"))))
      codes(ws) shouldBe Vector("join" -> TypeMismatch)
    }

    "not warn when key types match" in {
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("id", "string")))
      warnings(steps, roots) shouldBe empty
    }

    "not warn between integer and float keys (they match at run time)" in {
      val (steps, roots) = laneJoin(Vector(f("id", "integer")), Vector(f("id", "float")))
      warnings(steps, roots) shouldBe empty
    }

    "not warn for a timestamp key (its run-time class is not pinned)" in {
      val (steps, roots) = laneJoin(Vector(f("id", "timestamp")), Vector(f("id", "string")))
      warnings(steps, roots) shouldBe empty
    }

    "report a missing left key as field-not-in-input-schema, not a type mismatch" in {
      val (steps, roots) = laneJoin(Vector(f("other", "string")), Vector(f("id", "integer")))
      codes(warnings(steps, roots)) shouldBe Vector("join" -> Missing)
    }

    "report a missing right key against the secondary schema" in {
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("other", "string")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("join" -> Missing)
      ws.head.message should include("secondary")
    }

    "not warn for an unresolved secondary" in {
      val steps = Vector(node("join", None, 0, "join",
        """{"joinKey":"id","joinType":"inner","secondaryInput":{"kind":"source","dataSourceId":"ds"}}"""))
      warnings(steps, Map("L" -> Vector(f("id", "string")))) shouldBe empty
    }

    "(f) be suppressed when a side is type-incomplete (lookup placeholder column as the key)" in {
      val lookup = node("lk", Some("laneL"), 5, "lookup",
        """{"secondaryInput":{"kind":"source","dataSourceId":"ds"},"sourceKey":"k","lookupKey":"k2","columns":["id"]}""")
      val (steps, roots) = laneJoin(Vector(f("k", "string")), Vector(f("id", "integer")), leftPrefix = Vector(lookup))
      // lookup appends a placeholder `id: string`; the secondary is unresolved, so it must not be trusted.
      PipelineAnalyzeService.analyzeNodes(steps, roots)("join").inputSchema.map(_.name) should contain("id")
      warnings(steps, roots) shouldBe empty
    }

    "(h) be suppressed after an aggregate whose informational group-by type says integer" in {
      val agg = node("agg", Some("laneL"), 5, "aggregate",
        """{"groupBy":[{"name":"id","type":"integer"}],"aggregations":[{"alias":"n","fn":"count","field":"id"}]}""")
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("id", "string")), leftPrefix = Vector(agg))
      // projected: integer on the left, string on the right -- but the aggregate groups by the raw (string) value.
      PipelineAnalyzeService.analyzeNodes(steps, roots)("join").inputSchema.find(_.name == "id").map(_.`type`) shouldBe Some("integer")
      warnings(steps, roots) shouldBe empty
    }

    "be suppressed after a compute (its projected type is not proven to equal the run-time class)" in {
      // `$a * 1` projects `float`; against a string right key a trusted compute WOULD warn.
      val compute = node("c", Some("laneL"), 5, "compute", """{"column":"id","expression":"$a * 1","type":"float"}""")
      val (steps, roots) = laneJoin(Vector(f("a", "float")), Vector(f("id", "string")), leftPrefix = Vector(compute))
      PipelineAnalyzeService.analyzeNodes(steps, roots)("join").inputSchema.find(_.name == "id").map(_.`type`) shouldBe Some("float")
      warnings(steps, roots) shouldBe empty
    }

    "be suppressed after a fillnull (constant fill writes the raw string regardless of the column type)" in {
      val fill = node("fl", Some("laneL"), 5, "fillnull", """{"columns":["id"],"strategy":"constant","value":"x"}""")
      val (steps, roots) = laneJoin(Vector(f("id", "integer")), Vector(f("id", "string")), leftPrefix = Vector(fill))
      warnings(steps, roots) shouldBe empty
    }

    "trust a cast to integer (CastStep emits Int) and warn against a string key" in {
      val cast = node("cs", Some("laneL"), 5, "cast", """{"casts":{"id":"integer"}}""")
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("id", "string")), leftPrefix = Vector(cast))
      codes(warnings(steps, roots)) shouldBe Vector("join" -> TypeMismatch)
    }

    // HEL-1436 D6: flipped on purpose. CastStep now produces a Double for float, so the projected
    // `float` is the run-time class and the cast is trusted: a float key against a string key warns.
    "RED (HEL-1436): trust a cast to float (CastStep emits Double) and warn against a string key" in {
      val cast = node("cs", Some("laneL"), 5, "cast", """{"casts":{"id":"float"}}""")
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("id", "string")), leftPrefix = Vector(cast))
      codes(warnings(steps, roots)) shouldBe Vector("join" -> TypeMismatch)
    }

    "stay quiet when the left side is name-incomplete" in {
      val (steps, roots) = laneJoin(Vector.empty, Vector(f("id", "integer")))
      warnings(steps, roots) shouldBe empty
    }
  }

  // ---------------------------------------------------------------- join column rename

  "join column rename" should {

    "warn when both lanes carry the same non-key column and leave the projection untouched" in {
      val (steps, roots) = laneJoin(Vector(f("id"), f("total", "float")), Vector(f("id"), f("total", "float")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("join" -> Renamed)
      ws.head.message should include("'total'")
      ws.head.message should include("right_total")
      PipelineAnalyzeService.analyzeNodes(steps, roots)("join").outputSchema.map(_.name) shouldBe Vector("id", "total", "right_total")
    }

    "not warn for the join key itself or for non-colliding columns" in {
      val (steps, roots) = laneJoin(Vector(f("id"), f("a")), Vector(f("id"), f("b")))
      warnings(steps, roots) shouldBe empty
    }

    "warn for a lookup column that collides with an input column" in {
      val lookup = node("lk", None, 2, "lookup",
        """{"secondaryInput":{"kind":"lane","stepId":"laneR"},"sourceKey":"id","lookupKey":"id","columns":["total","extra"]}""")
      val laneR = node("laneR", None, 1, "rename", """{"renames":{}}""", root = Some("R"))
      val laneL = node("laneL", None, 0, "rename", """{"renames":{}}""", root = Some("L"))
      val lk = lookup.copy(parentStepId = Some("laneL"))
      val roots = Map("L" -> Vector(f("id"), f("total")), "R" -> Vector(f("id"), f("total"), f("extra")))
      val ws = warnings(Vector(laneL, laneR, lk), roots)
      codes(ws) shouldBe Vector("lk" -> Renamed)
      ws.head.message should include("right_total")
    }

    "not warn when the secondary is unresolved" in {
      val steps = Vector(node("join", None, 0, "join",
        """{"joinKey":"id","joinType":"inner","secondaryInput":{"kind":"source","dataSourceId":"ds"}}"""))
      warnings(steps, Map("L" -> Vector(f("id"), f("total")))) shouldBe empty
    }

    "not warn when the left input is name-incomplete" in {
      val (steps, roots) = laneJoin(Vector.empty, Vector(f("id"), f("total")))
      warnings(steps, roots) shouldBe empty
    }
  }
}
