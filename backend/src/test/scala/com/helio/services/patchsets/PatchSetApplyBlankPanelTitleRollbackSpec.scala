package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.api.JsonProtocols
import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.panels.UpdatePanelRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2134: rolling back an earlier update of a panel whose stored title is blank restores it as the default title
 *  instead of being refused by the PATCH "title must not be blank" rule. */
class PatchSetApplyBlankPanelTitleRollbackSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with TempDirectorySupport
    with PatchSetApplyServiceSupport {

  "PatchSetApplyService.apply" should {

    "roll back an earlier update of a stored-blank panel when a later edit fails" in {
      import slick.jdbc.PostgresProfile.api._
      val dashboard = seedDashboard(userA, "Original dashboard name")
      val panel     = seedPanel(dashboard.id, userA, "Placeholder")
      val panelId   = panel.id.value
      await(db.run(sqlu"UPDATE panels SET title = '' WHERE id = $panelId"))

      // The blank dashboard name passes pre-validation and fails in DashboardService.update: a forward-apply failure.
      val edits = Vector(
        Edit(EditTarget("panel", Some(panelId)), "update",
          Some(UpdatePanelRequest(Some("Changed title"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )

      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right with failure reported, got Left($err)")
      }
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) shouldBe Some("rolledBack")
      await(panelRepo.findByIdInternal(panel.id)).map(_.title) shouldBe Some("Untitled Panel")
    }
  }
}
