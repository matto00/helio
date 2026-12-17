package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{ChartLegend, ChartTooltip}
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

/** HEL-1976: panel appearance and chart patches and updateBatch (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesAppearancePatchSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  "ApiRoutes" should {

    "PATCH a partial chart object ({chartType}) returns 200 (not 400) and changes only chartType (HEL-362 AC2)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Merge AC2 Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      val fullChart = JsObject(
        "seriesColors" -> JsArray(JsString("#654321")),
        "legend"       -> JsObject("show" -> JsBoolean(true), "position" -> JsString("right")),
        "tooltip"      -> JsObject("enabled" -> JsBoolean(true)),
        "axisLabels" -> JsObject(
          "x" -> JsObject("show" -> JsBoolean(true), "label" -> JsString("X!")),
          "y" -> JsObject("show" -> JsBoolean(true), "label" -> JsString("Y!"))
        ),
        "chartType" -> JsString("line")
      )
      Patch(s"/api/panels/$panelId", UpdatePanelRequest(None, Some(JsObject("chart" -> fullChart)), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, Some(JsObject("chart" -> JsObject("chartType" -> JsString("bar")))), None, None)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val chart = responseAs[PanelResponse].appearance.chart.get
        chart.chartType shouldBe Some("bar")
        chart.seriesColors shouldBe Vector("#654321")
        chart.legend shouldBe Some(ChartLegend(show = true, position = "right"))
        chart.tooltip shouldBe ChartTooltip(enabled = true)
      }
    }

    "two sequential PATCHes (chart.chartType, then background) each preserve the other's change (HEL-362 AC3)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Merge AC3 Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, Some(JsObject("chart" -> JsObject("chartType" -> JsString("bar")))), None, None)
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, Some(JsObject("background" -> JsString("#123456"))), None, None)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[PanelResponse]
        response.appearance.background shouldBe "#123456"
        response.appearance.chart.flatMap(_.chartType) shouldBe Some("bar")
      }
    }

    "PATCH with an explicit null resets that field to PanelAppearance.Default (HEL-362)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Merge Null Reset Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, Some(JsObject("background" -> JsString("#0a0"))), None, None)
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, Some(JsObject("background" -> JsNull)), None, None)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PanelResponse].appearance.background shouldBe "transparent"
      }
    }

    "a top-level {\"appearance\": null} PATCH is a no-op — stored appearance unchanged, not wiped to Default (HEL-362 5.7a)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Merge Top-Level Null Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      // Establish a distinctive, non-default stored appearance first.
      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(
          None,
          Some(JsObject("background" -> JsString("#0a0"), "chart" -> JsObject("chartType" -> JsString("bar")))),
          None,
          None
        )
      ) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      // A top-level `appearance: null` (present-but-null, not omitted) must be a
      // no-op — NOT a wipe back to `PanelAppearance.Default`.
      Patch(s"/api/panels/$panelId", UpdatePanelRequest(None, Some(JsNull), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[PanelResponse]
        response.appearance.background shouldBe "#0a0"
        response.appearance.chart.flatMap(_.chartType) shouldBe Some("bar")
      }
    }

    "batch appearance update with a top-level null appearance is a no-op, not a wipe (HEL-362 5.7a)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Batch Merge Top-Level Null Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      val establish = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(PanelBatchItem(panelId, None, Some(JsObject("background" -> JsString("#654321"))), None, None))
      )
      Post("/api/panels/updateBatch", establish) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      val nullAppearance = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(PanelBatchItem(panelId, None, Some(JsNull), None, None))
      )
      Post("/api/panels/updateBatch", nullAppearance) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[UpdatePanelsBatchResponse].panels.head.appearance.background shouldBe "#654321"
      }
    }

    "batch appearance update preserves an omitted field (HEL-362)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Batch Merge Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      val setColor = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(PanelBatchItem(panelId, None, Some(JsObject("color" -> JsString("#ffffff"))), None, None))
      )
      Post("/api/panels/updateBatch", setColor) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      val setBackgroundOnly = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(PanelBatchItem(panelId, None, Some(JsObject("background" -> JsString("#000000"))), None, None))
      )
      Post("/api/panels/updateBatch", setBackgroundOnly) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panel = responseAs[UpdatePanelsBatchResponse].panels.head
        panel.appearance.background shouldBe "#000000"
        panel.appearance.color shouldBe "#ffffff"
      }
    }

    "batch appearance update accepts a partial chart payload (HEL-362)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Batch Merge Chart Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      val fullChart = JsObject(
        "seriesColors" -> JsArray(JsString("#010101")),
        "legend"       -> JsObject("show" -> JsBoolean(true), "position" -> JsString("bottom")),
        "tooltip"      -> JsObject("enabled" -> JsBoolean(true)),
        "axisLabels" -> JsObject(
          "x" -> JsObject("show" -> JsBoolean(true), "label" -> JsString("X")),
          "y" -> JsObject("show" -> JsBoolean(true), "label" -> JsString("Y"))
        ),
        "chartType" -> JsString("line")
      )
      val establish = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(PanelBatchItem(panelId, None, Some(JsObject("chart" -> fullChart)), None, None))
      )
      Post("/api/panels/updateBatch", establish) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      val partialChart = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(
          PanelBatchItem(panelId, None, Some(JsObject("chart" -> JsObject("chartType" -> JsString("scatter")))), None, None)
        )
      )
      Post("/api/panels/updateBatch", partialChart) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val chart = responseAs[UpdatePanelsBatchResponse].panels.head.appearance.chart.get
        chart.chartType shouldBe Some("scatter")
        chart.legend shouldBe Some(ChartLegend(show = true, position = "bottom"))
      }
    }

    // HEL-1615 GUARD (not a red test: the probe found the server already merges). A batch item shaped like the panel
    // detail modal's save -- title plus appearance WITHOUT `chart` -- keeps a stored chart, and a stored non-whole-percent
    // transparency survives when the item omits it. Mutation that turns it red: make `PanelAppearance.applyPatchJson`
    // replace instead of merge (drop the stored `chart` / default the omitted `transparency`).
    "updateBatch with a title and a chart-less appearance keeps the stored chart and an omitted transparency (HEL-1615 guard)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Modal Save Guard"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      val storedChart = JsObject(
        "seriesColors" -> JsArray(JsString("#010101")),
        "legend"       -> JsObject("show" -> JsBoolean(true), "position" -> JsString("bottom")),
        "tooltip"      -> JsObject("enabled" -> JsBoolean(true)),
        "axisLabels" -> JsObject(
          "x" -> JsObject("show" -> JsBoolean(true), "label" -> JsString("X")),
          "y" -> JsObject("show" -> JsBoolean(true), "label" -> JsString("Y"))
        ),
        "chartType" -> JsString("pie")
      )
      val establish = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(
          PanelBatchItem(
            panelId,
            None,
            Some(
              JsObject(
                "chart"        -> storedChart,
                "background"   -> JsString("#112233"),
                "color"        -> JsString("#aabbcc"),
                "transparency" -> JsNumber(0.555)
              )
            ),
            None,
            None
          )
        )
      )
      Post("/api/panels/updateBatch", establish) ~> routes() ~> check { status shouldBe StatusCodes.OK }

      val modalSave = UpdatePanelsBatchRequest(
        fields = Vector("title", "appearance"),
        panels = Vector(
          PanelBatchItem(panelId, Some("Renamed"), Some(JsObject("background" -> JsString("#445566"))), None, None)
        )
      )
      Post("/api/panels/updateBatch", modalSave) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panel = responseAs[UpdatePanelsBatchResponse].panels.head
        panel.title shouldBe "Renamed"
        panel.appearance.background shouldBe "#445566"
        panel.appearance.color shouldBe "#aabbcc"
        panel.appearance.transparency shouldBe 0.555
        panel.appearance.chart.flatMap(_.chartType) shouldBe Some("pie")
        panel.appearance.chart.get.legend shouldBe Some(ChartLegend(show = true, position = "bottom"))
      }
    }

    "PATCH /api/panels/:id stores heatmap and histogram chart types and rejects an unknown one (HEL-1311)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("New Chart Types"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Panel"), Some("divider"), None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      def patchChartType(t: String) =
        Patch(s"/api/panels/$panelId", UpdatePanelRequest(None, Some(JsObject("chart" -> JsObject("chartType" -> JsString(t)))), None, None)) ~> routes()

      Seq("heatmap", "histogram").foreach { t =>
        patchChartType(t) ~> check {
          status shouldBe StatusCodes.OK
          responseAs[PanelResponse].appearance.chart.flatMap(_.chartType) shouldBe Some(t)
        }
      }
      patchChartType("area") ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String]
        ChartTypes.All.foreach(t => body should include(t))
      }
    }

    "panels updateBatch returns 404 for an unknown panel id" in {
      cleanDb()

      val batchReq = UpdatePanelsBatchRequest(
        fields = Vector("appearance"),
        panels = Vector(PanelBatchItem("non-existent-id", None, Some(PanelAppearancePayload(Some("#ff0000"), None, None, None).toJson), None, None))
      )

      Post("/api/panels/updateBatch", batchReq) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "panels updateBatch returns 400 for empty panels array" in {
      cleanDb()

      Post(
        "/api/panels/updateBatch",
        UpdatePanelsBatchRequest(fields = Vector.empty, panels = Vector.empty)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse] shouldBe ErrorResponse("panels must not be empty")
      }
    }

    // HEL-904 task 3.10a: HEL-296's batchUpdate config-patch-persistence
    // block (metric aggregation, chart groupBy aggregation, metric literal
    // label/unit) is retired along with panel-level aggregation and the
    // Metric/Chart panel kinds — no surviving Panel kind's typed config has
    // these fields to persist. Deleted outright, not rewritten.

  }
}
