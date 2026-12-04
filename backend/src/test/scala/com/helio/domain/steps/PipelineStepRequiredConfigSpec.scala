package com.helio.domain.steps

import com.helio.domain.engine.{PipelineAnalyzeService, SchemaField}
import com.helio.domain.steps.PipelineStepRequiredConfigSupport.{analyzeError, engine, now, rows, runFailure, runRows}
import com.helio.domain.model.{PipelineId, PipelineStepId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

/** HEL-814 sections 4, 5 and 7 — the RUN and ANALYZE surfaces of D3/D4.
 *
 *  Every assertion here targets ONE of the two surfaces explicitly and says
 *  which, because they are independently reachable: `PipelineRunService` does
 *  not gate on analyze, so an analyze-only implementation would leave
 *  `combinator: "XOR"` silently ANDing on every scheduled run — which is the
 *  defect rather than the fix.
 *
 *  Nothing here asserts that something "did not throw". Each proof asserts the
 *  message names the step kind and the offending field; each guard asserts a
 *  concrete decoded value or a produced row set. */
class PipelineStepRequiredConfigSpec extends AnyWordSpec with Matchers {

  private def analyzed(op: String, config: String) =
    PipelineAnalyzeService
      .analyze(
        Vector(PipelineAnalyzeService.PipelineStepInput("step-0", 0, op, config)),
        Vector(SchemaField("id", "string"), SchemaField("amount", "float"), SchemaField("region", "string"))
      )
      .head

  // ══ 7.3 — missing/empty required values, naming step and field ═══════════

  "The RUN surface (InProcessPipelineEngine)" should {

    // PROOF (7.3). Before this change, this step ran green and appended a
    // field literally named "" to every row — into the output DataType and
    // into every downstream panel bound to it. That is HEL-888's open bug and
    // the case the production measurement found.
    "fail a compute step whose column is empty, naming the step and the field, instead of writing a field named \"\"" in {
      val step = ComputeStep(
        PipelineStepId("compute-1"), PipelineId("p"), 0,
        ComputeConfig(column = "", expression = "$amount * 2", `type` = None), now, now
      )
      val thrown = runFailure(step)
      thrown.stepId shouldBe "compute-1"
      thrown.stepKind shouldBe "compute"
      thrown.reason should include("compute")
      thrown.reason should include("column")

      // Bound to the corruption, not just to the message: the old behavior is
      // asserted absent. `ComputeStep.apply` still produces it if called
      // directly, which is what makes this a real guard on the RUN gate
      // rather than a tautology.
      ComputeStep.apply(rows, ComputeConfig("", "$amount * 2", None)).head.keySet should contain("")
    }

    "fail a compute step whose expression is empty, naming the field" in {
      val step = ComputeStep(
        PipelineStepId("compute-2"), PipelineId("p"), 0,
        ComputeConfig(column = "doubled", expression = "", `type` = None), now, now
      )
      runFailure(step).reason should include("expression")
    }

    // ── HEL-888: a stored compute step with a statically unparseable expression ──

    // PROOF (task 3.1, unit-level companion of the full-fixture proof in
    // PipelineRunServicePersistedTruncationSpec). A step shaped exactly like one stored BEFORE
    // write-path validation existed (this spec constructs `ComputeStep`
    // directly, bypassing the new `validateRawConfig` gate). Run on
    // unmodified `main`: succeeds, producing a column of nulls — the
    // production defect.
    "fail a compute step whose expression is unparseable under either grammar, naming the step, kind, and parse error" in {
      val step = ComputeStep(
        PipelineStepId("compute-3"), PipelineId("p"), 0,
        ComputeConfig(column = "value_vs_adp", expression = "stats.adp_ppr - stats.pts_ppr", `type` = None), now, now
      )
      val thrown = runFailure(step)
      thrown.stepId shouldBe "compute-3"
      thrown.stepKind shouldBe "compute"
      thrown.reason should include("Invalid number literal")
    }

    // GUARD (task 3.4). Ordering is load-bearing: an empty expression must
    // report "missing", not a parse error about blank input. Failable by
    // mutation: swap the two branches in `requiredConfigProblems`.
    "GUARD: an empty expression is reported as missing configuration, not a parse error" in {
      // Exact "missing required config value" wording (StepCodecUtil.missingRequired),
      // not a substring check loose enough to also match the parse-error branch's
      // "invalid expression: Expression is empty" wording.
      ComputeStep.companion.requiredConfigProblems("""{"column":"x","expression":""}""") shouldBe
        Vector("compute step is missing required config value 'expression'.")
    }

    // GUARD (task 4.1), ENGINE-LEVEL — a direct `engine.execute` call, i.e. an
    // in-memory function return, NOT materialised rows. evaluation-1.md
    // Change Request 1 caught an earlier version of this comment falsely
    // claiming "on MATERIALISED ROWS, not a function return"; that claim now
    // lives correctly on `PipelineRunServicePersistedTruncationSpec`'s
    // "GUARD: a parseable expression over divide-by-zero and null-operand
    // rows persists null for those rows only" test, which runs through the
    // real `service.submit` -> `dataTypeRowRepo.listRows` and is this test's
    // materialised-rows counterpart. This one stays as a fast, DB-free
    // engine-level check of the same behaviour. Measured against unmodified
    // `main` and found already GREEN here too — row-dependent per-row `null`
    // semantics were never broken by this change, only the static-parse case
    // above was. Relabelled from tasks.md's "proof" to guard per the
    // evidence rule: a test is proof only if it is red before the fix, and
    // this one is not. Kept because it is exactly the test that would catch
    // design.md Decision 6 (hoisting the parse out of the row loop)
    // accidentally collapsing the row-dependent case into the
    // row-independent one — failable by mutation (confirmed: evaluating
    // every row against an empty row map instead of that row's own data
    // turns every value null, not just the divide-by-zero/null-operand
    // rows).
    "GUARD: a compute step with a parseable expression over divide-by-zero and null-operand rows — those rows are null, others compute, run succeeds" in {
      val mixedRows: Seq[Map[String, Any]] = Seq(
        Map("id" -> "1", "a" -> 10, "b" -> 2),    // normal: 5.0
        Map("id" -> "2", "a" -> 10, "b" -> 0),    // divide by zero -> null
        Map("id" -> "3", "a" -> null, "b" -> 2),  // null operand -> null
        Map("id" -> "4", "a" -> 20, "b" -> 4)     // normal: 5.0
      )
      val step = ComputeStep(
        PipelineStepId("compute-4"), PipelineId("p"), 0,
        ComputeConfig(column = "ratio", expression = "$a / $b", `type` = None), now, now
      )
      val out = Await.result(engine.execute(mixedRows, Seq(step), null), 5.seconds)
      out.map(_("ratio")) shouldBe Seq(5.0, null, null, 5.0)
    }

    // PROOF (7.3). The runtime-completeness spec's other named scenario.
    "fail a join step whose joinKey is empty, naming the step and the field" in {
      val step = JoinStep(
        PipelineStepId("join-1"), PipelineId("p"), 0,
        JoinConfig(secondaryInput = SecondaryInput.Source("ds-1"), joinKey = "", joinType = "inner"), now, now
      )
      val thrown = runFailure(step)
      thrown.stepKind shouldBe "join"
      thrown.reason should include("joinKey")
    }

    "fail a window step whose outputColumn is empty, rather than appending a column named \"\"" in {
      val step = WindowStep(
        PipelineStepId("window-1"), PipelineId("p"), 0,
        WindowConfig(Vector("region"), Vector(SortKey("amount", "desc")), "row_number", None, "", None), now, now
      )
      runFailure(step).reason should include("outputColumn")
    }

    "fail a stringops step whose outputColumn is empty" in {
      val step = StringOpsStep(
        PipelineStepId("so-1"), PipelineId("p"), 0,
        StringOpsConfig("upper", "region", "", None, None, None, None), now, now
      )
      runFailure(step).reason should include("outputColumn")
    }

    // GUARD for the CONDITIONAL half of the declaration (task 4.1). `concat`
    // genuinely does not read `field` — it reads `fields` — so an
    // unconditional required-field list would fail every valid concat step.
    // Failable by mutation: drop the `operation == "concat"` condition from
    // `StringOpsStep.requiredConfigProblems` and this goes red while the
    // `upper` proof above stays green.
    "GUARD: still RUN a stringops concat step with an empty field, because concat reads `fields` instead" in {
      val step = StringOpsStep(
        PipelineStepId("so-2"), PipelineId("p"), 0,
        StringOpsConfig("concat", "", "joined", None, Some("-"), None, Some(Vector("id", "region"))), now, now
      )
      val out = runRows(step)
      out should have size 3
      out.head("joined") shouldBe "1-west"
    }

    // GUARD: a fully-configured step is unaffected — the runtime-completeness
    // requirement's own "A step with complete configuration is unaffected"
    // scenario. Asserts the produced rows, not the absence of an exception.
    "GUARD: a fully-configured compute step still produces its column and value" in {
      val step = ComputeStep(
        PipelineStepId("compute-ok"), PipelineId("p"), 0,
        ComputeConfig("doubled", "$amount * 2", None), now, now
      )
      val out = runRows(step)
      out should have size 3
      out.map(_("doubled")) shouldBe Seq(20.0, 40.0, 60.0)
    }
  }

  "The ANALYZE surface (PipelineAnalyzeService)" should {

    // PROOF (7.3). The same determination, from the same declaration, on the
    // other surface — reported through the existing `validationError` field
    // with `outputSchema` falling back to `inputSchema`.
    "report a compute step whose column and expression are both empty, and fall back to the input schema" in {
      val step = analyzed("compute", """{"column":"","expression":""}""")
      step.validationError shouldBe defined
      step.validationError.get should include("column")
      step.validationError.get should include("expression")
      step.outputSchema shouldBe step.inputSchema
    }

    "report a join step whose joinKey is empty" in {
      analyzeError("join", """{"secondaryInput":{"kind":"source","dataSourceId":"ds-1"},"joinKey":"","joinType":"inner"}""").get should include("joinKey")
    }

    // PROOF (task 3.5). Design.md Decision 4: analyze reaches an unparseable
    // compute expression through `validateRawConfig` (the write-path
    // override), which `shapeRejection` evaluates FIRST and which
    // short-circuits `requiredConfigProblems` — so this test intentionally
    // asserts by SUBSTRING against the write path's "compute: invalid
    // expression: " prefix, not the run path's "invalid expression: "
    // prefix. Also confirms `outputSchema` falls back to `inputSchema` for a
    // step with a validation error, per the runtime-completeness spec.
    "report a compute step with an unparseable expression, and fall back to the input schema" in {
      val step = analyzed("compute", """{"column":"value_vs_adp","expression":"stats.adp_ppr - stats.pts_ppr"}""")
      step.validationError shouldBe defined
      step.validationError.get should include("Invalid number literal")
      step.outputSchema shouldBe step.inputSchema
    }

    // The combining requirement: two independent failures on one step join
    // into a single message rather than one silently winning.
    // HEL-1416: a clearly invalid enum value is now rejected by `validateRawConfig` and analyze
    // short-circuits on it (the HEL-1310 trade-off), so the join is exercised with two DRAFT
    // failures that stay analyze-only: a missing required `outputColumn` and a missing `field`.
    "combine a required-value failure with a draft failure on the same step into one message" in {
      val msg = analyzeError("window", """{"function":"lag","outputColumn":""}""").get
      msg should include("outputColumn")
      msg should include("requires 'field'")
    }

    "report only the enum failure (once) when a clearly invalid enum value accompanies a missing required value (HEL-1416)" in {
      val msg = analyzeError("window", """{"function":"bogus_fn","outputColumn":""}""").get
      msg should include("bogus_fn")
      msg should not include "outputColumn"
    }
  }
}
