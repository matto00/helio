package com.helio.services.patchsets

import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.panels.{PanelAppearanceResponse, UpdatePanelRequest}
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.domain._
import com.helio.domain.model._
import spray.json._

/** HEL-1566 D8: both inverse builders (`PatchSetApplyRollback.fullPanelAppearancePatch`, `PatchSetUndoInverse.fullPanelAppearancePatch`)
 *  encode the prior chart, and an omitted key in a patch means "keep". A prior chart WITHOUT a legend (or chart type) must therefore
 *  produce an explicit `null`, so rolling back or undoing an edit that added one removes it again. The legend-less row is written with
 *  SQL because no route stores one on the old shape, and the stored chart is read back as JSON so the spec does not depend on the Scala type. */
class PatchSetLegendlessChartRestoreSpec extends PatchSetUndoServiceFixture {

  private val LegendlessAppearance =
    """{"background":"transparent","color":"inherit","transparency":0.0,"chart":{"seriesColors":["#111111"],"tooltip":{"enabled":true},"axisLabels":{"x":{"show":true,"label":""},"y":{"show":true,"label":""}}}}"""

  private def seedLegendlessPanel(dashboardId: DashboardId): PanelId = {
    import slick.jdbc.PostgresProfile.api._
    val panel   = seedPanel(dashboardId, userA, "Legendless")
    val panelId = panel.id.value
    await(db.run(sqlu"UPDATE panels SET appearance = ${LegendlessAppearance}::jsonb WHERE id = $panelId"))
    panel.id
  }

  private def storedChart(id: PanelId): JsObject = {
    val panel = await(panelRepo.findByIdInternal(id)).getOrElse(fail("panel missing"))
    PanelAppearanceResponse.fromDomain(panel.appearance).toJson.asJsObject.fields("chart").asJsObject
  }

  private val AddLegendAndType =
    JsObject("chart" -> JsObject("legend" -> JsObject("show" -> JsBoolean(true), "position" -> JsString("top")), "chartType" -> JsString("bar")))

  "rolling back an edit that added a legend and a chart type to a legend-less chart" should {
    "leave the chart without either" in {
      val dashboard = seedDashboard(userA, "Rollback")
      val panelId   = seedLegendlessPanel(dashboard.id)
      storedChart(panelId).fields should not contain key("legend")

      val edits = Vector(
        Edit(EditTarget("panel", Some(panelId.value)), "update", Some(UpdatePanelRequest(None, Some(AddLegendAndType), None, None)), None, None, None, None, None),
        // A blank dashboard name fails in DashboardService.update, a forward-apply failure that rolls the first edit back.
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update", None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )
      val response = await(applyService.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right with failure reported, got Left($err)")
      }
      response.edits.find(_.index == 0).map(_.status) shouldBe Some("rolledBack")
      val chart = storedChart(panelId)
      chart.fields should not contain key("legend")
      chart.fields should not contain key("chartType")
    }
  }

  "undoing an edit that added a legend and a chart type to a legend-less chart" should {
    "leave the chart without either" in {
      val dashboard = seedDashboard(userA, "Undo")
      val panelId   = seedLegendlessPanel(dashboard.id)

      val applicationId = applySuccessfully(
        Vector(Edit(EditTarget("panel", Some(panelId.value)), "update", Some(UpdatePanelRequest(None, Some(AddLegendAndType), None, None)), None, None, None, None, None))
      )
      storedChart(panelId).fields should contain key "legend"

      await(undoService.undo(PatchSetApplicationId(applicationId), userA)) match {
        case Right(r)  => r.edits.map(_.status) shouldBe Vector("restored")
        case Left(err) => fail(s"expected success, got $err")
      }
      val chart = storedChart(panelId)
      chart.fields should not contain key("legend")
      chart.fields should not contain key("chartType")
    }
  }
}
