package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{ChartAxisLabel, ChartAxisLabels, ChartLegend, ChartTooltip}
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

/** HEL-1976: import rejections, the export/import round trip, dashboard update and the first panel appearance patch (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesImportRoundTripSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  "ApiRoutes" should {

    "reject import with invalid panel type" in {
      val payload = DashboardSnapshotPayload(
        version = DashboardSnapshotPayload.CurrentVersion,
        dashboard = DashboardSnapshotDashboardEntry(
          name = "Test",
          appearance = DashboardAppearancePayload(Some("transparent"), Some("transparent")),
          layout = DashboardLayoutPayload(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
        ),
        panels = Vector(
          DashboardSnapshotPanelEntry(
            snapshotId = "snap-1",
            id         = Some("snap-1"),
            title      = "Panel",
            `type`     = "unknown_type",
            appearance = PanelAppearancePayload(None, None, None, None),
            config     = JsObject.empty
          )
        )
      )
      Post("/api/dashboards/import", payload) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        // HEL-1924: the message keeps the valid list and no longer quotes the client's value.
        responseAs[ErrorResponse].message should include("Unknown panel type. Valid values")
        responseAs[ErrorResponse].message should not include "unknown_type"
      }
    }

    "reject import when layout references unknown snapshotId" in {
      val payload = DashboardSnapshotPayload(
        version = DashboardSnapshotPayload.CurrentVersion,
        dashboard = DashboardSnapshotDashboardEntry(
          name = "Test",
          appearance = DashboardAppearancePayload(Some("transparent"), Some("transparent")),
          layout = DashboardLayoutPayload(
            lg = Vector(DashboardLayoutItemPayload("nonexistent-id", 0, 0, 4, 4)),
            md = Vector.empty,
            sm = Vector.empty,
            xs = Vector.empty
          )
        ),
        panels = Vector.empty
      )
      Post("/api/dashboards/import", payload) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("nonexistent-id")
      }
    }

    // HEL-910 task 2.1 (design.md Decision 5, Gap A): `routes()` wires the real, production
    // `ApiRoutes` (real `outputRepo` from the required `dbContext`), so this assertion is not
    // vacuous per the task's own verification requirement.
    "reject import with an unresolvable outputId, creating nothing" in {
      cleanDb()
      val payload = DashboardSnapshotPayload(
        version = DashboardSnapshotPayload.CurrentVersion,
        dashboard = DashboardSnapshotDashboardEntry(
          name = "Output Import Test",
          appearance = DashboardAppearancePayload(Some("transparent"), Some("transparent")),
          layout = DashboardLayoutPayload(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
        ),
        panels = Vector(
          DashboardSnapshotPanelEntry(
            snapshotId = "snap-1",
            id         = Some("snap-1"),
            title      = "Panel",
            `type`     = "output",
            appearance = PanelAppearancePayload(None, None, None, None),
            config     = JsObject("outputId" -> JsString("no-such-output"))
          )
        )
      )
      Post("/api/dashboards/import", payload) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("no-such-output")
      }
      Get("/api/dashboards") ~> routes() ~> check {
        responseAs[DashboardsResponse].items.map(_.name) should not contain "Output Import Test"
      }
    }

    // HEL-910 final-gate CR3: AC2's first half ("export -> import round trip of a migrated
    // dashboard produces an identical dashboard — panels, layout, appearance — against the
    // same pipelines") had no automated coverage for the NEW-world case: an `output` panel
    // whose `config.outputId` must survive export and then satisfy this ticket's new
    // `validateImportPanels` `findByIdOwned` check. The only prior round-trip tests used
    // zero-panel or pre-remodel (divider) panels.
    "export -> import round trip of a dashboard with an Output-bound panel is identical (panels, layout, appearance)" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Output Round Trip"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      val dsId     = UUID.randomUUID().toString
      val pidId    = UUID.randomUUID().toString
      val outputId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $testUserId::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidId, 'pipe', $testUserId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidId, $pidId, $dsId, 0)""",
        sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
               VALUES ($outputId, $pidId, NULL, $testUserId::uuid, 'RT Output', 'table', '{}'::jsonb, '[]'::jsonb, 0, now(), now(), $pidId)"""
      )))

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Bound Panel"), Some("output"), Some(JsObject("outputId" -> JsString(outputId))))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      Patch(
        s"/api/dashboards/$dashboardId",
        UpdateDashboardRequest(
          name       = None,
          appearance = None,
          layout = Some(DashboardLayoutPatchPayload.full(DashboardLayoutPayload(
            lg = Vector(DashboardLayoutItemPayload(panelId, 1, 2, 5, 3)),
            md = Vector.empty,
            sm = Vector.empty,
            xs = Vector.empty
          )))
        )
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      var snapshot: DashboardSnapshotPayload = null
      Get(s"/api/dashboards/$dashboardId/export") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        snapshot = responseAs[DashboardSnapshotPayload]
        snapshot.panels should have size 1
        snapshot.panels.head.`type` shouldBe "output"
        snapshot.panels.head.config.asJsObject.fields("outputId") shouldBe JsString(outputId)
      }

      var importedDashboardId = ""
      var importedPanelId     = ""
      Post("/api/dashboards/import", snapshot) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val result = responseAs[DuplicateDashboardResponse]
        result.dashboard.id should not be dashboardId
        result.panels should have size 1
        importedDashboardId = result.dashboard.id
        importedPanelId     = result.panels.head.id
        // The importer must bind the same real Output — the `findByIdOwned` check this
        // ticket adds is what could reject a legitimate round trip if it were wrong.
        result.panels.head.config.asJsObject.fields("outputId") shouldBe JsString(outputId)
      }

      // Re-export the IMPORTED dashboard and compare, normalizing only the identifiers that
      // are legitimately supposed to differ (dashboard/panel ids) — everything else (panel
      // count, title, type, config/outputId, appearance, layout shape) must be identical.
      var reExported: DashboardSnapshotPayload = null
      Get(s"/api/dashboards/$importedDashboardId/export") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        reExported = responseAs[DashboardSnapshotPayload]
      }

      reExported.version shouldBe snapshot.version
      reExported.dashboard.name shouldBe snapshot.dashboard.name
      reExported.dashboard.appearance shouldBe snapshot.dashboard.appearance
      reExported.panels should have size 1
      val originalPanel  = snapshot.panels.head
      val roundTripPanel = reExported.panels.head
      roundTripPanel.title shouldBe originalPanel.title
      roundTripPanel.`type` shouldBe originalPanel.`type`
      roundTripPanel.appearance shouldBe originalPanel.appearance
      roundTripPanel.config shouldBe originalPanel.config
      reExported.dashboard.layout.lg.head.x shouldBe snapshot.dashboard.layout.lg.head.x
      reExported.dashboard.layout.lg.head.y shouldBe snapshot.dashboard.layout.lg.head.y
      reExported.dashboard.layout.lg.head.w shouldBe snapshot.dashboard.layout.lg.head.w
      reExported.dashboard.layout.lg.head.h shouldBe snapshot.dashboard.layout.lg.head.h
      reExported.dashboard.layout.lg.head.panelId shouldBe roundTripPanel.snapshotId
      importedPanelId should not be panelId
    }

    // HEL-624 task 5.8 — 5th enforcement site: import rejects a chart entry
    // combining `chartType: "scatter"` with a present `aggregation`, with
    // zero dashboard/panel rows created (DashboardServiceValidation.validatePanelEntries).
    // HEL-904 task 3.6/4.1/3.10a: `chart` is a retired PanelType value (5-
    // value collapse), and panel-level `aggregation` is retired outright —
    // the scatter+aggregation import-rejection test and its "valid chart
    // entry" regression-guard sibling are both deleted outright: chart
    // appearance/aggregation are now Output-owned concerns, not Panel ones,
    // and `type: "chart"` itself is no longer a decodable panel type.

    // ── Dashboard /update endpoint ────────────────────────────────────────────

    "dashboard update endpoint applies layout changes" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Update Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Metric"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      val updateReq = UpdateDashboardBatchRequest(
        fields = Vector("layout"),
        dashboard = UpdateDashboardRequest(
          name       = None,
          appearance = None,
          layout     = Some(DashboardLayoutPatchPayload.full(DashboardLayoutPayload(
            lg = Vector(DashboardLayoutItemPayload(panelId, 0, 0, 6, 4)),
            md = Vector.empty,
            sm = Vector.empty,
            xs = Vector.empty
          )))
        )
      )

      Patch(s"/api/dashboards/$dashboardId/update", updateReq) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[DashboardResponse]
        response.layout.lg should contain only DashboardLayoutItemResponse(panelId, 0, 0, 6, 4)
      }
    }

    "dashboard update endpoint returns 400 when no fields provided" in {
      cleanDb()
      var dashboardId = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Validation Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Patch(
        s"/api/dashboards/$dashboardId/update",
        UpdateDashboardBatchRequest(fields = Vector.empty, dashboard = UpdateDashboardRequest(None, None, None))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    // ── Panels updateBatch endpoint ───────────────────────────────────────────

    "panels updateBatch applies appearance updates to multiple panels" in {
      cleanDb()
      var dashboardId = ""
      var panelId1    = ""
      var panelId2    = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Panel Batch Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel 1"), None, None)) ~> routes() ~> check {
        panelId1 = responseAs[PanelResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel 2"), None, None)) ~> routes() ~> check {
        panelId2 = responseAs[PanelResponse].id
      }

      val batchReq = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(
          PanelBatchItem(panelId1, None, Some(PanelAppearancePayload(Some("#111111"), None, None, None).toJson), None, None),
          PanelBatchItem(panelId2, None, Some(PanelAppearancePayload(Some("#222222"), None, None, None).toJson), None, None)
        )
      )

      Post("/api/panels/updateBatch", batchReq) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[UpdatePanelsBatchResponse]
        response.panels should have size 2
        response.panels.map(_.appearance.background) should contain allOf ("#111111", "#222222")
      }
    }

    // HEL-904 task 3.6/4.1: `chart` is a retired PanelType value (5-value
    // collapse) — the whole HEL-305 creation-time chartType-validation block
    // (create/PATCH/updateBatch, 7 tests) is deleted outright: chart
    // appearance/chartType are now Output-owned concerns, not Panel ones.

    // ── HEL-362: appearance PATCH/updateBatch is a partial merge, not a replace ──

    "PATCH background only, without a chart key, preserves a chart panel's already-set chartType and every other chart sub-field (HEL-362 AC1)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Merge AC1 Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      // First PATCH: establish a non-default, fully-customized stored chart.
      val customChart = JsObject(
        "seriesColors" -> JsArray(JsString("#123123"), JsString("#456456")),
        "legend"       -> JsObject("show" -> JsBoolean(false), "position" -> JsString("left")),
        "tooltip"      -> JsObject("enabled" -> JsBoolean(false)),
        "axisLabels" -> JsObject(
          "x" -> JsObject("show" -> JsBoolean(false), "label" -> JsString("Custom X")),
          "y" -> JsObject("show" -> JsBoolean(false), "label" -> JsString("Custom Y"))
        ),
        "chartType" -> JsString("bar")
      )
      Patch(s"/api/panels/$panelId", UpdatePanelRequest(None, Some(JsObject("chart" -> customChart)), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PanelResponse].appearance.chart.flatMap(_.chartType) shouldBe Some("bar")
      }

      // Second PATCH: background only, no `chart` key at all.
      Patch(s"/api/panels/$panelId", UpdatePanelRequest(None, Some(JsObject("background" -> JsString("#0a0"))), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[PanelResponse]
        response.appearance.background shouldBe "#0a0"
        val chart = response.appearance.chart.get
        chart.chartType shouldBe Some("bar")
        chart.seriesColors shouldBe Vector("#123123", "#456456")
        chart.legend shouldBe Some(ChartLegend(show = false, position = "left"))
        chart.tooltip shouldBe ChartTooltip(enabled = false)
        chart.axisLabels shouldBe ChartAxisLabels(
          x = ChartAxisLabel(show = false, label = Some("Custom X")),
          y = ChartAxisLabel(show = false, label = Some("Custom Y"))
        )
      }
    }
  }
}
