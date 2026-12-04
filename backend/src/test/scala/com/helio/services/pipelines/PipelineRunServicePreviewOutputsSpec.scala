package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.{RenameConfig, SelectConfig}
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID
import scala.concurrent.Future

/** HEL-1974: the disable/enable and previewOutputs tests of `PipelineRunServiceSpec`; same subjects, shared setup in [[PipelineRunServiceSeedSupport]]. */
class PipelineRunServicePreviewOutputsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with PipelineRunServiceSeedSupport {

  "PipelineRunService (HEL-412 disable/enable)" should {

    "skips a disabled step during a real run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows should have size 2
      rows.foreach { row =>
        row.fields.keySet should contain("name")
        row.fields.keySet should not contain "renamed_name"
      }
    }

    "applies an enabled step during a real run (control)" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = true))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows should have size 2
      rows.foreach { row =>
        row.fields.keySet should contain("renamed_name")
        row.fields.keySet should not contain "name"
      }
    }

    "skips a disabled step during a dry run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows.foreach { row =>
        row.fields.keySet should contain("name")
        row.fields.keySet should not contain "renamed_name"
      }
    }

    "an all-disabled pipeline behaves as a zero-step source passthrough" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))
      await(insertStep(pid, "select", SelectConfig(Vector("name")), dummyUser, enabled = false))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows should have size 2
      // A pipeline with only disabled steps behaves like a zero-step
      // pipeline: both original source columns survive (the `select` step,
      // if it had run, would have dropped `score`).
      rows.foreach { row =>
        row.fields.keySet should contain allOf ("name", "score")
      }
    }

    "re-enabling a disabled step restores it, config intact" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))
      seedOutputAtTrunkLast(pid)

      await(stepRepo.updateInternal(step.id, config = None, position = None, enabled = Some(true), actor = dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows.foreach(_.fields.keySet should contain("renamed_name"))
    }
  }


  "PipelineRunService.previewOutputs (HEL-906 cycle 10, P1.4's preview_outputs(pipelineId, outputId?) dependency)" should {

    "previews a step-bound Output's own node, scoped by outputId rather than stepId" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val output = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "preview-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, Some(output.id), dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 1
      envelope.outputs.head.outputId shouldBe output.id.value
      envelope.outputs.head.preview.rows should not be empty
    }

    "previews a SOURCE-bound Output (node.stepId = None) as the raw source rows" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val output = await(outputRepo.insertInternal(pid, None, dummyUser.id, "source-preview-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, Some(output.id), dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.outputs.head.preview.rows should not be empty
    }

    "404s for an Output that does not exist" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val result = await(service.previewOutputs(pid, Some(OutputId(UUID.randomUUID().toString)), dummyUser))
      result shouldBe a[Left[_, _]]
    }

    "404s when the outputId belongs to a DIFFERENT pipeline than the one in the path" in {
      val dsId1 = seedRestDs(RestSuccessUrl)
      val pid1  = seedPipeline(dsId1)
      val dsId2 = seedRestDs(RestSuccessUrl)
      val pid2  = seedPipeline(dsId2)
      val outputOnPid2 = await(outputRepo.insertInternal(pid2, None, dummyUser.id, "wrong-pipeline-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid1, Some(outputOnPid2.id), dummyUser))
      result shouldBe a[Left[_, _]]
    }

    // AC requirement (evaluation-6.md item 2): the run-state-unchanged assertion must be a
    // REAL test that would fail if a preview call accidentally mutated run state -- not
    // assumed. Captures the pipeline's `lastRunStatus`/`lastRunAt` BEFORE the preview call,
    // asserts they are still None immediately after a real submit populated NON-None values
    // on a DIFFERENT pipeline (sanity that the assertion mechanism itself can detect a
    // mutation), then confirms THIS pipeline's own run state is untouched by its preview call.
    "does not mutate last_run_status/last_run_at (single-Output arm) -- a REAL run on a different pipeline in between proves the assertion mechanism can detect a mutation" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val output = await(outputRepo.insertInternal(pid, None, dummyUser.id, "unchanged-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val before = await(pipelineRepo.findByIdInternal(pid)).get
      before.lastRunStatus shouldBe None
      before.lastRunAt shouldBe None

      // Sanity check the assertion mechanism itself: a REAL run on a SEPARATE pipeline DOES
      // populate lastRunStatus/lastRunAt -- proving this test would catch a preview that
      // accidentally called the same mutation path.
      val otherDsId = seedRestDs(RestSuccessUrl)
      val otherPid  = seedPipeline(otherDsId)
      await(service.submit(otherPid, isDry = false, dummyUser))
      val otherAfterRealRun = await(pipelineRepo.findByIdInternal(otherPid)).get
      otherAfterRealRun.lastRunStatus shouldBe defined
      otherAfterRealRun.lastRunAt shouldBe defined

      val result = await(service.previewOutputs(pid, Some(output.id), dummyUser))
      result shouldBe a[Right[_, _]]

      val after = await(pipelineRepo.findByIdInternal(pid)).get
      after.lastRunStatus shouldBe None
      after.lastRunAt shouldBe None
    }

    // ── outputId ABSENT: the all-Outputs arm (HEL-906 cycle 10) ──────────────────────────────

    "with outputId absent, previews EVERY Output on the pipeline in the SAME envelope shape" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val sourceOutput = await(outputRepo.insertInternal(pid, None, dummyUser.id, "src-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val stepOutput   = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "step-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs.map(_.outputId).toSet shouldBe Set(sourceOutput.id.value, stepOutput.id.value)
      envelope.outputs.foreach(_.preview.rows should not be empty)
    }

    "with outputId absent, computes each DISTINCT node's preview only ONCE even when multiple Outputs share it" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val outputA = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "shared-out-a", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val outputB = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "shared-out-b", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 2
      val byId = envelope.outputs.map(o => o.outputId -> o.preview).toMap
      // Both Outputs share the SAME node -- their previews must be identical (proves both were
      // resolved from the one computed-once result, not two independent, possibly-diverging runs).
      byId(outputA.id.value).rows shouldBe byId(outputB.id.value).rows
    }

    "with outputId absent, an empty envelope for a pipeline with no Outputs" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.outputs shouldBe empty
    }

    // Same AC requirement as the single-Output arm above, but for the all-Outputs path -- the
    // evaluation-explicitly-named risk: "that's exactly where a mutation would be most likely
    // to slip in given more work happens per call."
    "does not mutate last_run_status/last_run_at (all-Outputs arm) -- a REAL run on a different pipeline in between proves the assertion mechanism can detect a mutation" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      await(outputRepo.insertInternal(pid, None, dummyUser.id, "unchanged-out-1", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "unchanged-out-2", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val before = await(pipelineRepo.findByIdInternal(pid)).get
      before.lastRunStatus shouldBe None
      before.lastRunAt shouldBe None

      val otherDsId = seedRestDs(RestSuccessUrl)
      val otherPid  = seedPipeline(otherDsId)
      await(service.submit(otherPid, isDry = false, dummyUser))
      val otherAfterRealRun = await(pipelineRepo.findByIdInternal(otherPid)).get
      otherAfterRealRun.lastRunStatus shouldBe defined
      otherAfterRealRun.lastRunAt shouldBe defined

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.outputs should have size 2

      val after = await(pipelineRepo.findByIdInternal(pid)).get
      after.lastRunStatus shouldBe None
      after.lastRunAt shouldBe None
    }

    "with outputId absent, 404s for a pipeline the caller cannot see" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val result = await(service.previewOutputs(PipelineId(UUID.randomUUID().toString), None, dummyUser))
      result shouldBe a[Left[_, _]]
      val _ = pid
    }

    // ── HEL-994: closure guards on `previewOutputs`' OWN path (both arms) ────────────────────
    //
    // HEL-957 (merged 0f758ff3) guarded the shared `closureOf` slice at
    // `PipelineRunPreview.previewAtNode`'s `closureOf` call, reached transitively by `previewOutputs`.
    // That covers a break in `closureOf`/`previewAtNode`, but NOT a change to how
    // `previewOutputs`' own body resolves its target/root or the arguments it hands
    // `previewAtNode` -- every HEL-957 guard drives `previewStep`, never this caller. These guards
    // close that caller-specific gap, per design.md D1/D5.
    //
    // Fixture (design.md D2, D2a, D3; skeptic-design-2.md's non-blocking note on tasks 1.2-1.4):
    // a three-node trunk `stepA -> stepB -> target` (Output `targetOutput` bound to `target`,
    // closure {stepA, stepB, target}), plus a SECOND branch off `stepA` -- `branchNode` -- that is
    // simultaneously (a) the AC3-required ENABLED node outside `target`'s closure, and (b) its own
    // step-bound Output (`branchOutput`, closure {stepA, branchNode}), so the all-Outputs guard's
    // assertion on `branchOutput`'s OWN key set doubles as D3's positive control: it demonstrates
    // `branchNode`'s id DOES get count-recorded when it is genuinely inside a previewed closure,
    // which is exactly what makes its ABSENCE from `targetOutput`'s key set load-bearing rather
    // than a silent `InProcessPipelineEngine` `if (next.enabled)` vacuity (D3). Deciding the
    // off-closure node IS the second branch's Output-bound node (rather than a third, unbound
    // node) is the explicit resolution of skeptic round 2's fixture-ambiguity note -- a third
    // unbound node would leave D3's positive control with no vehicle.
    def seedClosureGuardFixture(): (PipelineId, PipelineStep, PipelineStep, PipelineStep, PipelineStep, OutputId, OutputId) = {
      val dsId   = seedRestDs(RestBigUrl)
      val pid    = seedPipeline(dsId)
      val stepA  = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val stepB  = await(insertStep(pid, "limit", LimitConfig(8), dummyUser)) // chains onto stepA's trunk-last
      val target = await(insertStep(pid, "limit", LimitConfig(5), dummyUser)) // chains onto stepB's trunk-last
      val branchNode = await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(1), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      )) // stepA's SECOND child -- off target's closure ({stepA} only), ENABLED (AC3)
      val targetOutput = await(outputRepo.insertInternal(pid, Some(target.id), dummyUser.id, "closure-guard-target-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val branchOutput = await(outputRepo.insertInternal(pid, Some(branchNode.id), dummyUser.id, "closure-guard-branch-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      (pid, stepA, stepB, target, branchNode, targetOutput.id, branchOutput.id)
    }

    // Guard for the single-Output arm (design.md D5): drives ONLY `case Some(id) =>` (:~338-350),
    // which resolves `output.node.stepId`/`output.node.rootId` and hands them to `previewAtNode`
    // itself -- logic with no analogue in `previewStep`, hence uncovered by every HEL-957 guard.
    "closure-guard: single-Output arm's stepRowCounts key set observes exactly the target's OWN dependency closure (HEL-994 AC1, D1, D5)" in {
      val (pid, stepA, stepB, target, _, targetOutputId, _) = seedClosureGuardFixture()

      val result = await(service.previewOutputs(pid, Some(targetOutputId), dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 1
      // Key set only (AC1/design.md D1) -- the target's own ROWS are read through the node-keyed
      // lookup at :527 and are invariant under a widening mutation by construction; asserting on
      // them would prove nothing. If M1 (single-Output arm, drop `stepId` -> `None`) lands, this
      // key set collapses to `{}` (the source-level empty-slice arm), a real observed mismatch.
      envelope.outputs.head.preview.stepRowCounts.keySet shouldBe Set(stepA.id.value, stepB.id.value, target.id.value)
    }

    // Guard for the all-Outputs arm (design.md D5): drives ONLY `case None =>` (:~352-374) --
    // the `distinctNodeKeys` dedup, the per-key `Future.traverse` of `previewAtNode`, and the
    // `byNodeKey` re-pairing back onto each Output. This dedup/re-pair logic has NO analogue in
    // `previewStep`, so it is the single largest previewOutputs-specific gap HEL-957 could not
    // have covered. Also serves as D3's positive control (see fixture comment above): the
    // `branchOutput` entry's key set containing `branchNode`'s id proves count-recordability on
    // this exact fixture, making `branchNode`'s absence from `targetOutput`'s key set meaningful.
    "closure-guard: all-Outputs arm's stepRowCounts key sets observe each Output's OWN closure, doubling as D3's non-degeneracy positive control (HEL-994 AC1, AC3, D1, D3, D5)" in {
      val (pid, stepA, stepB, target, branchNode, targetOutputId, branchOutputId) = seedClosureGuardFixture()

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 2
      val keySetByOutputId = envelope.outputs.map(o => o.outputId -> o.preview.stepRowCounts.keySet).toMap
      // The target's own entry: exactly its dependency closure. If M2 (all-Outputs arm, drop the
      // per-node target passed to previewAtNode -> None) lands, EVERY entry collapses to `{}`.
      keySetByOutputId(targetOutputId.value) shouldBe Set(stepA.id.value, stepB.id.value, target.id.value)
      // D3 positive control + the branch's own closure. If M3 (re-pair via `distinctNodeKeys.head`
      // instead of each Output's own node key) lands, this entry silently carries whichever
      // OTHER entry's key set `distinctNodeKeys.head` happens to resolve to instead of its own.
      keySetByOutputId(branchOutputId.value) shouldBe Set(stepA.id.value, branchNode.id.value)
    }
  }

}
