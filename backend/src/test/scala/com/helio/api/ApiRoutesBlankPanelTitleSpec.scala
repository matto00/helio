package com.helio.api

import org.apache.pekko.http.scaladsl.model.StatusCodes
import com.helio.domain.model.PagedResult
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2134: panel titles under the create rule (trim, blank becomes "Untitled Panel") on the paths that used to store or
 *  derive a blank one: dashboard import and panel duplicate. Shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesBlankPanelTitleSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with ApiRoutesSupport {

  private def snapshotWithTitles(titles: Vector[String]): DashboardSnapshotPayload =
    DashboardSnapshotPayload(
      version = DashboardSnapshotPayload.CurrentVersion,
      dashboard = DashboardSnapshotDashboardEntry(
        name = "Blank titles",
        appearance = DashboardAppearancePayload(Some("transparent"), Some("transparent")),
        layout = DashboardLayoutPayload(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
      ),
      panels = titles.zipWithIndex.map { case (title, i) =>
        DashboardSnapshotPanelEntry(
          snapshotId = s"snap-$i",
          id         = Some(s"snap-$i"),
          title      = title,
          `type`     = "divider",
          appearance = PanelAppearancePayload(None, None, None, None),
          config     = JsObject.empty
        )
      }
    )

  /** Stores `title` verbatim, bypassing the API rules, the way an earlier import left a blank title behind. */
  private def storeTitle(panelId: String, title: String): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"UPDATE panels SET title = $title WHERE id = $panelId"))
  }

  private def createPanel(dashboardId: String, title: String): String = {
    var panelId = ""
    Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some(title), Some("divider"), None)) ~> routes() ~> check {
      status shouldBe StatusCodes.Created
      panelId = responseAs[PanelResponse].id
    }
    panelId
  }

  private def createDashboard(): String = {
    var dashboardId = ""
    Post("/api/dashboards", CreateDashboardRequest(Some("Blank titles"))) ~> routes() ~> check {
      dashboardId = responseAs[DashboardResponse].id
    }
    dashboardId
  }

  "POST /api/dashboards/import" should {

    "store panel titles under the create rule: trimmed, and a blank title becomes the default" in {
      cleanDb()
      val snapshot = snapshotWithTitles(Vector("", "   ", "  Revenue  "))

      var importedDashboardId = ""
      Post("/api/dashboards/import", snapshot) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result = responseAs[DuplicateDashboardResponse]
        importedDashboardId = result.dashboard.id
        result.panels.map(_.title).toSet shouldBe Set("Untitled Panel", "Revenue")
        result.panels.map(_.title).sorted shouldBe Vector("Revenue", "Untitled Panel", "Untitled Panel")
      }

      Get(s"/api/dashboards/$importedDashboardId/panels") ~> routes() ~> check {
        responseAs[PagedResult[PanelResponse]].items.map(_.title).sorted shouldBe Vector("Revenue", "Untitled Panel", "Untitled Panel")
      }
    }
  }

  "POST /api/panels/:id/duplicate" should {

    "name the copy of a stored-blank panel from the default title" in {
      cleanDb()
      val dashboardId = createDashboard()
      val panelId     = createPanel(dashboardId, "Placeholder")
      storeTitle(panelId, "")

      Post(s"/api/panels/$panelId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PanelResponse].title shouldBe "Untitled Panel (copy)"
      }
    }

    "name the copy of a stored ' (copy)' panel from the default title (strip the suffix before normalizing)" in {
      cleanDb()
      val dashboardId = createDashboard()
      val panelId     = createPanel(dashboardId, "Placeholder")
      storeTitle(panelId, " (copy)")

      Post(s"/api/panels/$panelId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PanelResponse].title shouldBe "Untitled Panel (copy)"
      }
    }
  }
}
