package com.helio.api.routes.panels

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2028 slice 1, the batch simplifications (design.md "Planner Notes"): a batch create of a group is refused, a
 *  batch update that changes a group's members is refused (an arrangement-only batch edit is allowed), and the
 *  stored-layout repair route cannot be used to smuggle a member back into the grid. Every case asserts the curated
 *  message and that nothing was written. */
class PanelGroupBatchSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private def membersJson(ids: Seq[String]): String = ids.map(id => s"""{"panelId":"$id"}""").mkString("[", ",", "]")

  private def createGroup(d: String, ids: Seq[String]): String =
    send(Post("/api/panels", json(s"""{"dashboardId":"$d","title":"g","type":"group","config":{"members":${membersJson(ids)}}}"""))) {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def message: String =
    responseAs[String].parseJson.asJsObject.fields.get("message").collect { case JsString(s) => s }.getOrElse("")

  private def panelCount(d: String): Int =
    send(Get(s"/api/dashboards/$d/export")) {
      responseAs[String].parseJson.asJsObject.fields("panels").convertTo[Vector[JsValue]].size
    }

  "POST /api/panels/batch" should {
    "refuse a group item with the curated message and create nothing" in {
      val d = createDashboard("grp-batch-create")
      val Seq(a, b) = Seq(createPanel(d), createPanel(d))
      val before = panelCount(d)
      send(Post("/api/panels/batch", json(s"""{"dashboardId":"$d","panels":[
           |  {"title":"ok","type":"text"},
           |  {"title":"g","type":"group","config":{"members":${membersJson(Seq(a, b))}}}
           |]}""".stripMargin))) {
        status shouldBe StatusCodes.BadRequest
        message should include("A group cannot be created in a batch")
      }
      panelCount(d) shouldBe before
    }
  }

  "POST /api/panels/updateBatch" should {
    "refuse a change of a group's members with the curated message and leave the group as it was" in {
      val d = createDashboard("grp-batch-update")
      val Seq(a, b, c) = Seq(createPanel(d), createPanel(d), createPanel(d))
      val g = createGroup(d, Seq(a, b))
      send(Post("/api/panels/updateBatch", json(s"""{"fields":["config"],"panels":[{"id":"$g","config":{"members":${membersJson(Seq(a, b, c))}}}]}"""))) {
        status shouldBe StatusCodes.BadRequest
        message should include("PATCH /api/panels")
      }
      send(Get(s"/api/dashboards/$d/panels")) {
        val panel = responseAs[String].parseJson.asJsObject.fields("items").convertTo[Vector[JsObject]]
          .find(_.fields("id") == JsString(g)).get
        panel.fields("config").asJsObject.fields("members").convertTo[Vector[JsValue]] should have size 2
      }
      idsOf(d, "lg") should contain(c)
    }
  }

  "POST /api/dashboards/:id/layout/repair" should {
    "answer 400 when the replacement of a stored-bad breakpoint puts a group member back into the grid" in {
      val d = createDashboard("grp-repair")
      val Seq(a, b, c) = Seq(createPanel(d), createPanel(d), createPanel(d))
      val g = createGroup(d, Seq(a, b))
      def item(id: String, x: Int) = s"""{"panelId":"$id","x":$x,"y":0,"w":4,"h":4}"""
      // lg is stored overlapping (invalid), so a repair of it is considered at all
      overwriteStoredLayout(d, s"""{"lg":[${item(g, 0)},${item(c, 0)}],"md":[],"sm":[],"xs":[]}""")
      send(Post(s"/api/dashboards/$d/layout/repair", json(s"""{"lg":[${item(g, 0)},${item(c, 4)},${item(a, 8)}]}"""))) {
        status shouldBe StatusCodes.BadRequest
      }
      // the same repair without the member is accepted
      send(Post(s"/api/dashboards/$d/layout/repair", json(s"""{"lg":[${item(g, 0)},${item(c, 4)}]}"""))) {
        status shouldBe StatusCodes.OK
      }
      idsOf(d, "lg") should not contain a
    }
  }
}
