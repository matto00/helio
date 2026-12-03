package com.helio.services.patchsets

import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.api.protocols.pipelines.UpdatePipelineStepRequest
import com.helio.domain.model._
import com.helio.domain.steps.FilterStep
import spray.json._

/** HEL-1766 task 4.6: restoring PREVIOUSLY STORED state is never refused by the filter write check. A stored `neq`
 *  filter (written before the rejection existed) must come back from patch-set undo (edited and deleted),
 *  and from a patch-set apply rollback, with its `neq` configuration, and the outcome must not be `unrecoverable`. */
class FilterConfigRestorePathsSpec extends PatchSetUndoServiceFixture with LegacyFilterSeed {

  private def fixture(name: String): (PipelineId, PipelineStep) = {
    val pipeline = seedPipeline(userA, seedDatasetSource(userA, s"$name source"), s"$name pipeline")
    val pid      = PipelineId(pipeline.id)
    (pid, seedLegacyFilter(pid, userA))
  }

  private val fixedConfig = JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray(
    JsObject("field" -> JsString("value"), "operator" -> JsString("!="), "value" -> JsString("1"))))

  private def updateEdit(id: String): Edit =
    Edit(EditTarget("pipelineStep", Some(id)), "update", None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(fixedConfig), None)), None)

  "patch-set undo" should {
    "restore an EDITED stored neq filter with its neq configuration, reported as restored" in {
      val (_, step) = fixture("undo-edit")
      val appId     = applySuccessfully(Vector(updateEdit(step.id.value)))
      storedFilterOperators(step.id.value) shouldBe Vector("!=")
      val undo = await(undoService.undo(PatchSetApplicationId(appId), userA)).fold(e => fail(s"undo refused: $e"), identity)
      undo.edits.head.status shouldBe "restored"
      storedFilterOperators(step.id.value) shouldBe Vector("neq")
    }

    "recreate a DELETED stored neq filter with its neq configuration, reported as recreated" in {
      val (_, step) = fixture("undo-delete")
      val appId     = applySuccessfully(Vector(Edit(EditTarget("pipelineStep", Some(step.id.value)), "delete", None, None, None, None, None, None)))
      val undo      = await(undoService.undo(PatchSetApplicationId(appId), userA)).fold(e => fail(s"undo refused: $e"), identity)
      undo.edits.head.status shouldBe "recreated"
      storedFilterOperators(undo.edits.head.newId.getOrElse(fail("no newId"))) shouldBe Vector("neq")
    }
  }

  "patch-set apply rollback" should {
    "put an edited stored neq filter back, not leave it unrecoverable" in {
      val (_, step) = fixture("rollback-edit")
      val dash      = seedDashboard(userA, "rollback-edit dashboard")
      val bad       = Edit(EditTarget("dashboard", Some(dash.id.value)), "update", None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      val response  = await(applyService.apply(PatchSet(None, Vector(updateEdit(step.id.value), bad)), userA)).fold(e => fail(s"$e"), identity)
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) should not be Some("unrecoverable")
      storedFilterOperators(step.id.value) shouldBe Vector("neq")
    }

    "re-create a deleted stored neq filter with its neq configuration, not leave it unrecoverable" in {
      val (pid, step) = fixture("rollback-delete")
      val dash        = seedDashboard(userA, "rollback-delete dashboard")
      val del         = Edit(EditTarget("pipelineStep", Some(step.id.value)), "delete", None, None, None, None, None, None)
      val bad         = Edit(EditTarget("dashboard", Some(dash.id.value)), "update", None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      val response    = await(applyService.apply(PatchSet(None, Vector(del, bad)), userA)).fold(e => fail(s"$e"), identity)
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) should not be Some("unrecoverable")
      val filters = await(pipelineStepRepo.listByPipelineInternal(pid)).collect { case f: FilterStep => f }
      filters.map(_.config.conditions.map(_.operator)) shouldBe Vector(Vector("neq"))
    }
  }
}
