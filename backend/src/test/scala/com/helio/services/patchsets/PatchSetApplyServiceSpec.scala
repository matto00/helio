package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.panels.UpdatePanelRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.services.dashboards.DashboardService
import com.helio.services.patchsets.PatchSetApplyService
import com.helio.services.sources.DataSourceService
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.Materializer
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import com.helio.domain.panels._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.util.UUID

/** Service-level coverage for `PatchSetApplyService.apply` (HEL-406,
 *  tasks.md 7.2-7.7, 7.9-7.11) — embedded-Postgres integration tests,
 *  mirroring `BoundPanelRoutesSpec`/`DashboardPanelAclSpec`'s fixture
 *  convention. Route-level cross-owner coverage (7.8) lives in
 *  `PatchSetRoutesSpec`. `ScalatestRouteTest` is mixed in solely for its
 *  implicit `ActorSystem`/`Materializer` (`DataSourceService` needs one) —
 *  mirrors `DataSourceServiceSpec`'s own identical reason, no routes are
 *  exercised here. */
class PatchSetApplyServiceSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetApplyServiceSupport {


  "PatchSetApplyService.apply" should {

    "apply a mixed patch set (panel update + panel delete + dashboard update) cleanly, each reported applied (7.2)" in {
      val dashboard      = seedDashboard(userA)
      val panelToUpdate  = seedPanel(dashboard.id, userA, "To update")
      val panelToDelete  = seedPanel(dashboard.id, userA, "To delete")

      val edits = Vector(
        Edit(EditTarget("panel", Some(panelToUpdate.id.value)), "update",
          Some(UpdatePanelRequest(Some("Updated title"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("panel", Some(panelToDelete.id.value)), "delete",
          None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some("Renamed dashboard"), None, None)), None, None, None, None)
      )

      val result = await(service.apply(PatchSet(None, edits), userA))
      result match {
        case Right(response) =>
          response.failure shouldBe None
          response.edits.map(_.status) shouldBe Vector("applied", "applied", "applied")
        case Left(err) => fail(s"expected success, got $err")
      }

      await(panelRepo.findByIdInternal(panelToUpdate.id)).map(_.title) shouldBe Some("Updated title")
      await(panelRepo.findByIdInternal(panelToDelete.id)) shouldBe None
      await(dashboardRepo.findByIdInternal(dashboard.id)).map(_.name) shouldBe Some("Renamed dashboard")
    }


    "roll back every already-applied edit on a mid-set failure (7.3)" in {
      val dashboard     = seedDashboard(userA, "Original dashboard name")
      val panelToUpdate = seedPanel(dashboard.id, userA, "Original title")
      val panelToDelete = seedPanel(dashboard.id, userA, "Delete me")

      // The dashboard-update's blank name passes THIS service's pre-validation
      // (which only checks patch presence + ACL, not value-level shape) but
      // fails at DashboardService.update's own real validation -- a genuine
      // forward-apply-only failure, not a pre-validation rejection.
      val edits = Vector(
        Edit(EditTarget("panel", Some(panelToUpdate.id.value)), "update",
          Some(UpdatePanelRequest(Some("Changed title"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("panel", Some(panelToDelete.id.value)), "delete",
          None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )

      val result = await(service.apply(PatchSet(None, edits), userA))
      val response = result match {
        case Right(r) => r
        case Left(err) => fail(s"expected Right with failure reported, got Left($err)")
      }
      response.failure shouldBe defined
      response.edits.map(_.status).toSet shouldBe Set("rolledBack", "recreated")

      await(panelRepo.findByIdInternal(panelToUpdate.id)).map(_.title) shouldBe Some("Original title")
      // deleted panel recreated under a NEW id, content restored
      val deleteOutcome = response.edits.find(_.index == 1).getOrElse(fail("missing panel-delete outcome"))
      deleteOutcome.status shouldBe "recreated"
      val newPanelId = deleteOutcome.newId.getOrElse(fail("expected newId"))
      newPanelId should not be panelToDelete.id.value
      await(panelRepo.findByIdInternal(panelToDelete.id)) shouldBe None
      await(panelRepo.findByIdInternal(PanelId(newPanelId))).map(_.title) shouldBe Some("Delete me")
      // dashboard unchanged (name never actually changed -- the failing edit was never applied)
      await(dashboardRepo.findByIdInternal(dashboard.id)).map(_.name) shouldBe Some("Original dashboard name")
    }

    "roll back a mid-set pipelineStep delete by recreating it under its original parentStepId, not the trunk-append default (evaluator-final-2, exercises PatchSetApplyRollback directly)" in {
      // GUARD, not a regression proof (evaluator-final round-2 non-blocking note): this test's
      // production code path (PatchSetApplyRollback.pipelineStepCreateRequestFromPrior) was
      // ALREADY correct before this cycle -- `git show d36bb991^:` on this file confirms it
      // predates the fix commit unchanged. The genuine regression this cycle fixed was
      // PatchSetUndoInverse.pipelineStepCreateRequestFromResponse (the HEL-766 test below in
      // PatchSetUndoLaneSpec, a DIFFERENT code path -- a POST-application undo call, not a
      // mid-apply rollback). This test exists to cover PatchSetApplyRollback's own
      // inverse-builder directly, fired mid-`apply` when a LATER edit in the same batch fails
      // and an already-applied pipelineStep delete must be compensated within the same request
      // -- it is mutation-failable (verified: forcing parentStepId = None here fails this test),
      // which is the right bar for a guard, but it was never red for a real defect.
      val dashboard = seedDashboard(userA, "Rollback-pipelineStep dashboard")
      val sourceId  = seedDatasetSource(userA, "Rollback-pipelineStep source")
      val pipeline  = seedPipeline(userA, sourceId, "Rollback-pipelineStep pipeline")
      val rootStep  = seedPipelineStep(PipelineId(pipeline.id), userA, "rename", JsObject("renames" -> JsObject("a" -> JsString("b"))))
      // A second trunk step, so rootStep is NOT the trunk-last step -- the load-bearing part of
      // the fixture, same reasoning as the sibling undo-path test: addStep's own default
      // (parentStepId absent -> splice onto the CURRENT trunk-last step) would otherwise
      // coincidentally match the real branch point and the assertion couldn't distinguish the
      // fix from its absence.
      val trunkTail = seedPipelineStep(
        PipelineId(pipeline.id), userA, "rename", JsObject("renames" -> JsObject("c" -> JsString("d"))),
        parentStepId = Some(rootStep.id)
      )
      val branchedStep = seedPipelineStep(
        PipelineId(pipeline.id), userA, "rename", JsObject("renames" -> JsObject("old" -> JsString("new"))),
        parentStepId = Some(rootStep.id)
      )

      val edits = Vector(
        Edit(EditTarget("pipelineStep", Some(branchedStep.id)), "delete", None, None, None, None, None, None),
        // Same real-forward-apply-time-failure device as the panel/dashboard rollback test above
        // (7.3): a blank dashboard name passes this service's own pre-validation but fails at
        // DashboardService.update's real validation, forcing a genuine rollback, not a
        // pre-validation short-circuit.
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update", None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )

      val result = await(service.apply(PatchSet(None, edits), userA))
      val response = result match {
        case Right(r)   => r
        case Left(err)  => fail(s"expected Right with failure reported, got Left($err)")
      }
      response.failure shouldBe defined
      val stepOutcome = response.edits.find(_.index == 0).getOrElse(fail("missing pipelineStep-delete outcome"))
      stepOutcome.status shouldBe "recreated"
      val recreatedId = stepOutcome.newId.getOrElse(fail("expected newId"))

      val recreated = await(pipelineStepRepo.findByIdInternal(PipelineStepId(recreatedId))).getOrElse(fail("recreated step missing"))
      recreated.parentStepId shouldBe Some(PipelineStepId(rootStep.id))
      recreated.parentStepId should not be Some(PipelineStepId(trunkTail.id))
    }

    // skeptic-final-1.md CR1 regression: a rolled-back panel-update must
    // actually CLEAR an Option config field the forward edit had SET, not
    // just leave it at whatever the forward edit wrote. `encodeConfig`
    // omits a None-valued Option field entirely (plain jsonFormatN), and
    // Patch.decode treats an absent key as "leave the current value
    // unchanged" -- so a naive inverse built from the bare encoded config
    // would silently fail to restore an unset->set transition, even though
    // `status` still reports "rolledBack".
    "genuinely clear a config Option field that transitioned None->Some, when the update rolling it back is itself rolled back (skeptic-final-1.md CR1)" in {
      // HEL-904: rewired from the retired MetricPanel's `aggregation` field
      // onto DividerPanel's `weight` -- same D5 None->Some->rollback contract,
      // a still-live optional-field kind.
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Weighted divider panel")
      await(panelRepo.findByIdInternal(panel.id)).collect { case dp: DividerPanel => dp.config.weight } shouldBe Some(None)

      val setWeight = JsObject("weight" -> JsNumber(3))
      val edits = Vector(
        Edit(EditTarget("panel", Some(panel.id.value)), "update",
          Some(UpdatePanelRequest(None, None, None, Some(setWeight))), None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )

      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right with failure reported, got Left($err)")
      }
      response.failure shouldBe defined
      val panelOutcome = response.edits.find(_.index == 0).getOrElse(fail("missing panel-update outcome"))
      panelOutcome.status shouldBe "rolledBack"

      // The actual assertion this regression test exists for: not just
      // `status == "rolledBack"`, but the DB row's weight is genuinely back
      // to unset -- not left at the forward edit's Some(...) value.
      await(panelRepo.findByIdInternal(panel.id)).collect { case dp: DividerPanel => dp.config.weight } shouldBe Some(None)
    }


    "reject an edit targeting a nonexistent resource pre-apply, changing nothing (7.4a)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Untouched")

      val edits = Vector(
        Edit(EditTarget("panel", Some(panel.id.value)), "update",
          Some(UpdatePanelRequest(Some("Should never apply"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(UUID.randomUUID().toString)), "update",
          None, Some(UpdateDashboardRequest(Some("Nonexistent"), None, None)), None, None, None, None)
      )
      val result = await(service.apply(PatchSet(None, edits), userA))
      result match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                          => fail(s"expected NotFound, got $other")
      }
      await(panelRepo.findByIdInternal(panel.id)).map(_.title) shouldBe Some("Untouched")
    }

    "accept an editor grantee's panel-update edit, matching what PATCH /api/panels/:id would accept (7.4b)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Editable")
      grantRole("dashboard", dashboard.id.value, userBId, "editor")

      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "update",
        Some(UpdatePanelRequest(Some("Edited by grantee"), None, None, None)), None, None, None, None, None)
      val result = await(service.apply(PatchSet(None, Vector(edit)), userB))
      result match {
        case Right(response) => response.edits.head.status shouldBe "applied"
        case Left(err)        => fail(s"expected an editor grantee's update to be accepted, got $err")
      }
      await(panelRepo.findByIdInternal(panel.id)).map(_.title) shouldBe Some("Edited by grantee")
    }

    "reject a dashboard-delete edit from an editor (non-owner) grantee -- distinct from the update case (7.4c)" in {
      val dashboard = seedDashboard(userA)
      grantRole("dashboard", dashboard.id.value, userBId, "editor")

      val edit = Edit(EditTarget("dashboard", Some(dashboard.id.value)), "delete",
        None, None, None, None, None, None)
      val result = await(service.apply(PatchSet(None, Vector(edit)), userB))
      result match {
        case Left(ServiceError.Forbidden(_)) => succeed
        case other                            => fail(s"expected Forbidden, got $other")
      }
      await(dashboardRepo.findByIdInternal(dashboard.id)) shouldBe defined
    }


    "reject a create edit targeting dataType pre-apply with a clear message (7.5)" in {
      val dataTypeCreate = Edit(EditTarget("dataType", None), "create", None, None, None, None, None, Some(JsObject()))
      await(service.apply(PatchSet(None, Vector(dataTypeCreate)), userA)) match {
        case Left(ServiceError.BadRequest(msg)) => msg.toLowerCase should include("datatype")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }

    // HEL-1073 design.md Decision 5: a dataSource create edit must accept BOTH the canonical
    // "dataset" type and the legacy "static" wire alias -- the latter matters because a patch-set
    // proposed/stored before this ticket shipped may still carry "static" when it is applied.
    def dataSourceCreatePatch(name: String, kindLiteral: String): JsObject = JsObject(
      "name"    -> JsString(name),
      "type"    -> JsString(kindLiteral),
      "columns" -> JsArray(JsObject("name" -> JsString("value"), "type" -> JsString("integer"))),
      "rows"    -> JsArray(JsArray(JsNumber(1)))
    )

    "applies a dataSource create edit whose patch carries the canonical type 'dataset'" in {
      val edit = Edit(EditTarget("dataSource", None), "create", None, None, None, None, None,
        Some(dataSourceCreatePatch("Dataset-typed Create", "dataset")))
      val response = await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(r) => r
        case Left(e)  => fail(s"expected success, got $e")
      }
      response.edits.head.status shouldBe "applied"
      val newId = response.edits.head.newId.getOrElse(fail("expected a newId"))
      await(dataSourceRepo.findByIdOwned(DataSourceId(newId), userA)).map(_.kind) shouldBe Some("dataset")
    }

    "applies a dataSource create edit whose patch still carries the legacy 'static' type (HEL-1073 alias backward-compat)" in {
      val edit = Edit(EditTarget("dataSource", None), "create", None, None, None, None, None,
        Some(dataSourceCreatePatch("Static-typed Create", "static")))
      val response = await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(r) => r
        case Left(e)  => fail(s"expected success (the 'static' literal must still be accepted), got $e")
      }
      response.edits.head.status shouldBe "applied"
      val newId = response.edits.head.newId.getOrElse(fail("expected a newId"))
      // The row is stored as "dataset" regardless of which wire literal the request carried --
      // `domainToRow` always writes the canonical value (HEL-1074 Decision 6).
      await(dataSourceRepo.findByIdOwned(DataSourceId(newId), userA)).map(_.kind) shouldBe Some("dataset")
    }

    "rejects a dataSource create edit whose patch carries a type unrelated to dataset/static" in {
      val edit = Edit(EditTarget("dataSource", None), "create", None, None, None, None, None,
        Some(dataSourceCreatePatch("Bad Type Create", "csv")))
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("dataset")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }

    // HEL-914 task 5.1/D3: `output` still has no create op -- the parent-id gap this change
    // closes for `pipelineStep` is not exercised for `output` (patch-set-apply spec, "A create
    // edit targeting output is rejected").
    "reject a create edit targeting output pre-apply with a clear message" in {
      val outputCreate = Edit(EditTarget("output", None), "create", None, None, None, None, None, Some(JsObject()))
      await(service.apply(PatchSet(None, Vector(outputCreate)), userA)) match {
        case Left(ServiceError.BadRequest(msg)) => msg.toLowerCase should include("output")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }

  }
}
