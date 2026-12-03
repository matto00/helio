package com.helio.services.pipelines.draft

import com.helio.domain.model._
import com.helio.domain.steps.{FilterCondition, FilterConfig, FilterStep}
import com.helio.testsupport.DraftUndoRlsFixture
import spray.json._

/** HEL-1766 task 4.6: undoing a draft save restores a stored `neq` filter (the journaled prior definition is written
 *  back through `DraftSaveMode.Restore`, which must not re-judge it with the write-only filter check). */
class DraftFilterUndoSpec extends DraftUndoRlsFixture {

  private def operators(id: String): Vector[String] =
    await(pipelineStepRepo.findByIdInternal(PipelineStepId(id))).collect { case f: FilterStep => f.config.conditions.map(_.operator) }.getOrElse(Vector.empty)

  "undo of a draft save that changed a stored neq filter" should {
    "restore its neq configuration" in {
      val s = seedStandings(suffix = " hel1766 undo")
      val legacy = await(pipelineStepRepo.insertInternal(
        PipelineId(s.pipelineId), "filter", FilterConfig("AND", Vector(FilterCondition("wins", "neq", Some("1")))),
        explicitRootId = None, actingUserId = owner.id.value
      ))
      val (_, draft) = fingerprintAndDraft(s.pipelineId, owner)
      val fixedCfg = JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray(
        JsObject("field" -> JsString("wins"), "operator" -> JsString("!="), "value" -> JsString("1"))))
      val steps = draft.fields("steps").convertTo[Vector[JsObject]].map(st =>
        if (st.fields("id") == JsString(legacy.id.value)) JsObject(st.fields + ("config" -> fixedCfg)) else st)
      val appId = saveAs(s.pipelineId, JsObject(draft.fields + ("steps" -> JsArray(steps))), owner)
      operators(legacy.id.value) shouldBe Vector("!=")

      val undo = await(undoer.undo(PatchSetApplicationId(appId), owner)).fold(e => fail(s"undo refused: $e"), identity)
      undo.edits.head.status shouldBe "restored"
      operators(legacy.id.value) shouldBe Vector("neq")
    }
  }
}
