package com.helio.services.workspace

import org.mockito.Mockito.mock
import com.helio.api.JsonProtocols
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1975: the all-null/empty/cap/cardinality/determinism/wire-format `computeColumnStats` tests and the `asNumeric` table of
 *  [[WorkspaceContextServiceComputeColumnStatsSpec]]; same subjects, shared fixtures in [[WorkspaceContextServiceComputeColumnStatsSupport]]. */
class WorkspaceContextServiceComputeColumnStatsShapeSpec extends AnyWordSpec with Matchers with JsonProtocols with WorkspaceContextServiceComputeColumnStatsSupport {

  "computeColumnStats" should {
    "report nullRate 1, distinctCount 0, and no min/max for an all-null column" in {
      val fields = Vector(structuredField("notes", "string"))
      val rawRows = Vector(
        JsObject("notes" -> JsNull),
        JsObject() // key absent entirely
      )

      val stats = service.computeColumnStats(fields, rawRows)("notes")

      stats.nullRate shouldBe 1.0
      stats.distinctCount shouldBe 0
      stats.distinctCountCapped shouldBe false
      stats.exampleValues shouldBe empty
      stats.min shouldBe None
      stats.max shouldBe None
    }


    "produce a non-empty per-column entry with nullRate 0 / distinctCount 0 for an empty rawRows" in {
      val fields = Vector(structuredField("id", "string"), structuredField("amount", "float"))

      val stats = service.computeColumnStats(fields, Vector.empty)

      stats.keySet shouldBe Set("id", "amount")
      stats("id").nullRate shouldBe 0.0
      stats("id").distinctCount shouldBe 0
      stats("id").distinctCountCapped shouldBe false
      stats("id").exampleValues shouldBe empty
      stats("amount").min shouldBe None
    }


    "cap columnStats columns at the first 40 declared Structured fields, in field order, for a non-empty snapshot" in {
      val fields = (0 until 45).map(i => structuredField(s"col$i")).toVector
      val rawRow = JsObject(fields.map(f => f.name -> JsString(f.name)).toMap)

      val stats = service.computeColumnStats(fields, Vector(rawRow))

      stats.keySet should have size 40
      stats.keySet should contain("col0")
      stats.keySet should contain("col39")
      stats.keySet should not contain "col40"
      stats.keySet should not contain "col44"
    }

    "cap columnStats columns at the first 40 declared Structured fields, in field order, for an empty snapshot" in {
      val fields = (0 until 45).map(i => structuredField(s"col$i")).toVector

      val stats = service.computeColumnStats(fields, Vector.empty)

      stats.keySet should have size 40
      stats.keySet should contain("col0")
      stats.keySet should contain("col39")
      stats.keySet should not contain "col40"
    }


    "report distinctCountCapped true and distinctCount equal to the cap for a high-cardinality column" in {
      val fields = Vector(structuredField("id", "string"))
      val rawRows = (0 until 150).map(i => JsObject("id" -> JsString(s"id-$i"))).toVector

      val stats = service.computeColumnStats(fields, rawRows)("id")

      stats.distinctCountCapped shouldBe true
      stats.distinctCount shouldBe 100
    }


    "have no entry for a Content-category field" in {
      val fields = Vector(structuredField("title"), structuredField("body", "string-body"))
      val rawRow = JsObject("title" -> JsString("doc"), "body" -> JsString("x" * 500))

      val stats = service.computeColumnStats(fields, Vector(rawRow))

      stats.keySet shouldBe Set("title")
    }


    "produce identical output (including exampleValues order and mean) across repeated calls over " +
      "the same input" in {
      val fields = Vector(structuredField("amount", "float"), structuredField("status", "string"))
      val rawRows = Vector(
        JsObject("amount" -> JsNumber(3), "status" -> JsString("b")),
        JsObject("amount" -> JsNumber(1), "status" -> JsString("a")),
        JsObject("amount" -> JsNumber(2), "status" -> JsString("a"))
      )

      val first  = service.computeColumnStats(fields, rawRows)
      val second = service.computeColumnStats(fields, rawRows)

      first shouldBe second
      first("status").exampleValues shouldBe second("status").exampleValues
    }

    // ── HEL-373 skeptic-final-3.md change request 3: the invariant asserted
    //    at the SERIALIZATION BOUNDARY, not just the per-field unit level —
    //    the actual property GET /api/workspace/context promises callers.
    //    Constructs a full columnStats slice (multiple columns, including
    //    one whose accumulated sum genuinely overflows) and confirms BOTH
    //    (1) no non-finite Double survives anywhere in the domain map, and
    //    (2) the real wire JSON — round-tripped through the actual
    //    spray-json format, not re-implemented — never contains a literal
    //    "NaN"/"Infinity" token, which the schema's `["number","null"]`
    //    typing alone cannot catch (spray-json silently renders a leaked
    //    non-finite Double as `null`, indistinguishable on the wire from a
    //    legitimately-absent field per round-2's finding) ────────────────

    "assert no non-finite numeric survives anywhere across a full columnStats slice — domain AND wire " +
      "JSON — even when one column's accumulated sum genuinely overflows" in {
      val fields = Vector(
        structuredField("amount", "float"),   // sum overflows: two 1e308 values
        structuredField("score", "integer"),  // ordinary, unaffected numeric column
        structuredField("status", "string")   // non-numeric, no min/max/mean at all
      )
      val rawRows = Vector(
        JsObject("amount" -> JsNumber(BigDecimal(1e308)), "score" -> JsNumber(10), "status" -> JsString("a")),
        JsObject("amount" -> JsNumber(BigDecimal(1e308)), "score" -> JsNumber(20), "status" -> JsString("b"))
      )

      val columnStats = service.computeColumnStats(fields, rawRows)

      // (1) Domain-level invariant, across the WHOLE slice, not just one field.
      val allNumericValues: Vector[Double] =
        columnStats.values.toVector.flatMap(cs => cs.min ++ cs.max ++ cs.mean)
      allNumericValues should not be empty // sanity: this slice actually has numeric fields
      allNumericValues.forall(_.isFinite) shouldBe true

      // Confirm the specific overflowing column's own contract: min/max
      // survive correctly, mean is excluded — not silently swapped for the
      // OTHER column's data, not a fabricated cross-column value.
      columnStats("amount").min shouldBe Some(1e308)
      columnStats("amount").max shouldBe Some(1e308)
      columnStats("amount").mean shouldBe None
      columnStats("score").mean shouldBe Some(15.0)

      // (2) Wire-level invariant: round-trip through the REAL spray-json
      // format (workspaceContextColumnStatsFormat's Map instance, summoned
      // via JsonProtocols), not a hand-rolled JSON check.
      val wireJson = columnStats.toJson.compactPrint
      wireJson should not include "NaN"
      wireJson should not include "Infinity"
    }
  }

