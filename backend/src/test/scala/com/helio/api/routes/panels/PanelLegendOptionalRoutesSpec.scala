package com.helio.api.routes.panels

import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-1566 D8 / AC6: a chart appearance write that never mentions a legend stores no legend, on every write route
 *  (PATCH, updateBatch, create, batch create); `legend: null` clears a stored one; a stored legend stays untouched by
 *  every other write. Wire-level (JSON strings), so the assertions do not depend on the Scala type of `legend`. */
class PanelLegendOptionalRoutesSpec extends ApplyProposalSpecBase {

  private val ChartWithoutLegend =
    """{"seriesColors":["#111111"],"tooltip":{"enabled":true},"axisLabels":{"x":{"show":true,"label":""},"y":{"show":true,"label":""}},"chartType":"bar"}"""

  private def createDashboard(name: String): String =
    Post("/api/dashboards", json(s"""{"name":"$name"}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def createTextPanel(dashboardId: String): String =
    Post("/api/panels", json(s"""{"dashboardId":"$dashboardId","title":"P","type":"text"}"""))
      .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def chartOf(panel: JsValue): JsObject =
    panel.asJsObject.fields("appearance").asJsObject.fields("chart").asJsObject

  private def patch(panelId: String, appearance: String): JsObject =
    Patch(s"/api/panels/$panelId", json(s"""{"appearance":$appearance}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
    }

  "a chart appearance write without a legend" should {

    "PATCH of a chart type on a chartless panel stores no legend" in {
      val panelId = createTextPanel(createDashboard("Legend PATCH"))
      chartOf(patch(panelId, """{"chart":{"chartType":"bar"}}""")).fields should not contain key("legend")
    }

    "PATCH of another chart field keeps a legend-less chart legend-less" in {
      val panelId = createTextPanel(createDashboard("Legend PATCH second"))
      patch(panelId, """{"chart":{"chartType":"bar"}}""")
      val chart = chartOf(patch(panelId, """{"chart":{"tooltip":{"enabled":false}}}"""))
      chart.fields should not contain key("legend")
      chart.fields("tooltip") shouldBe JsObject("enabled" -> JsBoolean(false))
    }

    "updateBatch of a chart type stores no legend" in {
      val panelId = createTextPanel(createDashboard("Legend batch update"))
      Post("/api/panels/updateBatch", json(s"""{"fields":["appearance"],"panels":[{"id":"$panelId","appearance":{"chart":{"chartType":"bar"}}}]}"""))
        .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val panel = responseAs[String].parseJson.asJsObject.fields("panels").convertTo[Vector[JsValue]].head
        chartOf(panel).fields should not contain key("legend")
      }
    }

    "POST create with seriesColors, tooltip, axisLabels and no legend stores no legend" in {
      val dashboardId = createDashboard("Legend create")
      Post("/api/panels", json(s"""{"dashboardId":"$dashboardId","title":"P","type":"text","appearance":{"chart":$ChartWithoutLegend}}"""))
        .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val chart = chartOf(responseAs[String].parseJson)
        chart.fields should not contain key("legend")
        chart.fields("chartType") shouldBe JsString("bar")
      }
    }

    "POST batch create with no legend stores no legend" in {
      val dashboardId = createDashboard("Legend batch create")
      Post("/api/panels/batch", json(s"""{"dashboardId":"$dashboardId","panels":[{"title":"P","type":"text","appearance":{"chart":$ChartWithoutLegend}}]}"""))
        .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val panel = responseAs[String].parseJson.asJsObject.fields("panels").convertTo[Vector[JsValue]].head
        chartOf(panel).fields should not contain key("legend")
      }
    }

    "POST create still requires seriesColors, tooltip and axisLabels (only legend became optional)" in {
      val dashboardId = createDashboard("Legend create strict")
      Post("/api/panels", json(s"""{"dashboardId":"$dashboardId","title":"P","type":"text","appearance":{"chart":{"chartType":"bar"}}}"""))
        .addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "a stored legend" should {

    "be cleared by legend: null on PATCH, returning the panel to the automatic legend" in {
      val panelId = createTextPanel(createDashboard("Legend null"))
      chartOf(patch(panelId, """{"chart":{"legend":{"show":true,"position":"top"}}}""")).fields should contain key "legend"
      chartOf(patch(panelId, """{"chart":{"legend":null}}""")).fields should not contain key("legend")
    }

    "stay exactly as stored through an unrelated PATCH" in {
      val panelId = createTextPanel(createDashboard("Legend kept"))
      patch(panelId, """{"chart":{"legend":{"show":false,"position":"bottom"}}}""")
      val chart = chartOf(patch(panelId, """{"background":"#123456"}"""))
      chart.fields("legend") shouldBe JsObject("show" -> JsBoolean(false), "position" -> JsString("bottom"))
    }
  }
}
