package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.UpdatePipelineStepRequest
import com.helio.api.protocols.dashboards.{DashboardResponse, UpdateDashboardRequest}
import com.helio.api.protocols.panels.{PanelResponse, UpdatePanelRequest}
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.api.protocols.pipelines.UpdatePipelineRequest
import com.helio.services.patchsets.PatchSetPreviewService
import com.helio.services.pipelines.PipelineService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.PanelRepository
import org.apache.pekko.actor.typed.scaladsl.adapter._
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.util.UUID

/** Service-level coverage for `PatchSetPreviewService.preview` (HEL-408,
 *  tasks.md 6.1-6.5) — embedded-Postgres integration tests.
 *
 *  **Real RLS, not the simplified `DbContext(db, db)` pattern most ordinary
 *  service specs use.** `PanelRepository.existsBoundToType` (design.md D4's
 *  detection mechanism) is raw SQL with NO `owner_id` predicate — its entire
 *  cross-owner-narrowing correctness depends on Postgres RLS actually being
 *  evaluated under `withUserContext` (tasks.md 6.5, round-3 REFUTE finding).
 *  Mirrors `WorkspaceTeardownServiceSpec`'s dual-pool harness (a real,
 *  non-superuser `helio_app_test` app-pool role + a `helio_privileged`
 *  pool) for the WHOLE spec, not just the RLS-dependent assertions — every
 *  OTHER assertion here (before/after diff correctness, content-check
 *  rejections) is unaffected by RLS actually being enforced (the app-layer
 *  ACL these edits go through already agrees with the RLS policies), so
 *  there is no need to juggle two different `DbContext`s in one file; this
 *  also satisfies tasks.md 6.5's "isolated ... rather than mixed into a
 *  superuser-harness spec" requirement by construction — there IS no
 *  superuser-harness portion of this spec to accidentally mix into. */
class PatchSetPreviewServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll
    with JsonProtocols with TempDirectorySupport with PatchSetPreviewServiceSupport {

  // ── 6.1: mixed patch set computes correct before/after, writes nothing ──

  "PatchSetPreviewService.preview" should {

    "compute correct before/after for a mixed patch set (panel update + panel delete + dashboard update) and write nothing (6.1)" in {
      val dashboard      = seedDashboard(userA, "Original dashboard")
      val panelToUpdate  = seedPanel(dashboard.id, userA, "Original title")
      val panelToDelete  = seedPanel(dashboard.id, userA, "Delete me")

      val edits = Vector(
        Edit(EditTarget("panel", Some(panelToUpdate.id.value)), "update",
          Some(UpdatePanelRequest(Some("Updated title"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("panel", Some(panelToDelete.id.value)), "delete",
          None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some("Renamed dashboard"), None, None)), None, None, None, None)
      )

      preview(edits, userA) match {
        case Right(response) =>
          response.edits should have size 3

          val panelUpdatePreview = response.edits(0)
          panelUpdatePreview.kind shouldBe "panel"
          panelUpdatePreview.op shouldBe "update"
          panelResponseNormalized(panelUpdatePreview.before.getOrElse(fail("expected before"))) shouldBe
            panelResponseNormalized(PanelResponse.fromDomain(panelToUpdate).toJson)
          panelUpdatePreview.after.getOrElse(fail("expected after")).convertTo[PanelResponse].title shouldBe "Updated title"

          val panelDeletePreview = response.edits(1)
          panelDeletePreview.op shouldBe "delete"
          panelDeletePreview.before shouldBe defined
          panelDeletePreview.after shouldBe None

          val dashboardUpdatePreview = response.edits(2)
          dashboardUpdatePreview.kind shouldBe "dashboard"
          dashboardUpdatePreview.after.getOrElse(fail("expected after")).convertTo[DashboardResponse].name shouldBe "Renamed dashboard"
        case Left(err) => fail(s"expected success, got $err")
      }

      // Nothing was ever written.
      await(panelRepo.findByIdInternal(panelToUpdate.id)).map(_.title) shouldBe Some("Original title")
      await(panelRepo.findByIdInternal(panelToDelete.id)) shouldBe defined
      await(dashboardRepo.findByIdInternal(dashboard.id)).map(_.name) shouldBe Some("Original dashboard")
    }

    "leave an update edit's after.meta.lastUpdated at prior's value, not a guessed write-time (design.md D3 timestamp exclusion)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Timestamp check")
      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "update",
        Some(UpdatePanelRequest(Some("Changed"), None, None, None)), None, None, None, None, None)

      preview(Vector(edit), userA) match {
        case Right(response) =>
          val before = response.edits.head.before.getOrElse(fail("expected before")).convertTo[PanelResponse]
          val after  = response.edits.head.after.getOrElse(fail("expected after")).convertTo[PanelResponse]
          after.title shouldBe "Changed"
          after.meta.lastUpdated shouldBe before.meta.lastUpdated
        case Left(err) => fail(s"expected success, got $err")
      }
    }


    // HEL-1638 D3/3.3: panel create and update run the same build/update checks apply runs, at resolve (preview and apply).
    "reject a panel create whose config panel.validateConfig rejects (divider weight 0), with apply's message (HEL-1638)" in {
      val dashboard = seedDashboard(userA)
      val createPatch = JsObject(
        "dashboardId" -> JsString(dashboard.id.value), "title" -> JsString("Bad divider"), "type" -> JsString("divider"),
        "config" -> JsObject("weight" -> JsNumber(0))
      )
      val edits = Vector(Edit(EditTarget("panel", None), "create", None, None, None, None, None, Some(createPatch)))
      preview(edits, userA).swap.toOption.map(_.message).getOrElse("") should include("divider weight must be positive")
      await(panelRepo.findAllByDashboardId(dashboard.id, Some(userA), Page(0, 10))).total shouldBe 0
    }

    "reject a panel create bound to an Output that does not exist (non-$ref), at preview (HEL-1638)" in {
      val dashboard = seedDashboard(userA)
      val createPatch = JsObject(
        "dashboardId" -> JsString(dashboard.id.value), "title" -> JsString("Unbound"), "type" -> JsString("output"),
        "config" -> JsObject("outputId" -> JsString(UUID.randomUUID().toString))
      )
      val edits = Vector(Edit(EditTarget("panel", None), "create", None, None, None, None, None, Some(createPatch)))
      preview(edits, userA).swap.toOption.map(_.message).getOrElse("") should (startWith("edit 0: ") and include("Output not found"))
    }

    "give a create edit's after the '(pending)' id sentinel, and a delete edit's after is None (6.2)" in {
      val dashboard = seedDashboard(userA)
      val panelToDelete = seedPanel(dashboard.id, userA)
      val createPatch = JsObject(
        "dashboardId" -> JsString(dashboard.id.value),
        "title"       -> JsString("New panel"),
        "type"        -> JsString("divider")
      )
      val edits = Vector(
        Edit(EditTarget("panel", None), "create", None, None, None, None, None, Some(createPatch)),
        Edit(EditTarget("panel", Some(panelToDelete.id.value)), "delete", None, None, None, None, None, None)
      )

      preview(edits, userA) match {
        case Right(response) =>
          response.edits(0).before shouldBe None
          response.edits(0).after.getOrElse(fail("expected after")).asJsObject.fields("id") shouldBe JsString("(pending)")
          response.edits(1).after shouldBe None
        case Left(err) => fail(s"expected success, got $err")
      }

      // Nothing created or deleted -- only the one pre-existing panel remains.
      await(panelRepo.findAllByDashboardId(dashboard.id, Some(userA), Page(0, 10))).total shouldBe 1
    }


    "reject an edit targeting a nonexistent resource, changing nothing, identically to apply (6.3a)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Untouched")

      val edits = Vector(
        Edit(EditTarget("panel", Some(panel.id.value)), "update",
          Some(UpdatePanelRequest(Some("Should never preview"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(UUID.randomUUID().toString)), "update",
          None, Some(UpdateDashboardRequest(Some("Nonexistent"), None, None)), None, None, None, None)
      )

      val previewResult = preview(edits, userA)
      val applyResult    = await(applyService.apply(PatchSet(None, edits), userA))

      previewResult match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                            => fail(s"expected NotFound, got $other")
      }
      applyResult match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                            => fail(s"expected apply's NotFound too, got $other")
      }
      await(panelRepo.findByIdInternal(panel.id)).map(_.title) shouldBe Some("Untouched")
    }

    "reject a dashboard-delete edit from an editor (non-owner) grantee, identically to apply (6.3b)" in {
      val dashboard = seedDashboard(userA)
      grantRole("dashboard", dashboard.id.value, userBId, "editor")

      val edit = Edit(EditTarget("dashboard", Some(dashboard.id.value)), "delete",
        None, None, None, None, None, None)

      preview(Vector(edit), userB) match {
        case Left(ServiceError.Forbidden(_)) => succeed
        case other                             => fail(s"expected Forbidden, got $other")
      }
      await(dashboardRepo.findByIdInternal(dashboard.id)) shouldBe defined
    }


    "reject a panel-update edit with a blank title, matching PATCH /api/panels/:id (6.4a)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA)
      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "update",
        Some(UpdatePanelRequest(Some("  "), None, None, None)), None, None, None, None, None)

      preview(Vector(edit), userA) match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("title must not be blank")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }

    // HEL-904: scatter/aggregation conflict check (6.4b) removed -- ChartPanel no longer exists.

    "reject a pipeline-rename edit with a blank name, matching PipelineService.updateName (6.4c)" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val pipeline        = seedPipeline(userA, sourceId, "My pipeline")
      val edit = Edit(EditTarget("pipeline", Some(pipeline.id)), "update",
        None, None, None, Some(UpdatePipelineRequest(name = "  ")), None, None)

      preview(Vector(edit), userA) match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("name must not be empty")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }






    "hint that pipeline output rows will be stale on a pipeline-update edit (6.5a)" in {
      val sourceId = seedDatasetSource(userA, "PipelineUpdateSrc")
      val pipeline        = seedPipeline(userA, sourceId, "Original name")
      val edit = Edit(EditTarget("pipeline", Some(pipeline.id)), "update",
        None, None, None, Some(UpdatePipelineRequest(name = "Renamed")), None, None)

      preview(Vector(edit), userA) match {
        case Right(response) => response.edits.head.impact should contain("Pipeline output rows will be stale until re-run.")
        case Left(err)         => fail(s"expected success, got $err")
      }
    }

    "hint stale rows + cascade on a pipeline-delete edit (6.5b)" in {
      val sourceId = seedDatasetSource(userA, "PipelineDeleteSrc")
      val pipeline        = seedPipeline(userA, sourceId, "To delete")
      val edit = Edit(EditTarget("pipeline", Some(pipeline.id)), "delete", None, None, None, None, None, None)

      preview(Vector(edit), userA) match {
        case Right(response) =>
          response.edits.head.impact should contain("Pipeline output rows will be stale until re-run.")
          response.edits.head.impact should contain("Cascades to this pipeline's steps and run history.")
        case Left(err) => fail(s"expected success, got $err")
      }
    }

    "hint that pipeline output rows will be stale on a pipelineStep update/delete edit (6.5c)" in {
      val sourceId = seedDatasetSource(userA, "StepSrc")
      val pipeline        = seedPipeline(userA, sourceId, "Step pipeline")
      val step = seedPipelineStep(PipelineId(pipeline.id), userA, "limit", JsObject("count" -> JsNumber(5)))

      val updateEdit = Edit(EditTarget("pipelineStep", Some(step.id)), "update",
        None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(JsObject("count" -> JsNumber(10))), None)), None)
      preview(Vector(updateEdit), userA) match {
        case Right(response) => response.edits.head.impact should contain("Pipeline output rows will be stale until re-run.")
        case Left(err)         => fail(s"expected success, got $err")
      }

      val deleteEdit = Edit(EditTarget("pipelineStep", Some(step.id)), "delete", None, None, None, None, None, None)
      preview(Vector(deleteEdit), userA) match {
        case Right(response) => response.edits.head.impact should contain("Pipeline output rows will be stale until re-run.")
        case Left(err)         => fail(s"expected success, got $err")
      }
    }
  }
}
