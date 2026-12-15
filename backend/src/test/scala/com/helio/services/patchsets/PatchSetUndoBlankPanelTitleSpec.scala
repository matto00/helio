package com.helio.services.patchsets

import com.helio.api.protocols.panels.UpdatePanelRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget}
import com.helio.domain.model._

/** HEL-2134: undoing a patch set that updated a panel whose stored title is blank restores it as the default title
 *  instead of being refused by the PATCH "title must not be blank" rule. */
class PatchSetUndoBlankPanelTitleSpec extends PatchSetUndoServiceFixture {

  "PatchSetUndoService.undo" should {

    "restore a stored-blank panel title as the default title instead of refusing the undo" in {
      import slick.jdbc.PostgresProfile.api._
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Placeholder")
      val panelId   = panel.id.value
      await(db.run(sqlu"UPDATE panels SET title = '' WHERE id = $panelId"))

      val edit = Edit(
        EditTarget("panel", Some(panelId)), "update",
        Some(UpdatePanelRequest(Some("Renamed"), None, None, None)), None, None, None, None, None
      )
      val applicationId = applySuccessfully(Vector(edit))
      await(panelRepo.findByIdInternal(panel.id)).map(_.title) shouldBe Some("Renamed")

      await(undoService.undo(PatchSetApplicationId(applicationId), userA)) match {
        case Right(r)  => r.edits.head.status shouldBe "restored"
        case Left(err) => fail(s"expected the undo to succeed, got $err")
      }
      await(panelRepo.findByIdInternal(panel.id)).map(_.title) shouldBe Some("Untitled Panel")
    }
  }
}
