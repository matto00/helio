package com.helio.api.routes.panels

import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1566 D8 seam. What the REAL create and PATCH routes store and return for a chart written with and without a legend
 *  is pinned to the files under `shared-test-fixtures/panel-appearance-legend/`, which the frontend contract test
 *  (`panelAppearanceLegend.contract.test.ts`) validates against `panel-appearance.schema.json` and renders. A backend that
 *  fills in a legend, or one that drops a stored legend, fails here. */
class PanelLegendSeamSpec extends ApplyProposalSpecBase {

  private val dir = Paths.get("../shared-test-fixtures/panel-appearance-legend")

  private def fixture(name: String): JsObject = new String(Files.readAllBytes(dir.resolve(name)), "UTF-8").parseJson.asJsObject

  private def createDashboard(name: String): String =
    Post("/api/dashboards", json(s"""{"name":"$name"}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def createWith(appearance: JsObject): JsObject = {
    val dashboardId = createDashboard("Legend seam")
    Post("/api/panels", json(s"""{"dashboardId":"$dashboardId","title":"P","type":"text","appearance":${appearance.compactPrint}}"""))
      .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject
    }
  }

  "the real panel routes" should {

    "create a chart without a legend and return exactly the without-legend fixture" in {
      val panel = createWith(fixture("without-legend.json"))
      panel.fields("appearance") shouldBe fixture("without-legend.json")
    }

    "create a chart with a legend and return exactly the with-legend fixture" in {
      val panel = createWith(fixture("with-legend.json"))
      panel.fields("appearance") shouldBe fixture("with-legend.json")
    }

    "PATCH the chart type onto a chartless panel and store no legend" in {
      val dashboardId = createDashboard("Legend seam patch")
      val panelId = Post("/api/panels", json(s"""{"dashboardId":"$dashboardId","title":"P","type":"text"}"""))
        .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
      }
      Patch(s"/api/panels/$panelId", json("""{"appearance":{"chart":{"chartType":"bar"}}}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val chart = responseAs[String].parseJson.asJsObject.fields("appearance").asJsObject.fields("chart").asJsObject
        chart.fields should not contain key("legend")
      }
    }
  }
}
