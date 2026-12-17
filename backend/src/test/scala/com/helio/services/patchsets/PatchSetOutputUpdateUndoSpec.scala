package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.UpdateOutputRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2176: undoing an applied patch set that edits an Output. An `update` restores the Output's previous name and
 *  stored config whole (a key the apply added is removed again); an edited-since or removed-since Output refuses
 *  as a 409; a `delete` is structurally unrecoverable and never reaches the developer-facing "no undo path" text. */
class PatchSetOutputUpdateUndoSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetApplyServiceSupport {

  private var undo: PatchSetUndoService = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    undo = new PatchSetUndoService(
      panelService, dashboardService, dataSourceService, pipelineService,
      panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
      applicationRepo, outputRepo = outputRepo, outputService = outputService
    )
  }

  private def newMarkdownOutput(name: String): Output = {
    val sourceId = seedDatasetSource(userA, s"$name source")
    val pipeline = seedPipeline(userA, sourceId, s"$name pipeline")
    await(outputRepo.insertInternal(PipelineId(pipeline.id), None, userA.id, name, OutputKind.Markdown, explicitRootId = None, actor = userA))
  }

  private def updateEdit(output: Output, name: Option[String], config: Option[JsObject]): Edit =
    Edit(EditTarget("output", Some(output.id.value)), "update", None, None, None, None, None, None, Some(UpdateOutputRequest(name, config)))

  private def applied(edit: Edit): String =
    await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
      case Right(r) if r.applicationId.isDefined && r.failure.isEmpty => r.applicationId.get
      case other                                                      => fail(s"expected a journaled apply, got $other")
    }

  private def undoResult(applicationId: String) = await(undo.undo(PatchSetApplicationId(applicationId), userA))

  private def conflictOf(applicationId: String): String =
    undoResult(applicationId) match {
      case Left(ServiceError.Conflict(msg)) =>
        msg should not include "target.kind"
        msg should not include "no undo path"
        msg
      case other                            => fail(s"expected a Conflict, got $other")
    }

  "undoing an applied Output update" should {

    "restore the previous name and the stored config EQUAL to the prior, removing a key the apply added" in {
      val output = newMarkdownOutput("Old note")
      val before = await(outputRepo.findConfigById(output.id, userA)).getOrElse(fail("config missing"))
      val id     = applied(updateEdit(output, Some("New note"), Some(JsObject("content" -> JsString("Hello")))))
      await(outputRepo.findConfigById(output.id, userA)).map(_.fields.keySet) shouldBe Some(before.fields.keySet + "content")

      val response = undoResult(id) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected the undo to restore, got $err")
      }
      response.edits.map(_.status) shouldBe Vector("restored")
      await(outputRepo.findById(output.id, userA)).map(_.name) shouldBe Some("Old note")
      await(outputRepo.findConfigById(output.id, userA)) shouldBe Some(before)
    }

    "refuse as a conflict, restoring nothing, when the Output was renamed since the apply" in {
      val output = newMarkdownOutput("Orig")
      val id     = applied(updateEdit(output, Some("Applied name"), None))
      await(outputService.update(output.id, UpdateOutputRequest(Some("Someone else"), None), userA)).isRight shouldBe true

      conflictOf(id) should include("output")
      await(outputRepo.findById(output.id, userA)).map(_.name) shouldBe Some("Someone else")
    }

    "refuse as a conflict, restoring nothing, when the Output's config was edited since the apply" in {
      val output = newMarkdownOutput("Cfg")
      val id     = applied(updateEdit(output, None, Some(JsObject("content" -> JsString("Applied")))))
      await(outputService.update(output.id, UpdateOutputRequest(None, Some(JsObject("content" -> JsString("Later")))), userA)).isRight shouldBe true

      conflictOf(id) should include("output")
      await(outputRepo.findConfigById(output.id, userA)).flatMap(_.fields.get("content")) shouldBe Some(JsString("Later"))
    }

    "refuse as a conflict when the Output was removed since the apply" in {
      val output = newMarkdownOutput("Gone")
      val id     = applied(updateEdit(output, Some("Applied name"), None))
      await(outputService.delete(output.id, userA)).isRight shouldBe true

      conflictOf(id) should include("no longer exists")
    }
  }

  "OutputService.restorePrior" should {
    "answer NotFound and write nothing for a caller who is not the owner" in {
      val output = newMarkdownOutput("Guarded")
      val result = await(outputService.restorePrior(output.id, "Hijacked", JsObject("content" -> JsString("x")), userB))
      result shouldBe Left(ServiceError.NotFound("Output not found"))
      await(outputRepo.findById(output.id, userA)).map(_.name) shouldBe Some("Guarded")
      await(outputRepo.findConfigById(output.id, userA)).flatMap(_.fields.get("content")) shouldBe None
    }
  }

  "undoing an applied Output delete" should {
    "refuse as a conflict, restoring nothing, with plain text that never names target.kind" in {
      val output = newMarkdownOutput("To delete")
      val id = applied(Edit(EditTarget("output", Some(output.id.value)), "delete", None, None, None, None, None, None, None))
      await(outputRepo.findByIdInternal(output.id)) shouldBe None

      val message = conflictOf(id)
      message should not include "target.kind"
      message should not include "no undo path"
      await(outputRepo.findByIdInternal(output.id)) shouldBe None
    }
  }
}
