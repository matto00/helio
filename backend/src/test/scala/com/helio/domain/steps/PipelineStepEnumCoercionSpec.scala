package com.helio.domain.steps

import com.helio.domain.steps.PipelineStepRequiredConfigSupport.{analyzeError, now, rows, runFailure, runRows}
import com.helio.domain.model.{PipelineId, PipelineStepId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-814 section 7.4 — enum and numeric coercion, on both surfaces (split out of PipelineStepRequiredConfigSpec). */
class PipelineStepEnumCoercionSpec extends AnyWordSpec with Matchers {

  // ══ 7.4 — enum and numeric coercion, on BOTH surfaces explicitly ═════════

  "filter.combinator" should {

    // PROOF (7.4), ANALYZE surface. The highest-severity finding in the
    // enumeration: an unrecognised combinator silently yielded AND, so an OR
    // filter became an AND filter — changing WHICH ROWS SURVIVE.
    "be reported by ANALYZE when it is XOR, naming the value and the supported set" in {
      val msg = analyzeError("filter", """{"combinator":"XOR","conditions":[{"field":"amount","operator":">","value":"15"}]}""").get
      msg should include("XOR")
      msg should include("AND")
      msg should include("OR")
    }

    // PROOF (7.4), RUN surface — named separately and deliberately, because
    // PipelineRunService does not gate on analyze. An analyze-only fix would
    // leave every scheduled run silently ANDing.
    "fail the RUN when it is XOR, rather than silently applying AND" in {
      val step = FilterStep(
        PipelineStepId("filter-1"), PipelineId("p"), 0,
        FilterConfig("XOR", Vector(FilterCondition("amount", ">", Some("15")))), now, now
      )
      val thrown = runFailure(step)
      thrown.stepKind shouldBe "filter"
      thrown.reason should include("XOR")
      thrown.reason should include("AND, OR")
    }

    // GUARD: a case-variant is honoured rather than rejected — "or" is
    // unambiguous intent on an agent-authored surface. Asserts the row set,
    // so it distinguishes OR from AND behaviourally.
    "GUARD: a lowercase 'or' is honoured as OR on the RUN surface" in {
      val step = FilterStep(
        PipelineStepId("filter-2"), PipelineId("p"), 0,
        FilterConfig("or", Vector(
          FilterCondition("region", "=", Some("east")),
          FilterCondition("amount", "=", Some("10"))
        )), now, now
      )
      // OR keeps the east row AND the amount-10 row; AND would keep neither.
      runRows(step) should have size 2
      analyzeError("filter", """{"combinator":"or","conditions":[]}""") shouldBe None
    }
  }

  "dedupe.keep" should {

    // PROOF (7.4): "LAST" is ACCEPTED, and — the load-bearing half — it
    // actually keeps the LAST row. Asserting only that analyze reports no
    // error would pass even if decode had coerced it to "first".
    "accept LAST on ANALYZE and actually keep the last matching row on RUN" in {
      analyzeError("dedupe", """{"keys":["id"],"keep":"LAST"}""") shouldBe None

      val step = DedupeStep(
        PipelineStepId("dedupe-1"), PipelineId("p"), 0,
        DedupeConfig.decode("""{"keys":["id"],"keep":"LAST"}"""), now, now
      )
      val out = runRows(step)
      out should have size 2
      out.head("amount") shouldBe 20   // the LAST of the two id=1 rows, not the first
    }

    // PROOF (7.4): an unknown value is rejected on both surfaces rather than
    // inverting which row wins.
    "be reported by ANALYZE when it is bogus, naming the value and the supported set" in {
      val msg = analyzeError("dedupe", """{"keys":["id"],"keep":"bogus"}""").get
      msg should include("bogus")
      msg should include("first, last")
    }

    "fail the RUN when it is bogus, rather than silently keeping the first row" in {
      val step = DedupeStep(
        PipelineStepId("dedupe-2"), PipelineId("p"), 0,
        DedupeConfig(Vector("id"), "bogus"), now, now
      )
      runFailure(step).reason should include("bogus")
    }
  }

  "limit.count" should {

    // PROOF (7.4). A count that cannot be represented as the field's numeric
    // type used to narrow to 0, and 0 MEANS UNLIMITED — so the narrowing
    // silently WIDENED the result set to everything.
    val nonRepresentable = """{"count":99999999999999999999}"""

    "be reported by ANALYZE when it is not representable, naming count" in {
      analyzeError("limit", nonRepresentable).get should include("count")
    }

    // The RUN surface is NOT asserted for this one value, and the reason is
    // recorded rather than left as a silent omission. This test pins the
    // boundary so it cannot be mistaken for coverage.
    //
    // `LimitConfig.count` is an `Int`, so `decode` must narrow the supplied
    // number to build the typed config. The run path evaluates the same
    // declaration against `encodeConfig(step.configValue)` — a re-encode of
    // that already-narrowed config — so by then the original number is gone
    // and the predicate sees `{"count":0}`, a shape `pipeline-limit-op:9`
    // explicitly blesses. Every OTHER value in the declaration survives the
    // round trip, which is why D4/5.1b stopped decode from coercing enums;
    // `count` cannot, because its declared type is what loses the value.
    //
    // Closing it would need decode to raise (a stored row would then 500 on
    // listing, over a population the measurement never covered — the exact
    // risk D4 refused to take for enums), a wire-shape change, or threading
    // the stored raw config through the engine. The shipped requirement asks
    // for analyze and only analyze here, so analyze is what is enforced.
    "the RUN surface is knowingly NOT covered for this one value — decode narrows it before the run path can see it" in {
      // Bound to the mechanism, so this documents a measured boundary rather
      // than an assumption: decode really does narrow it to 0, and 0 is a
      // spec-blessed no-op meaning unlimited.
      LimitConfig.decode(nonRepresentable).count shouldBe 0
      LimitStep.companion.requiredConfigProblems(nonRepresentable) should not be empty
      LimitStep.companion.requiredConfigProblems(
        LimitStep.companion.encodeConfig(LimitConfig.decode(nonRepresentable))
      ) shouldBe empty
    }

    // GUARD (D8): a missing, zero or negative count is explicitly blessed by
    // `pipeline-limit-op:9` and its named scenario as a safe no-op returning
    // all rows. Failable by mutation: mark `count` required and this goes red
    // while the non-representable proofs above stay green.
    "GUARD: a zero, negative, or absent count stays a blessed no-op on both surfaces" in {
      analyzeError("limit", """{"count":0}""") shouldBe None
      analyzeError("limit", """{"count":-1}""") shouldBe None
      analyzeError("limit", "{}") shouldBe None

      val step = LimitStep(PipelineStepId("limit-2"), PipelineId("p"), 0, LimitConfig(0), now, now)
      runRows(step) should have size 3
    }
  }

  "chunkbytokencount.encoding and splittext.mode" should {

    "be reported by ANALYZE and fail the RUN when unknown (5.3 sweep)" in {
      val chunkMsg = analyzeError("chunkbytokencount", """{"field":"region","encoding":"not-a-real-encoding"}""").get
      chunkMsg should include("not-a-real-encoding")
      chunkMsg should include("o200k_base, cl100k_base")

      val chunkStep = ChunkByTokenCountStep(
        PipelineStepId("chunk-1"), PipelineId("p"), 0,
        ChunkByTokenCountConfig.decode("""{"field":"region","encoding":"not-a-real-encoding"}"""), now, now
      )
      runFailure(chunkStep).reason should include("not-a-real-encoding")

      val splitMsg = analyzeError("splittext", """{"field":"region","mode":"sentence"}""").get
      splitMsg should include("sentence")
      splitMsg should include("paragraph, heading")

      val splitStep = SplitTextStep(
        PipelineStepId("split-1"), PipelineId("p"), 0,
        SplitTextConfig.decode("""{"field":"region","mode":"sentence"}"""), now, now
      )
      runFailure(splitStep).reason should include("sentence")
    }

    // GUARD: a case-variant is normalized to its canonical member and is not
    // reported by either surface. `splittext` is asserted through analyze;
    // `chunkbytokencount` is asserted through decode + this declaration
    // directly, because its analyze path additionally requires a string-BODY
    // input field (a pre-existing, unrelated check) that this spec's fixture
    // schema deliberately does not provide.
    "GUARD: a case-variant encoding and mode are honoured, not reported as unsupported" in {
      ChunkByTokenCountConfig.decode("""{"field":"content","encoding":"CL100K_BASE"}""").encoding shouldBe "cl100k_base"
      ChunkByTokenCountStep.companion.requiredConfigProblems(
        """{"field":"content","encoding":"CL100K_BASE"}"""
      ) shouldBe empty

      SplitTextConfig.decode("""{"field":"region","mode":"HEADING"}""").mode shouldBe "heading"
      SplitTextStep.companion.requiredConfigProblems("""{"field":"region","mode":"HEADING"}""") shouldBe empty
      // And through the analyze surface: whatever else that surface says
      // about this step (it separately requires a string-BODY input field,
      // which this fixture schema does not provide), it does NOT report the
      // case-variant mode as unsupported.
      analyzeError("splittext", """{"field":"region","mode":"HEADING"}""").getOrElse("") should not include "HEADING"
    }
  }

  // ══ 7.4b — confirm, rather than assume, the swallowing behavior ══════════

  "The analyze surface's wrong-type handling (task 7.4b)" should {

    // The pre-existing `catch { case _: Exception => Vector.empty }` in
    // `validateStepConfig` would swallow the D1 decode raise. This confirms
    // the wrong-type message is NOT lost to it, because `validateRawConfig`
    // is evaluated OUTSIDE that try and RETURNS the problem rather than
    // throwing — which is what keeps the shipped "the proposal analyze
    // surface reports a key the typed decoder would discard" guarantee true.
    "report a wrong-TYPE key rather than swallowing it into an empty problem set" in {
      val msg = analyzeError("pivot", """{"index":"region","column":"quarter","values":"revenue","agg":"sum"}""").get
      msg should include("index")
      msg should include("an array of strings")
    }
  }
}
