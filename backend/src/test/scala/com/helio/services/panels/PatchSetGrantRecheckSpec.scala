package com.helio.services.panels

import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite.{PanelDelete, PanelPatch}
import com.helio.testsupport.DashboardGrantFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.BeforeAndAfterEach
import spray.json._

/** HEL-1889: patch-set apply, rollback and undo reach panels only through `PanelService`, so a grant revoked between an
 *  edit's admission and its write refuses that edit like the direct route. The outcomes are logged with `info` and copied
 *  to the change's `patchset-refusal-outcomes.txt`; the assertions pin only what must hold: no 5xx, no write by the refused edit. */
class PatchSetGrantRecheckSpec extends DashboardGrantFixture with BeforeAndAfterEach {

  override protected def afterEach(): Unit = { raceGuard.disarm(); super.afterEach() }

  private def titles(panels: Vector[String]): Vector[String] =
    queryStrings(s"SELECT title FROM panels WHERE id IN (${panels.map(p => s"'$p'").mkString(",")}) ORDER BY id")

  private def apply(edits: String) = send(HttpMethods.POST, "/api/patch-sets/apply", userB, Some(s"""{"edits":[$edits]}"""))

  "POST /api/patch-sets/apply with the grant revoked between an edit's admission and its write" should {
    "refuse a panel update and write nothing" in {
      val s = seedDash(); grantB(s, "editor")
      val before = stateOf(s)
      raceGuard.arm(PanelPatch)(revokeB(s))
      val (code, body) = apply(s"""{"target":{"kind":"panel","id":"${s.p1}"},"op":"update","patch":{"title":"renamed"}}""")
      info(s"update-only: status=$code body=$body")
      raceGuard.fired shouldBe true
      code.intValue should be < 500
      stateOf(s) shouldBe before
    }

    "refuse the second edit, compensate the first and report what the rollback could do" in {
      val s = seedDash(); grantB(s, "editor")
      raceGuard.arm(PanelPatch)(revokeB(s))
      val (code, body) = apply(
        s"""{"target":{"kind":"panel","id":"${s.p2}"},"op":"delete"},
           |{"target":{"kind":"panel","id":"${s.p1}"},"op":"update","patch":{"title":"renamed"}}""".stripMargin)
      info(s"delete+update: status=$code body=$body")
      info(s"panels left: ${queryStrings(s"SELECT id||'|'||title FROM panels WHERE dashboard_id='${s.dashboard}' ORDER BY id")}")
      raceGuard.fired shouldBe true
      code.intValue should be < 500
      titles(Vector(s.p1)) shouldBe Vector(s"t-${s.p1}")
    }
  }

  "POST /api/patch-sets/:id/undo with the grant revoked before the undo's panel delete" should {
    "refuse the delete and leave the created panel" in {
      val s = seedDash(); grantB(s, "editor")
      val (applyCode, applyBody) = apply("""{"target":{"kind":"panel"},"op":"create","patch":{"dashboardId":"""" + s.dashboard + """","title":"made","type":"text"}}""")
      info(s"create: status=$applyCode body=$applyBody")
      applyCode.intValue shouldBe 200
      val applicationId = applyBody.parseJson.asJsObject.fields("applicationId").convertTo[String]
      val countBefore = panelCount(s)
      raceGuard.arm(PanelDelete)(revokeB(s))
      val (code, body) = send(HttpMethods.POST, s"/api/patch-sets/$applicationId/undo", userB)
      info(s"undo: status=$code body=$body")
      raceGuard.fired shouldBe true
      code.intValue should be < 500
      panelCount(s) shouldBe countBefore
    }
  }
}