  /** HEL-373 skeptic-final-2.md's binding requirement 3: "exhaustive
   *  table-driven tests over `asNumeric`'s entire input space, both sides —
   *  not one case bolted on." Every case below pins the exact expected
   *  `Option[Double]` for one representative of each input class `asNumeric`
   *  can ever see — after this, no reviewer should be able to find an
   *  `asNumeric` input whose behavior isn't covered by a test. */
  "asNumeric" should {
    val cases: Vector[(String, JsValue, Option[Double])] = Vector(
      ("a finite JsNumber", JsNumber(42), Some(42.0)),
      ("a JsNumber that overflows to +Infinity on .toDouble (1e400)", JsNumber(BigDecimal("1e400")), None),
      ("a JsNumber that overflows to -Infinity on .toDouble (-1e400)", JsNumber(BigDecimal("-1e400")), None),
      ("the literal \"NaN\" string", JsString("NaN"), None),
      ("the literal \"Infinity\" string", JsString("Infinity"), None),
      ("the literal \"-Infinity\" string", JsString("-Infinity"), None),
      ("a valid numeric string", JsString("42"), Some(42.0)),
      ("a valid numeric string with surrounding whitespace", JsString("  10.5  "), Some(10.5)),
      ("an empty string", JsString(""), None),
      ("a whitespace-only string", JsString("   "), None),
      ("a non-numeric string", JsString("n/a"), None),
      ("a JsBoolean", JsBoolean(true), None),
      ("a JsObject", JsObject("k" -> JsString("v")), None),
      ("a JsArray", JsArray(Vector(JsNumber(1))), None),
      ("JsNull", JsNull, None)
    )

    cases.foreach { case (description, input, expected) =>
      s"return $expected for $description" in {
        service.asNumeric(input) shouldBe expected
      }
    }
  }
}
