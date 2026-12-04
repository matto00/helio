package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.PagedResult
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.JdbcBackend
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-1976: dashboard duplicate, export and the first import tests (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesDuplicateExportImportSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  "ApiRoutes" should {

    "duplicate a dashboard and return 201 with copied name, appearance, and panels" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Operations"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("CPU Usage"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, Some(PanelAppearancePayload(Some("#0f172a"), Some("#f8fafc"), Some(0.5), None).toJson), None, None)
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      Post(s"/api/dashboards/$dashboardId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result = responseAs[DuplicateDashboardResponse]
        result.dashboard.id should not be dashboardId
        result.dashboard.name shouldBe "Operations (copy)"
        result.panels should have size 1
        val copiedPanel = result.panels.head
        copiedPanel.id should not be panelId
        copiedPanel.dashboardId shouldBe result.dashboard.id
        copiedPanel.title shouldBe "CPU Usage"
        copiedPanel.appearance.background shouldBe "#0f172a"
        copiedPanel.appearance.color shouldBe "#f8fafc"
        copiedPanel.appearance.transparency shouldBe 0.5
      }
    }

    "remap layout panel IDs when duplicating a dashboard" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Layout Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel A"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      Patch(
        s"/api/dashboards/$dashboardId",
        UpdateDashboardRequest(
          name       = None,
          appearance = None,
          layout     = Some(DashboardLayoutPatchPayload.full(DashboardLayoutPayload(
            lg = Vector(DashboardLayoutItemPayload(panelId, 0, 0, 4, 4)),
            md = Vector.empty,
            sm = Vector.empty,
            xs = Vector.empty
          )))
        )
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      Post(s"/api/dashboards/$dashboardId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result    = responseAs[DuplicateDashboardResponse]
        val newPanelId = result.panels.head.id
        result.dashboard.layout.lg should have size 1
        result.dashboard.layout.lg.head.panelId shouldBe newPanelId
        result.dashboard.layout.lg.head.panelId should not be panelId
      }
    }

    "duplicate a dashboard with no panels" in {
      cleanDb()
      var dashboardId = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Empty"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(s"/api/dashboards/$dashboardId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result = responseAs[DuplicateDashboardResponse]
        result.dashboard.name shouldBe "Empty (copy)"
        result.panels shouldBe empty
      }
    }

    "return 404 when duplicating a non-existent dashboard" in {
      Post("/api/dashboards/no-such-dashboard/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Dashboard not found")
      }
    }

    "leave the source dashboard unchanged after duplication" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Source"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("My Panel"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Post(s"/api/dashboards/$dashboardId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }

      Get(s"/api/dashboards/$dashboardId/panels") ~> routes() ~> check {
        val panels = responseAs[PagedResult[PanelResponse]].items
        panels should have size 1
        panels.head.id shouldBe panelId
        panels.head.title shouldBe "My Panel"
      }

      Get("/api/dashboards") ~> routes() ~> check {
        val dashboards = responseAs[PagedResult[DashboardResponse]].items
        val source     = dashboards.find(_.id == dashboardId).get
        source.name shouldBe "Source"
      }
    }

    // ── Export endpoint ────────────────────────────────────────────────────────

    "export a dashboard and return snapshot shape without IDs or meta" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Export Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("My Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      Patch(
        s"/api/dashboards/$dashboardId",
        UpdateDashboardRequest(
          name       = None,
          appearance = None,
          layout = Some(DashboardLayoutPatchPayload.full(DashboardLayoutPayload(
            lg = Vector(DashboardLayoutItemPayload(panelId, 0, 0, 4, 4)),
            md = Vector.empty,
            sm = Vector.empty,
            xs = Vector.empty
          )))
        )
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      Get(s"/api/dashboards/$dashboardId/export") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val snapshot = responseAs[DashboardSnapshotPayload]
        snapshot.version shouldBe DashboardSnapshotPayload.CurrentVersion
        snapshot.dashboard.name shouldBe "Export Test"
        snapshot.panels should have size 1
        val snapshotPanel = snapshot.panels.head
        snapshotPanel.snapshotId shouldBe panelId
        snapshotPanel.title shouldBe "My Panel"
        snapshotPanel.`type` shouldBe "divider"
        snapshot.dashboard.layout.lg.head.panelId shouldBe snapshotPanel.snapshotId
        // HEL-368: the additive `id` field equals both `snapshotId` and the panel's real id
        snapshotPanel.id shouldBe Some(panelId)
        snapshotPanel.id shouldBe Some(snapshotPanel.snapshotId)
      }
    }

    // HEL-368: an export captured before the `id` field existed (or any
    // hand-rolled snapshot omitting it) must still import successfully and
    // produce the same result as one that carries `id` — `id` is decode-
    // tolerant and ignored by the importer, which keys exclusively off
    // `snapshotId`.
    "import a snapshot whose panel entries omit the `id` field succeeds identically to one that includes it" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Legacy Export"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Legacy Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      var snapshot: DashboardSnapshotPayload = null
      Get(s"/api/dashboards/$dashboardId/export") ~> routes() ~> check {
        snapshot = responseAs[DashboardSnapshotPayload]
      }
      // Simulate a pre-existing exported file: strip `id` from every panel entry.
      val legacySnapshot = snapshot.copy(panels = snapshot.panels.map(_.copy(id = None)))

      Post("/api/dashboards/import", legacySnapshot) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result = responseAs[DuplicateDashboardResponse]
        result.dashboard.id should not be dashboardId
        result.dashboard.name shouldBe "Legacy Export"
        result.panels should have size 1
        val importedPanel = result.panels.head
        importedPanel.id should not be panelId
        importedPanel.title shouldBe "Legacy Panel"
      }
    }

    "export a dashboard with no panels returns empty panels array and empty layout" in {
      cleanDb()
      var dashboardId = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Empty Export"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Get(s"/api/dashboards/$dashboardId/export") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val snapshot = responseAs[DashboardSnapshotPayload]
        snapshot.panels shouldBe empty
        snapshot.dashboard.layout.lg shouldBe empty
        snapshot.dashboard.layout.md shouldBe empty
        snapshot.dashboard.layout.sm shouldBe empty
        snapshot.dashboard.layout.xs shouldBe empty
      }
    }

    "return 404 when exporting a non-existent dashboard" in {
      Get("/api/dashboards/no-such-id/export") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Dashboard not found")
      }
    }

    // ── Import endpoint ────────────────────────────────────────────────────────

    "import a snapshot and return 201 with new IDs, remapped layout, and DuplicateDashboardResponse" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Original"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("CPU"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      Patch(
        s"/api/dashboards/$dashboardId",
        UpdateDashboardRequest(
          name       = None,
          appearance = None,
          layout = Some(DashboardLayoutPatchPayload.full(DashboardLayoutPayload(
            lg = Vector(DashboardLayoutItemPayload(panelId, 0, 0, 4, 4)),
            md = Vector.empty,
            sm = Vector.empty,
            xs = Vector.empty
          )))
        )
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      var snapshot: DashboardSnapshotPayload = null
      Get(s"/api/dashboards/$dashboardId/export") ~> routes() ~> check {
        snapshot = responseAs[DashboardSnapshotPayload]
      }

      Post("/api/dashboards/import", snapshot) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result = responseAs[DuplicateDashboardResponse]
        result.dashboard.id should not be dashboardId
        result.dashboard.name shouldBe "Original"
        result.panels should have size 1
        val importedPanel = result.panels.head
        importedPanel.id should not be panelId
        importedPanel.dashboardId shouldBe result.dashboard.id
        importedPanel.title shouldBe "CPU"
        // layout should use the new panel ID (remapped from snapshotId)
        result.dashboard.layout.lg should have size 1
        result.dashboard.layout.lg.head.panelId shouldBe importedPanel.id
      }
    }

    // HEL-317: a timeline panel's config (timelineOptions.sort) must survive the
    // dashboard export→import round trip — exercises the
    // DashboardServiceValidation.validatePanelEntries / PanelType.fromString
    // import path (distinct from POST /api/panels/:id/duplicate).
    // HEL-904 task 3.6/4.1: `timeline` is a retired PanelType value (5-value
    // collapse) — "import a snapshot containing a timeline panel and
    // preserve its timelineOptions" is deleted outright; timeline sort is
    // now an Output-owned concern, not a Panel one.

    "import assigns new IDs on each import" in {
      cleanDb()
      var dashboardId = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Repeated Import"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      var snapshot: DashboardSnapshotPayload = null
      Get(s"/api/dashboards/$dashboardId/export") ~> routes() ~> check {
        snapshot = responseAs[DashboardSnapshotPayload]
      }

      var firstImportId  = ""
      var secondImportId = ""
      Post("/api/dashboards/import", snapshot) ~> routes() ~> check {
        firstImportId = responseAs[DuplicateDashboardResponse].dashboard.id
      }
      Post("/api/dashboards/import", snapshot) ~> routes() ~> check {
        secondImportId = responseAs[DuplicateDashboardResponse].dashboard.id
      }

      firstImportId should not be dashboardId
      secondImportId should not be dashboardId
      firstImportId should not be secondImportId
    }

    "reject import with missing version field" in {
      Post(
        "/api/dashboards/import",
        HttpEntity(
          ContentTypes.`application/json`,
          """{"dashboard":{"name":"X","appearance":{"background":"transparent","gridBackground":"transparent"},"layout":{"lg":[],"md":[],"sm":[],"xs":[]}},"panels":[]}"""
        )
      ) ~> Route.seal(routes()) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("version")
      }
    }

    "reject import with empty dashboard name" in {
      val payload = DashboardSnapshotPayload(
        version = DashboardSnapshotPayload.CurrentVersion,
        dashboard = DashboardSnapshotDashboardEntry(
          name = "",
          appearance = DashboardAppearancePayload(Some("transparent"), Some("transparent")),
          layout = DashboardLayoutPayload(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
        ),
        panels = Vector.empty
      )
      Post("/api/dashboards/import", payload) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("name")
      }
    }
  }
}
