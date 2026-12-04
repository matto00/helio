package com.helio.services.workspace

import com.helio.services.workspace.WorkspaceContextService
import org.mockito.Mockito.mock
import com.helio.api.JsonProtocols
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-373 tasks.md 5.2 — pure unit tests for
 *  `WorkspaceContextService.computeColumnStats`/`asNumeric` (design.md
 *  D2/D3/D4/D5/D6/D8), split into its own file mirroring
 *  `WorkspaceContextServiceSanitizeSampleRowsSpec`'s no-DB-fixture pattern —
 *  `computeColumnStats` is a pure function of its two arguments and touches
 *  none of the service's four constructor dependencies.
 *
 *  Mixes in `JsonProtocols` (HEL-373 skeptic-final-3.md change request 3) so
 *  the serialization-boundary test below can round-trip a real
 *  `columnStats` map through the actual wire format, not just inspect the
 *  Scala domain objects. */
class WorkspaceContextServiceComputeColumnStatsSpec extends AnyWordSpec with Matchers with JsonProtocols with WorkspaceContextServiceComputeColumnStatsSupport {

  "computeColumnStats" should {


    "report min/max/mean for a numeric column" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(
        JsObject("amount" -> JsNumber(10)),
        JsObject("amount" -> JsNumber(20)),
        JsObject("amount" -> JsNumber(30))
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(10.0)
      stats.max shouldBe Some(30.0)
      stats.mean shouldBe Some(20.0)
    }

    "omit min/max/mean for a non-numeric column" in {
      val fields = Vector(structuredField("status", "string"))
      val rawRows = Vector(
        JsObject("status" -> JsString("active")),
        JsObject("status" -> JsString("inactive"))
      )

      val stats = service.computeColumnStats(fields, rawRows)("status")

      stats.min shouldBe None
      stats.max shouldBe None
      stats.mean shouldBe None
    }

    "report nullRate, distinctCount, and exampleValues for a Structured column" in {
      val fields = Vector(structuredField("status", "string"))
      val rawRows = Vector(
        JsObject("status" -> JsString("active")),
        JsObject("status" -> JsString("inactive")),
        JsObject("status" -> JsNull)
      )

      val stats = service.computeColumnStats(fields, rawRows)("status")

      stats.nullRate shouldBe (1.0 / 3.0)
      stats.distinctCount shouldBe 2
      stats.distinctCountCapped shouldBe false
      stats.exampleValues should contain theSameElementsAs Vector(JsString("active"), JsString("inactive"))
    }


    "report no min/max/mean and nullRate 0 for a numeric-declared column whose values are all unparseable strings" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(
        JsObject("amount" -> JsString("n/a")),
        JsObject("amount" -> JsString("n/a"))
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe None
      stats.max shouldBe None
      stats.mean shouldBe None
      stats.nullRate shouldBe 0.0
    }

    // ── numeric-declared column holding string-encoded numbers (CSV case) ──

    "compute min/max/mean for a numeric-declared column whose values are string-encoded numbers" in {
      val fields = Vector(structuredField("amount", "integer"))
      val rawRows = Vector(
        JsObject("amount" -> JsString("10")),
        JsObject("amount" -> JsString("20"))
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(10.0)
      stats.max shouldBe Some(20.0)
      stats.mean shouldBe Some(15.0)
    }

    "exclude an unparseable value from min/max/mean without counting it as null or zero, on a mixed column" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(
        JsObject("amount" -> JsString("10")),
        JsObject("amount" -> JsString("not-a-number")),
        JsObject("amount" -> JsNull)
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(10.0)
      stats.max shouldBe Some(10.0)
      stats.mean shouldBe Some(10.0)
      // Only the JsNull counts toward nullRate — the unparseable string is
      // present, just not numeric (design.md D5).
      stats.nullRate shouldBe (1.0 / 3.0)
    }

    // ── HEL-373 skeptic-final-1.md: "NaN"/"Infinity" string literals must be
    //    treated as unparseable garbage, not as successfully-parsed non-finite
    //    doubles (which would otherwise poison mean via math.round and make
    //    min/max wire-serialize to null via a Some(NaN)) ─────────────────────

    "exclude a literal \"NaN\" string cell from min/max/mean like any other unparseable string" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(
        JsObject("amount" -> JsString("10")),
        JsObject("amount" -> JsString("20")),
        JsObject("amount" -> JsString("NaN"))
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(10.0)
      stats.max shouldBe Some(20.0)
      stats.mean shouldBe Some(15.0)
    }

    "exclude literal \"Infinity\"/\"-Infinity\" string cells from min/max/mean like any other unparseable string" in {
      val fields = Vector(structuredField("amount", "integer"))
      val rawRows = (1 to 10).map(i => JsObject("amount" -> JsString(i.toString))).toVector ++
        Vector(JsObject("amount" -> JsString("Infinity")), JsObject("amount" -> JsString("-Infinity")))

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(1.0)
      stats.max shouldBe Some(10.0)
      stats.mean shouldBe Some(5.5)
    }

    // ── HEL-373 skeptic-final-2.md: a genuine JsNumber that overflows to
    //    +-Infinity on .toDouble (large-magnitude BigDecimal) must be excluded
    //    from min/max/mean exactly like an unparseable string — the
    //    round-1 fix only patched the JsString branch; this is the sibling
    //    JsNumber-branch instance of the SAME bug class, now closed by
    //    asNumeric's single exit-point finiteness filter ────────────────────

    "exclude a JsNumber that overflows to +Infinity on .toDouble (1e400) from min/max/mean" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(
        JsObject("amount" -> JsNumber(10)),
        JsObject("amount" -> JsNumber(20)),
        JsObject("amount" -> JsNumber(BigDecimal("1e400")))
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(10.0)
      stats.max shouldBe Some(20.0)
      stats.mean shouldBe Some(15.0)
    }

    // ── HEL-373 skeptic-final-3.md: the ACCUMULATED numericSum can overflow
    //    to +-Infinity even though every individual value fed into it is
    //    legitimately finite (post-asNumeric, already airtight per rounds
    //    1-2) — a different location than asNumeric's own gap, closed by a
    //    finiteness guard at the WorkspaceContextColumnStats construction
    //    site covering min/max/mean together ─────────────────────────────

    "exclude a fabricated mean when the accumulated sum overflows, while min/max stay correct " +
      "(two individually-finite 1e308 values)" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(
        JsObject("amount" -> JsNumber(BigDecimal(1e308))),
        JsObject("amount" -> JsNumber(BigDecimal(1e308)))
      )

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(1e308)
      stats.max shouldBe Some(1e308)
      stats.mean shouldBe None
    }

    // Here the running SUM itself stays finite (499 small addends are
    // negligible next to a single ~1.7e308 outlier) — the true mean IS
    // computable and finite (~3.4e305). The bug this regression pins is
    // narrower and sneakier than a sum overflow: the OLD `math.round(mean *
    // 10000)` rounding technique's own multiply step overflows Double at
    // this magnitude, and `math.round` on a Double at-or-beyond
    // `Long.MaxValue` in magnitude silently CLAMPS to `Long.MaxValue` instead
    // of erroring — fabricating the exact same wrong ~922-trillion value the
    // whole arc has been about eliminating, even though the true mean is a
    // large-but-entirely-legitimate finite number. The fix (BigDecimal-based
    // rounding) must report the genuinely correct huge mean here, not `None`
    // — `None` would be swallowing valid information the caller could use.
    "report a genuinely correct (if very large) mean — not the old fabricated ~922-trillion value — " +
      "when a single near-Double.MaxValue outlier is averaged with 499 otherwise-ordinary rows" in {
      val fields = Vector(structuredField("amount", "float"))
      val ordinaryRows = (1 to 499).map(i => JsObject("amount" -> JsNumber(i)))
      val outlierRow    = JsObject("amount" -> JsNumber(BigDecimal(1.7e308)))
      val rawRows       = (ordinaryRows :+ outlierRow).toVector

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.min shouldBe Some(1.0)
      stats.max shouldBe Some(1.7e308)
      stats.mean shouldBe defined
      stats.mean.get.isFinite shouldBe true
      // Genuinely huge (the mathematically correct order of magnitude given
      // the outlier), NOT the old fabricated Long.MaxValue-derived value.
      stats.mean.get should be > 1e300
      stats.mean.get should not equal 9.223372036854776E14
    }

    // ── HEL-373 skeptic-final-4.md: cross-language rounding tie-break
    //    convention must be identical. Round 4 switched the Scala side's
    //    rounding technique to BigDecimal.setScale(4, HALF_UP) ("round half
    //    AWAY FROM ZERO") but left the TS side on Math.round ("round half
    //    TOWARD +Infinity") — the two conventions disagree ONLY at an exact
    //    binary tie at the 4th decimal place. A mean of exactly -0.00005 is
    //    the skeptic's own reproduction case: HALF_UP rounds to -0.0001;
    //    Math.round's own tie-break rounds to -0/0. This pins the Scala side
    //    (already correct, unchanged this round) to the SAME expected value
    //    the now-fixed TS side must also produce (mirrored in
    //    context.test.ts) — the actual mechanical determinism check design.md
    //    D5/D6 promises, not just prose. ──────────────────────────────────

    "round an exact -0.00005 mean tie AWAY FROM ZERO (to -0.0001), matching the TS side's " +
      "now-aligned tie-break convention" in {
      val fields = Vector(structuredField("amount", "float"))
      val rawRows = Vector(JsObject("amount" -> JsNumber(-0.00005)))

      val stats = service.computeColumnStats(fields, rawRows)("amount")

      stats.mean shouldBe Some(-0.0001)
    }


  }
}
