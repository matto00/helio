package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.api.protocols.pipelines.UpdateOutputRequest
import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2176 D1a: the mid-apply rollback of an Output update writes the journaled prior config WHOLE, so a top-level key
 *  the apply added does not survive the rollback (the old arm shallow-merged the prior config over the live one). */
class PatchSetApplyOutputRollbackReplaceSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetApplyServiceSupport {

  "PatchSetApplyService rollback of an Output update" should {
    "leave the name and the stored config EQUAL to the prior when the apply added a key and a later edit fails" in {
      val sourceId  = seedDatasetSource(userA, "Rollback-replace source")
      val pipeline  = seedPipeline(userA, sourceId, "Rollback-replace pipeline")
      val output    = await(outputRepo.insertInternal(PipelineId(pipeline.id), None, userA.id, "Original", OutputKind.Markdown, explicitRootId = None, actor = userA))
      val dashboard = seedDashboard(userA, "Rollback-replace dashboard")
      val before    = await(outputRepo.findConfigById(output.id, userA)).getOrElse(fail("config missing"))

      val edits = Vector(
        Edit(EditTarget("output", Some(output.id.value)), "update",
          None, None, None, None, None, None, Some(UpdateOutputRequest(Some("Renamed"), Some(JsObject("content" -> JsString("Added")))))),
        // Fails at DashboardService.update's own validation, so the Output edit applied forward first.
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None, None)
      )

      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) shouldBe Some("rolledBack")
      await(outputRepo.findById(output.id, userA)).map(_.name) shouldBe Some("Original")
      await(outputRepo.findConfigById(output.id, userA)) shouldBe Some(before)
    }
  }
}
