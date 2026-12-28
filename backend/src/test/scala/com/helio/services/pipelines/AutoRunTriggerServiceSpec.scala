package com.helio.services.pipelines

import com.helio.domain.engine.{PipelineAnalyzeService, PipelineCostEstimator, SchemaField}
import com.helio.domain.model._
import com.helio.domain.steps.{ComputeConfig, UpsertMode, UpsertSourceConfig, UpsertTarget}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.time.Instant

/** HEL-1093 tasks.md 2.1/3.1/3.8/3.10 -- `AutoRunTriggerService.triggerAutoRun`'s eligibility
 *  evaluation: an eligible (cheap-verdict) pipeline gets a debounce row scheduled, a denied one
 *  does not (with the denial reason logged, not silently dropped), a pipeline's own write-back
 *  step never itself schedules a further auto-run (mechanically excluded -- it never reaches this
 *  class at all, since `DataSourceRepository.applyWriteBacks` is a distinct code path from every
 *  `DataSourceService` row-mutation method), and a multi-root pipeline with roots owned by
 *  DIFFERENT users is still correctly evaluated (design.md Decision 2a -- the design-gate round 1
 *  fix: privileged `findByIdInternal` root resolution, never the writer-scoped `findByIdOwned` the
 *  original plan would have reused). */
class AutoRunTriggerServiceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with AutoRunTriggerServiceSupport {


