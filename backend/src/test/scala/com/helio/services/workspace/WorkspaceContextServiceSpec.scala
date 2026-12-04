package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.dashboards.DashboardService
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.WorkspaceContextService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.api.JsonProtocols
import com.helio.api.protocols.workspace.WorkspaceContextCounts
import com.helio.domain._
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsObject, JsString}
import scala.concurrent.{ExecutionContext, Future}

/** HEL-371 tasks.md section 4 — `WorkspaceContextService.assemble` coverage.
 *
 *  Uses the same simplified `DbContext(db, db)` pattern `PipelineAnalyzeRoutesSpec`
 *  / `ResourceTaggingSpec` use (not the real-RLS dual-pool harness
 *  `WorkspaceTeardownServiceSpec` uses) — every read this service composes
 *  (`DataSourceService.findAll`, `DataTypeRepository.findAll`,
 *  `DashboardService.findAll`, `PipelineService.listSummaries`/`analyze`)
 *  already filters explicitly by `owner_id` in its own Slick query (not via
 *  RLS), so the simpler single-pool harness is the right tool here (design.md
 *  D1 — this service performs no direct DB access of its own). */
class WorkspaceContextServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport with WorkspaceContextServiceSupport {

  "assemble (4.1 empty workspace)" should {
    "return all-zero counts and empty collections for a user with nothing" in {
      val resp = await(service.assemble(userEmpty))
      resp.counts shouldBe WorkspaceContextCounts(0, 0, 0, 0)
      resp.dataSources shouldBe empty
      resp.dataTypes shouldBe empty
      resp.pipelines shouldBe empty
      resp.dashboards shouldBe empty
    }
  }

  // ── 4.2 Owner-scoping ───────────────────────────────────────────────────

  "assemble (4.2 owner-scoping)" should {
    "never surface another user's resources, and counts reflect only the caller's own" in {
      val bSource = createSource(userB, "b-source")
      createPipeline(userB, bSource.id, "b-pipeline")
      createDashboard(userB, "b-dash")

      createSource(userA, "a-source")
      createDashboard(userA, "a-dash")

      val resp = await(service.assemble(userA))

      resp.dataSources.map(_.name) shouldBe Vector("a-source")
      resp.dashboards.map(_.name) shouldBe Vector("a-dash")
      resp.pipelines shouldBe empty
      // HEL-904 task 3.12: `dataTypes` now sources from Outputs -- a source-companion DataType
      // (auto-minted by `createSource`, no Output ever attached to it) is no longer surfaced at
      // all; neither user created a pipeline/Output here, so `dataTypes` is empty for both.
      resp.dataTypes shouldBe empty

      resp.counts.dataSources shouldBe 1
      resp.counts.dashboards shouldBe 1
      resp.counts.pipelines shouldBe 0

      // Independently confirm B's response is unaffected (not just that A's is right).
      val respB = await(service.assemble(userB))
      respB.dataSources.map(_.name) shouldBe Vector("b-source")
      respB.pipelines.map(_.name) shouldBe Vector("b-pipeline")
      respB.dashboards.map(_.name) shouldBe Vector("b-dash")
    }
  }

  // ── 4.3 pipelineOutput classification ──────────────────────────────────

  "assemble (4.3 pipelineOutput classification)" should {
    // HEL-904 task 3.12: the source-companion-vs-pipeline-output DISTINCTION this test used to
    // exercise no longer exists on the Output model -- every `dataTypes` entry is, by
    // construction, a projection of a pipeline node, so `pipelineOutput` is unconditionally
    // `true` and `sourceId` is unconditionally `None`. A source-companion DataType (still minted
    // internally by `createSource`, unaffected by this ticket) simply never appears in
    // `dataTypes` at all (see the 4.2 owner-scoping test above) -- there is no longer a `false`
    // case to assert.
    "flag every Output as pipelineOutput = true, with no sourceId" in {
      val source   = createSource(userA, "classify-source")
      val pipeline = createPipeline(userA, source.id, "classify-pipeline", "classify-output")

      val resp = await(service.assemble(userA))

      resp.dataTypes.map(_.name) should not contain "classify-source"

      val output = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      output.pipelineOutput shouldBe true
      output.sourceId shouldBe None
    }
  }

  // ── 4.4 Per-step output columns, in order ──────────────────────────────

