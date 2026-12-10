package com.helio.api.routes.panels

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.{StatusCode, StatusCodes}
import spray.json._

import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2028 slice 1: the stored `group` panel kind. Every 400 case asserts the curated message (a bare status would
 *  also be met by today's "Unknown panel type"), and membership checks run inside the repository transaction. */
class PanelGroupRouteSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private case class Reply(code: StatusCode, body: JsObject)

  private def membersJson(ids: Seq[String], roles: Seq[Option[String]] = Nil): String =
    ids.zipWithIndex
      .map { case (id, i) =>
        val role = roles.lift(i).flatten.fold("")(r => s""","role":"$r"""")
        s"""{"panelId":"$id"$role}"""
      }
      .mkString("[", ",", "]")

  private def createGroup(d: String, ids: Seq[String], roles: Seq[Option[String]] = Nil, extra: String = ""): Reply =
    send(Post("/api/panels", json(s"""{"dashboardId":"$d","title":"g","type":"group","config":{"members":${membersJson(ids, roles)}$extra}}"""))) {
      Reply(status, responseAs[String].parseJson.asJsObject)
    }

  private def message(r: Reply): String = r.body.fields.get("message").collect { case JsString(s) => s }.getOrElse("")

  private def panels(d: String, n: Int): Vector[String] = Vector.fill(n)(createPanel(d))

  "POST /api/panels type=group" should {
    "create a group, default arrangement to auto, and answer the config" in {
      val d = createDashboard("grp-create")
      val Vector(a, b) = panels(d, 2)
      val r = createGroup(d, Seq(a, b), Seq(Some("hero"), Some("body")))
      r.code shouldBe StatusCodes.Created
      val cfg = r.body.fields("config").asJsObject
      cfg.fields("arrangement") shouldBe JsString("auto")
      cfg.fields("members").convertTo[Vector[JsObject]].map(_.fields("panelId")) shouldBe Vector(JsString(a), JsString(b))
    }

    "remove the members' items from every breakpoint and give the group one item" in {
      val d = createDashboard("grp-layout")
      val Vector(a, b, c) = panels(d, 3)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      Bps.foreach { bp =>
        idsOf(d, bp) should contain(g)
        idsOf(d, bp) should contain(c)
        idsOf(d, bp) should not contain a
        idsOf(d, bp) should not contain b
      }
    }

    "carry dashboardLayout {layout, layoutVersion} on the create response" in {
      val d = createDashboard("grp-dl")
      val Vector(a, b) = panels(d, 2)
      val dl = createGroup(d, Seq(a, b)).body.fields("dashboardLayout").asJsObject
      dl.fields.keySet should contain allOf ("layout", "layoutVersion")
    }

    "reject fewer than 2 members" in {
      val d = createDashboard("grp-lt2")
      val r = createGroup(d, Seq(createPanel(d)))
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("2 to 8 members")
    }

    "reject more than 8 members" in {
      val d = createDashboard("grp-gt8")
      val r = createGroup(d, panels(d, 9))
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("2 to 8 members")
    }

    "reject a repeated member id" in {
      val d = createDashboard("grp-dupe")
      val a = createPanel(d)
      val r = createGroup(d, Seq(a, a))
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("more than once")
    }

    "reject an unknown role" in {
      val d = createDashboard("grp-role")
      val Vector(a, b) = panels(d, 2)
      val r = createGroup(d, Seq(a, b), Seq(Some("boss"), None))
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("role")
    }

    "reject an unknown arrangement" in {
      val d = createDashboard("grp-arr")
      val Vector(a, b) = panels(d, 2)
      val r = createGroup(d, Seq(a, b), extra = ""","arrangement":"diagonal"""")
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("arrangement")
    }

    "reject a group inside a group" in {
      val d = createDashboard("grp-nest")
      val Vector(a, b, c) = panels(d, 3)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      val r = createGroup(d, Seq(g, c))
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("Groups cannot be nested")
    }

    "reject a panel that is already in another group" in {
      val d = createDashboard("grp-two")
      val Vector(a, b, c) = panels(d, 3)
      createGroup(d, Seq(a, b)).code shouldBe StatusCodes.Created
      val r = createGroup(d, Seq(a, c))
      r.code shouldBe StatusCodes.BadRequest
      message(r) should include("already in a group")
    }

    "answer one not-found message for an unknown and a foreign member id" in {
      val d1 = createDashboard("grp-foreign-1")
      val d2 = createDashboard("grp-foreign-2")
      val a = createPanel(d1)
      val foreign = createPanel(d2)
      val unknown = UUID.randomUUID().toString
      val r1 = createGroup(d1, Seq(a, foreign))
      val r2 = createGroup(d1, Seq(a, unknown))
      r1.code shouldBe StatusCodes.BadRequest
      r2.code shouldBe StatusCodes.BadRequest
      message(r1) shouldBe "Member panel not found on this dashboard"
      message(r2) shouldBe message(r1)
    }

    "accept two heroes and warn on the single create response" in {
      val d = createDashboard("grp-hero")
      val Vector(a, b) = panels(d, 2)
      val r = createGroup(d, Seq(a, b), Seq(Some("hero"), Some("hero")))
      r.code shouldBe StatusCodes.Created
      r.body.fields("warnings").convertTo[Vector[String]] should not be empty
    }

    "let exactly one of two concurrent creates claim the same member" in {
      val d = createDashboard("grp-race")
      val Vector(a, b, c) = panels(d, 3)
      import scala.concurrent.ExecutionContext.Implicits.global
      val results = Await.result(
        Future.sequence(Seq(Future(createGroup(d, Seq(a, b))), Future(createGroup(d, Seq(a, c))))),
        60.seconds
      )
      results.map(_.code).count(_ == StatusCodes.Created) shouldBe 1
      results.map(_.code).count(_ == StatusCodes.BadRequest) shouldBe 1
    }
  }

  "PATCH /api/panels/:id on a group" should {
    "append a removed member back onto the grid and drop an added one" in {
      val d = createDashboard("grp-patch")
      val Vector(a, b, c) = panels(d, 3)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      send(Patch(s"/api/panels/$g", json(s"""{"config":{"members":${membersJson(Seq(a, c))}}}"""))) {
        status shouldBe StatusCodes.OK
      }
      Bps.foreach { bp =>
        idsOf(d, bp) should contain(b)
        idsOf(d, bp) should not contain a
        idsOf(d, bp) should not contain c
      }
    }

    "skip membership validation when the patch carries no members" in {
      val d = createDashboard("grp-arr-only")
      val Vector(a, b) = panels(d, 2)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      send(Patch(s"/api/panels/$g", json("""{"config":{"arrangement":"stack"}}"""))) {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("config").asJsObject.fields("arrangement") shouldBe JsString("stack")
      }
    }
  }

  "DELETE /api/panels/:id on a group" should {
    "append its members back to the grid" in {
      val d = createDashboard("grp-delete")
      val Vector(a, b) = panels(d, 2)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      deleteOk(s"/api/panels/$g")
      Bps.foreach { bp =>
        idsOf(d, bp) should contain allOf (a, b)
        idsOf(d, bp) should not contain g
      }
    }
  }

  "POST /api/panels/:id/duplicate on a group" should {
    "answer 400 with the not-supported message" in {
      val d = createDashboard("grp-dup")
      val Vector(a, b) = panels(d, 2)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      send(Post(s"/api/panels/$g/duplicate")) {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("Duplicating a group is not supported yet")
      }
    }
  }

  "a layout PATCH" should {
    "drop an item for a member exactly as it drops one for an unknown id, keeping the group's item" in {
      val d = createDashboard("grp-layout-patch")
      val Vector(a, b) = panels(d, 2)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      val items = s"""[{"panelId":"$g","x":0,"y":0,"w":4,"h":4},{"panelId":"$a","x":4,"y":0,"w":4,"h":4}]"""
      send(Patch(s"/api/dashboards/$d", json(s"""{"layout":{"lg":$items}}"""))) {
        status shouldBe StatusCodes.OK
      }
      idsOf(d, "lg") shouldBe Vector(g)
    }
  }

  "the stored layout repair" should {
    "never re-add a member as a missing panel" in {
      val d = createDashboard("grp-repair")
      val Vector(a, b) = panels(d, 2)
      val g = createGroup(d, Seq(a, b)).body.fields("id").convertTo[String]
      val items = s"""[{"panelId":"$g","x":0,"y":0,"w":4,"h":4}]"""
      send(Post(s"/api/dashboards/$d/layout/repair", json(s"""{"lg":$items}"""))) { status.isSuccess shouldBe true }
      Bps.foreach(bp => idsOf(d, bp) shouldBe Vector(g))
    }
  }
}