  "triggerAutoRun" should {

    "schedules a debounce row for an eligible (cheap) pipeline reading the written data source" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))

      await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      debounceRowExists(pid) shouldBe true
    }

    "does NOT schedule a debounce row for a pipeline denied by the cost verdict (an AI step), " +
      "while an eligible sibling pipeline reading the SAME data source DOES get one -- proving " +
      "this evaluation actually distinguishes denied from eligible, not merely never scheduling " +
      "anything (HEL-1093 tasks.md 3.1)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val deniedPid   = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(deniedPid)
      val eligiblePid = seedPipeline(owner, Vector(dsId))

      await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      debounceRowExists(deniedPid) shouldBe false
      debounceRowExists(eligiblePid) shouldBe true
    }

    // HEL-1279 tasks.md 1.1/3.1/3.2
    "denies (step-config-invalid, canRun=false even for the owner, NO debounce row) a pipeline whose only " +
      "enabled step is a cheap op with a missing required config (HEL-1279 tasks.md 1.1)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))
      val step  = seedMisconfiguredComputeStep(pid)

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      val denied = deniedEntry(results, pid)
      denied shouldBe defined
      denied.get.reasons.map(_.code) shouldBe Vector("step-config-invalid")
      denied.get.reasons.head.stepId shouldBe Some(step.id.value)
      denied.get.canRun shouldBe false
      debounceRowExists(pid) shouldBe false
    }

    "a misconfigured step is denied with canRun=false for an EDITOR grantee too, and the denial is invisible to a stranger (HEL-1279 3.2)" in {
      cleanDb()
      val owner    = seedUser()
      val editor   = seedUser()
      val stranger = seedUser()
      val dsId     = seedDataset(owner)
      val pid      = seedPipeline(owner, Vector(dsId))
      seedMisconfiguredComputeStep(pid)
      seedGrant(pid, editor, "editor")

      deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(editor), Instant.now())), pid).map(_.canRun) shouldBe Some(false)
      await(service.triggerAutoRun(dsId, AuthenticatedUser(stranger), Instant.now())) shouldBe empty
    }

    "a DISABLED misconfigured step does not deny auto-run (HEL-1279 4.2)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))
      seedMisconfiguredComputeStep(pid, enabled = false)

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      results should contain (EvaluatedPipeline.Allowed(pid))
      debounceRowExists(pid) shouldBe true
    }

    "a cost denial AND a misconfigured step report BOTH reasons, cost first, with canRun=false (HEL-1279 4.2)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)
      seedMisconfiguredComputeStep(pid)

      val denied = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now())), pid)

      denied shouldBe defined
      denied.get.reasons.map(_.code) shouldBe Vector("ai-step", "step-config-invalid")
      denied.get.canRun shouldBe false
      debounceRowExists(pid) shouldBe false
    }

    // HEL-1280 guard (HEL-1279 4.1): a step referencing a column absent from the stored inferred
    // schema gets a SCHEMA-DERIVED validationError from analyze (class 2), which must NOT deny
    // auto-run -- only the schema-independent config class does.
    "a schema-derived analyze validationError (HEL-1280 false-positive class) does NOT deny auto-run (HEL-1279 4.1)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))
      val node = PipelineAnalyzeService.NodeStepInput(
        id = "s1", parentStepId = None, position = 0, op = "compute",
        config = ComputeConfig("c", "$missing_col + 1", Some("string")).toJson.compactPrint
      )
      val analyzed = PipelineAnalyzeService.analyzeNodes(Vector(node), Vector(SchemaField("name", "string")))
      analyzed("s1").validationError.exists(_.contains("Unknown field")) shouldBe true // premise: analyze flags it
      await(pipelineStepRepo.insertInternal(pid, "compute", ComputeConfig("c", "$missing_col + 1", Some("string")), enabled = true, parentStepId = None, explicitRootId = None))

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      results should contain (EvaluatedPipeline.Allowed(pid))
      debounceRowExists(pid) shouldBe true
    }

    "evaluates every pipeline reading the data source independently in one call" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pidA = seedPipeline(owner, Vector(dsId))
      val pidB = seedPipeline(owner, Vector(dsId))
      val pidC = seedPipeline(owner, Vector(dsId))

      await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      debounceRowExists(pidA) shouldBe true
      debounceRowExists(pidB) shouldBe true
      debounceRowExists(pidC) shouldBe true
    }

    // HEL-1093 tasks.md 3.10 (design-gate round 1 fix, design.md Decision 2a): a pipeline with
    // two roots -- one owned by the writer, one owned by a DIFFERENT user -- must still be
    // evaluated as autoRunnable. The original ("verbatim reuse analyze's gathering") design
    // would have resolved the co-root via `findByIdOwned` scoped to the WRITER, which returns
    // `None` for a root the writer doesn't own -> `unclassified-source` -> wrongly denied. This
    // class has NO `AuthenticatedUser`/writer concept in its signature at all (by construction,
    // per Decision 2a's fix) -- `resolveRoot = dataSourceRepo.findByIdInternal` is privileged and
    // resolves every root regardless of ownership, so a regression back to a writer-scoped
    // resolver would make this test fail red.
    "a pipeline with roots owned by DIFFERENT users is still correctly evaluated as autoRunnable " +
      "when the write lands on one of them (multi-root, mixed-ownership; HEL-1093 tasks.md 3.10)" in {
      cleanDb()
      val writer      = seedUser()
      val otherOwner  = seedUser()
      val writerDsId  = seedDataset(writer)
      val otherDsId   = seedDataset(otherOwner)
      // The PIPELINE itself is owned by `writer` here -- what matters for 3.10 is that one of
      // its ROOTS (otherDsId) is a data source `writer` does NOT own, mirroring an editor
      // grantee's own source bound as a co-root (design.md Context).
      val pid = seedPipeline(writer, Vector(writerDsId, otherDsId))

      await(service.triggerAutoRun(writerDsId, AuthenticatedUser(writer), Instant.now()))

      debounceRowExists(pid) shouldBe true
    }

    "a denial reason is available (logged), not silently dropped -- the estimator's own reasons " +
      "vector is non-empty for the denied pipeline (probed via PipelineCostEstimator directly, " +
      "the same classification this service calls)" in {
      // Not a DB assertion (log output isn't queryable) -- this documents/pins the CONTRACT this
      // service's logging depends on: `PipelineCostEstimator.estimate` never returns
      // `autoRunnable = false` with an empty `reasons` vector (CostVerdict's private constructor
      // makes that combination unconstructable), so the INFO log line this service emits on
      // denial always has real content to report.
      val verdict = PipelineCostEstimator.estimate(
        PipelineCostEstimator.CostInput(
          steps = Vector(PipelineCostEstimator.StepInput("s1", "analyzewithai", readsBilledSource = false)),
          roots = Vector(PipelineCostEstimator.RootCost("r1", Some("dataset"), hasSourceUrl = false, datasetRowCount = Some(1L))),
          lastRunRowCount = Some(1L)
        )
      )
      verdict.autoRunnable shouldBe false
      verdict.reasons should not be empty
    }
  }

  // HEL-1096 design.md D1 (skeptic-design-1.md CR1): the two ACL checks -- `visible` (gates
  // whether an entry is returned AT ALL) and `canRun` (gates the run action only) -- both
  // computed against the WRITER passed to `triggerAutoRun`, never the pipeline owner.
  "the response-facing visibility/canRun gates for a denied pipeline (HEL-1096 design.md D1)" should {

    "returns a Denied entry with canRun=true when the WRITER is the pipeline's owner" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      val entry = deniedEntry(results, pid)
      entry shouldBe defined
      entry.get.canRun shouldBe true
      entry.get.reasons should not be empty
    }

    "returns a Denied entry with canRun=true when the WRITER holds an EDITOR grant (not ownership)" in {
      cleanDb()
      val owner  = seedUser()
      val editor = seedUser()
      val dsId   = seedDataset(owner)
      val pid    = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)
      seedGrant(pid, editor, "editor")

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(editor), Instant.now()))

      val entry = deniedEntry(results, pid)
      entry shouldBe defined
      entry.get.canRun shouldBe true
    }

    "returns a Denied entry with canRun=false (reasons still present) when the WRITER holds only " +
      "a VIEWER grant" in {
      cleanDb()
      val owner  = seedUser()
      val viewer = seedUser()
      val dsId   = seedDataset(owner)
      val pid    = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)
      seedGrant(pid, viewer, "viewer")

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(viewer), Instant.now()))

      val entry = deniedEntry(results, pid)
      entry shouldBe defined
      entry.get.canRun shouldBe false
      entry.get.reasons should not be empty
    }

    "omits the entry entirely when the WRITER holds no grant (owner, editor, or viewer) on the " +
      "denied pipeline at all -- the denial is still evaluated/logged, just never returned" in {
      cleanDb()
      val owner    = seedUser()
      val stranger = seedUser()
      val dsId     = seedDataset(owner)
      val pid      = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(stranger), Instant.now()))

      deniedEntry(results, pid) shouldBe None
    }

    "an ALLOWED pipeline is unaffected by the writer's visibility -- it's reported as Allowed " +
      "regardless of grant" in {
      cleanDb()
      val owner    = seedUser()
      val stranger = seedUser()
      val dsId     = seedDataset(owner)
      val pid      = seedPipeline(owner, Vector(dsId))

      val results = await(service.triggerAutoRun(dsId, AuthenticatedUser(stranger), Instant.now()))

      results.collectFirst { case a: EvaluatedPipeline.Allowed if a.pipelineId == pid => a } shouldBe defined
    }
  }

  "denial reason text by writer (HEL-1800)" should {

    "neutralizeReasons maps an unknown code to the generic sentence and leaves step-config-invalid and stepId alone" in {
      import PipelineCostEstimator.CostReason
      val out = AutoRunTriggerService.neutralizeReasons(Vector(
        CostReason("some-future-code", "Estimated 99 rows", Some("s9")),
        CostReason("step-config-invalid", "Step 's1' needs a column", Some("s1"))
      ))
      out shouldBe Vector(
        CostReason("some-future-code", PipelineAnalyzeReads.GenericReasonDetail, Some("s9")),
        CostReason("step-config-invalid", "Step 's1' needs a column", Some("s1"))
      )
    }

    val neutralAi = "A step in this pipeline uses AI, so it is not updated automatically."

    "gives a VIEWER grantee the neutral sentence for an estimator reason, keeping code and stepId" in {
      cleanDb()
      val owner  = seedUser()
      val viewer = seedUser()
      val dsId   = seedDataset(owner)
      val pid    = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)
      seedGrant(pid, viewer, "viewer")

      val entry = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(viewer), Instant.now())), pid).get
      val ownerEntry = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now())), pid).get
      ownerEntry.reasons.head.detail should include ("uses AI op")
      entry.reasons.map(r => (r.code, r.stepId)) shouldBe ownerEntry.reasons.map(r => (r.code, r.stepId))
      entry.reasons.head.detail shouldBe neutralAi
    }

    "gives an EDITOR grantee the neutral sentence for an estimator reason" in {
      cleanDb()
      val owner  = seedUser()
      val editor = seedUser()
      val dsId   = seedDataset(owner)
      val pid    = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)
      seedGrant(pid, editor, "editor")

      val entry = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(editor), Instant.now())), pid).get
      entry.reasons.head.detail shouldBe neutralAi
    }

    "keeps the full detail for the pipeline OWNER (guard: failable by neutralizing for everyone)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner)
      val pid   = seedPipeline(owner, Vector(dsId))
      seedAnalyzeWithAiStep(pid)

      val entry = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now())), pid).get
      entry.reasons.head.detail should startWith ("Step '")
      entry.reasons.head.detail should include ("analyzewithai")
    }

    "returns a step-config-invalid reason to a grantee unchanged" in {
      cleanDb()
      val owner  = seedUser()
      val editor = seedUser()
      val dsId   = seedDataset(owner)
      val pid    = seedPipeline(owner, Vector(dsId))
      seedMisconfiguredComputeStep(pid)
      seedGrant(pid, editor, "editor")

      val ownerEntry = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now())), pid).get
      val entry      = deniedEntry(await(service.triggerAutoRun(dsId, AuthenticatedUser(editor), Instant.now())), pid).get
      entry.reasons.map(_.code) shouldBe Vector("step-config-invalid")
      entry.reasons shouldBe ownerEntry.reasons
    }
  }

  "the non-cascade property (HEL-1093 tasks.md 3.8)" should {

    "a pipeline's own write-back step (applyWriteBacks) does not itself schedule a debounce row " +
      "for any pipeline reading the written-to dataset -- mechanically excluded because " +
      "applyWriteBacks is a code path this service is never invoked from" in {
      cleanDb()
      val owner = seedUser()
      val writeBackTargetDsId = seedDataset(owner)
      // A downstream pipeline that reads the write-back TARGET -- if the non-cascade property
      // were violated, THIS pipeline would get a debounce row scheduled as a side effect of the
      // write-back below.
      val downstreamPid = seedPipeline(owner, Vector(writeBackTargetDsId))

      val write = PendingWrite(
        "step-1",
        UpsertSourceConfig(UpsertTarget.ExistingSource(writeBackTargetDsId.value), UpsertMode.Append),
        Seq(Map("name" -> "new-row"))
      )
      val result = await(dataSourceRepo.applyWriteBacks(AuthenticatedUser(owner), Vector(write), pipelineStepRepo, maxRows = 10000))
      result shouldBe a[Right[_, _]]

      debounceRowExists(downstreamPid) shouldBe false
    }
  }
}
