package com.helio.api.routes.panels

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2028 D3/D9: placement of a new group, and the slice-2 paths (output-delete cascade, duplicate, export/import)
 *  on a dashboard holding a group: nothing crashes, nothing is lost, no source panel id is carried into a copy. */
class PanelGroupSurvivalSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private def createGroup(d: String, ids: Seq[String]): String =
    send(Post("/api/panels", json(s"""{"dashboardId":"$d","title":"g","type":"group","config":{"members":${ids.map(i => s"""{"panelId":"$i"}""").mkString("[", ",", "]")}}}"""))) {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def panelsOf(d: String): Vector[JsObject] =
    send(Get(s"/api/dashboards/$d/panels")) {
      status shouldBe StatusCodes.OK
      val body = responseAs[String].parseJson.asJsObject
      body.fields("items").convertTo[Vector[JsObject]]
    }

  private def memberIds(panel: JsObject): Vector[String] =
    panel.fields("config").asJsObject.fields("members").convertTo[Vector[JsObject]].map(_.fields("panelId").convertTo[String])

  private def groupOf(d: String): JsObject = panelsOf(d).find(_.fields("type") == JsString("group")).get

  "a new group's grid item" should {
    "be the members' bounding box when it covers no other item" in {
      val d = createDashboard("surv-bbox")
      val Vector(a, b, _) = Vector.fill(3)(createPanel(d))
      val g = createGroup(d, Seq(a, b))
      val item = itemsOf(d, "lg").find(_.fields("panelId") == JsString(g)).get
      Vector("x", "y", "w", "h").map(item.fields(_).convertTo[Int]) shouldBe Vector(0, 0, 4, 10)
    }

    "fall back to the default placement when the bounding box would cover a non-member" in {
      val d = createDashboard("surv-bbox-overlap")
      val Vector(a, b, c) = Vector.fill(3)(createPanel(d))
      val g = createGroup(d, Seq(a, c))
      val items = itemsOf(d, "lg")
      val item  = items.find(_.fields("panelId") == JsString(g)).get
      // b stays at y 5..10; the group goes below everything left (y 5 after the members left, bottom = 10).
      items.map(_.fields("panelId").convertTo[String]) should contain only (b, g)
      item.fields("y").convertTo[Int] should be >= 10
    }
  }

  "a group whose member was deleted by the Output cascade" should {
    "stay readable, duplicate without the dead id and export/import" in {
      val d       = createDashboard("surv-cascade")
      val fx      = createPipeline("surv-pipe", withStep = false)
      val bound   = createPanel(d, "output", Some(fx.outputId))
      val text    = createPanel(d)
      val other   = createPanel(d)
      val g       = createGroup(d, Seq(bound, text, other))

      deleteOk(s"/api/outputs/${fx.outputId}")
      memberIds(groupOf(d)) should contain(bound) // dangling ids are tolerated, not pruned

      val copy = send(Post(s"/api/dashboards/$d/duplicate")) {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
      }
      val copied = groupOf(copy)
      val sourceIds = Set(bound, text, other, g)
      memberIds(copied).toSet.intersect(sourceIds) shouldBe empty
      memberIds(copied) should have size 2

      val exported = send(Get(s"/api/dashboards/$d/export")) {
        status shouldBe StatusCodes.OK
        responseAs[String]
      }
      val imported = send(Post("/api/dashboards/import", json(exported))) {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
      }
      memberIds(groupOf(imported)) should have size 2
    }

    "import a duplicate whose group was left with one member, losing no panel (CR 6)" in {
      val d = createDashboard("surv-one-member")
      val Vector(p, q) = Vector.fill(2)(createPanel(d))
      createGroup(d, Seq(p, q))
      deleteOk(s"/api/panels/$p")

      val copy = send(Post(s"/api/dashboards/$d/duplicate")) {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
      }
      memberIds(groupOf(copy)) should have size 1

      val exported = send(Get(s"/api/dashboards/$copy/export")) {
        status shouldBe StatusCodes.OK
        responseAs[String]
      }
      val imported = send(Post("/api/dashboards/import", json(exported))) {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
      }
      memberIds(groupOf(imported)) should have size 1
      panelsOf(imported) should have size panelsOf(copy).size
    }
  }
}