  "assemble (4.4 per-step output columns)" should {
    "report each step's outputColumns in step order, from the analyze path" in {
      val source   = createSource(userA, "steps-source")
      val pipeline = createPipeline(userA, source.id, "steps-pipeline", "steps-output")

      // Companion source schema is [value] (from createSource's static payload).
      // A select then a rename step give distinct, order-verifiable outputs.
      val selectStep = await(pipelineStepRepo.insertInternal(PipelineId(pipeline.id), "select", SelectConfig(Vector("value")), enabled = true, explicitRootId = None))
      await(pipelineStepRepo.insertInternal(PipelineId(pipeline.id), "rename", RenameConfig(Map("value" -> "renamed")), enabled = true, parentStepId = Some(selectStep.id), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.pipelines.find(_.id == pipeline.id).getOrElse(fail("pipeline missing"))

      entry.stepsError shouldBe None
      // HEL-949: under a genuine trunk, `position` is scoped to siblings-under-the-same-parent
      // (PipelineStepRepository.insertInternalAction), so a two-step trunk is positions (0, 0),
      // not (0, 1) -- that value never carried step ORDER even before this fix. Order comes from
      // `executionOrder`'s tree traversal (PipelineStepRepository.scala:747-772: walk the trunk
      // child before appending tails), which WorkspaceContextService inherits via
      // `PipelineService.analyze` -> `PipelineAnalyzeService.analyze`'s sequential
      // inputSchema(N) == outputSchema(N-1) threading over that same order. So the ordering claim
      // is re-expressed against `outputColumns`, the property this test can actually observe,
      // rather than against `position`, which was never the order-bearing field.
      entry.steps.map(_.position) shouldBe Vector(0, 0)
      entry.steps.map(_.outputColumns) shouldBe Vector(Vector("value"), Vector("renamed"))
    }
  }

  "assemble (HEL-914 task 6.6 lane tree)" should {
    "report id/parentId/rootId/op/outputIds per node, and bound Outputs by their nodeStepId" in {
      val source   = createSource(userA, "lane-tree-source")
      val pipeline = createPipeline(userA, source.id, "lane-tree-pipeline", "lane-tree-output")

      val selectStep = await(pipelineStepRepo.insertInternal(PipelineId(pipeline.id), "select", SelectConfig(Vector("value")), enabled = true, explicitRootId = None))
      val renameStep = await(pipelineStepRepo.insertInternal(PipelineId(pipeline.id), "rename", RenameConfig(Map("value" -> "renamed")), enabled = true, parentStepId = Some(selectStep.id), explicitRootId = None))
      val boundOutput = await(outputRepo.insertInternal(PipelineId(pipeline.id), Some(renameStep.id), userA.id, "Lane output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(userA.id)))

      val resp  = await(service.assemble(userA))
      val entry = resp.pipelines.find(_.id == pipeline.id).getOrElse(fail("pipeline missing"))

      entry.laneTree should have size 2
      val bySelectId = entry.laneTree.map(n => n.id -> n).toMap

      val selectNode = bySelectId(selectStep.id.value)
      selectNode.parentId shouldBe None
      selectNode.op shouldBe "select"
      selectNode.outputIds shouldBe empty
      selectNode.rootId should not be empty

      val renameNode = bySelectId(renameStep.id.value)
      renameNode.parentId shouldBe Some(selectStep.id.value)
      renameNode.op shouldBe "rename"
      renameNode.outputIds shouldBe Vector(boundOutput.id.value)
      renameNode.rootId shouldBe selectNode.rootId
    }
  }

  // ── 4.5 One pipeline's analyze failure degrades gracefully ─────────────

  "buildPipeline (4.5 analyze-failure degrade)" should {
    "degrade to steps: [] + stepsError for a summary whose pipeline no longer exists, " +
      "without affecting a sibling pipeline's own successful entry" in {
      implicit val ec: ExecutionContext = routeEc
      val goodSource    = createSource(userA, "degrade-good-source")
      val goodPipeline  = createPipeline(userA, goodSource.id, "degrade-good-pipeline", "degrade-good-output")
      val goodSummaries = await(pipelineService.listSummaries(userA)).filter(_.id == goodPipeline.id)
      goodSummaries should have size 1

      val brokenSource    = createSource(userA, "degrade-broken-source")
      val brokenPipeline  = createPipeline(userA, brokenSource.id, "degrade-broken-pipeline", "degrade-broken-output")
      val brokenSummaries = await(pipelineService.listSummaries(userA)).filter(_.id == brokenPipeline.id)
      brokenSummaries should have size 1

      // Delete the "broken" pipeline out from under its already-fetched summary —
      // reproduces the real race `analyze` degrades against (design.md D5):
      // listSummaries succeeded, but by the time analyze runs the pipeline is gone.
      await(pipelineRepo.delete(PipelineId(brokenPipeline.id), userA))

      val results = await(Future.traverse(goodSummaries ++ brokenSummaries)(service.buildPipeline(_, userA)))

      val goodEntry   = results.find(_.id == goodPipeline.id).getOrElse(fail("good pipeline entry missing"))
      val brokenEntry = results.find(_.id == brokenPipeline.id).getOrElse(fail("broken pipeline entry missing"))

      goodEntry.steps shouldBe empty // no steps added in this fixture
      goodEntry.stepsError shouldBe None

      brokenEntry.steps shouldBe empty
      brokenEntry.stepsError shouldBe defined
      brokenEntry.stepsError.get should not be empty
    }
  }

  // ── HEL-372 4.3 Sample rows per pipeline-output DataType ────────────────

  "assemble (HEL-372 4.3 sample rows)" should {
    "report up to 5 sampleRows, drawn in row order, for a pipeline-output DataType " +
      "whose snapshot has more than 5 rows" in {
      val source   = createSource(userA, "samplerows-source")
      val pipeline = createPipeline(userA, source.id, "samplerows-pipeline", "samplerows-output")

      setDataTypeFields(pipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      val rows = (0 until 7).map(i => JsObject("name" -> JsString(s"row-$i")))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, rows, explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      entry.sampleRows should have size 5
      entry.sampleRows.map(_.fields("name")) shouldBe (0 to 4).map(i => JsString(s"row-$i")).toVector
    }

    "report [] for a pipeline-output DataType whose pipeline has never run" in {
      val source   = createSource(userA, "norun-source")
      val pipeline = createPipeline(userA, source.id, "norun-pipeline", "norun-output")

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      entry.sampleRows shouldBe empty
    }

    // HEL-904 task 3.12: a source-companion DataType is no longer surfaced in `dataTypes` at all
    // (it has no Output) -- the "without issuing a row query" half of this test's original intent
    // (no `data_type_rows` fetch for a companion) has no equivalent to assert here since there is
    // no entry to fetch rows for in the first place.
    "never surface a source-companion DataType (no Output attached to it) in dataTypes at all" in {
      createSource(userA, "companion-samplerows-source")

      val resp = await(service.assemble(userA))

      resp.dataTypes.map(_.name) should not contain "companion-samplerows-source"
    }

    "never include a string-body content field's value in sampleRows" in {
      val source   = createSource(userA, "content-source")
      val pipeline = createPipeline(userA, source.id, "content-pipeline", "content-output")

      setDataTypeFields(pipeline.outputId, Vector(
        DataField("title", "Title", "string", nullable = false),
        DataField("body", "Body", "string-body", nullable = true)
      ))
      val bigBody = "y" * 500
      await(nodeSnapshotRepo.overwriteRows(
        pipeline.id, None,
        Seq(JsObject("title" -> JsString("doc"), "body" -> JsString(bigBody)))
      , explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))

      entry.sampleRows should have size 1
      entry.sampleRows.head.fields.keySet should not contain "body"
      entry.sampleRows.head.fields("title") shouldBe JsString("doc")
    }
  }

  // ── HEL-372 4.4 Owner-scoping (extends 4.2) ─────────────────────────────

  "assemble (HEL-372 4.4 owner-scoping — sample rows)" should {
    "never surface another user's sampleRows" in {
      val aSource   = createSource(userA, "scoped-a-source")
      val aPipeline = createPipeline(userA, aSource.id, "scoped-a-pipeline", "scoped-a-output")
      setDataTypeFields(aPipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(aPipeline.id, None, Seq(JsObject("name" -> JsString("secret-a"))), explicitRootId = None))

      val bSource   = createSource(userB, "scoped-b-source")
      val bPipeline = createPipeline(userB, bSource.id, "scoped-b-pipeline", "scoped-b-output")
      setDataTypeFields(bPipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(bPipeline.id, None, Seq(JsObject("name" -> JsString("secret-b"))), explicitRootId = None))

      val respB  = await(service.assemble(userB))
      val entryB = respB.dataTypes.find(_.id == bPipeline.outputId).getOrElse(fail("b output DataType missing"))
      entryB.sampleRows.map(_.fields("name")) shouldBe Vector(JsString("secret-b"))

      // B's response doesn't even carry A's DataType entry — and even if it
      // did, no sampleRows cell anywhere in B's response may equal A's value.
      respB.dataTypes.exists(_.id == aPipeline.outputId) shouldBe false
      respB.dataTypes.flatMap(_.sampleRows).flatMap(_.fields.values) should not contain JsString("secret-a")
    }
  }
}
