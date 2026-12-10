package com.helio.api.routes.panels

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import java.util.UUID

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2028 slice 1, evaluation-1 CR 12/13: the rejections of a group's single update (`PATCH /api/panels/:id`), each
 *  asserted with the curated message and with the stored layout of every breakpoint unchanged. The create path's
 *  rejections are in `PanelGroupRouteSpec`; these are the update path's, which the repository checks inside the
 *  membership transaction (`PanelGroupDbio.changeMembers`). */
class PanelGroupPatchRejectionSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private def membersJson(ids: Seq[String]): String = ids.map(id => s"""{"panelId":"$id"}""").mkString("[", ",", "]")

  private def createGroup(d: String, ids: Seq[String]): String =
    send(Post("/api/panels", json(s"""{"dashboardId":"$d","title":"g","type":"group","config":{"members":${membersJson(ids)}}}"""))) {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def layouts(d: String): Vector[Vector[JsObject]] = Bps.map(bp => itemsOf(d, bp))

  /** PATCHes `members`, expects a 400 carrying the curated text and that no breakpoint of the stored layout changed. */
  private def expectRejectedContaining(d: String, g: String, ids: Seq[String], text: String): Unit = {
    val before = layouts(d)
    send(Patch(s"/api/panels/$g", json(s"""{"config":{"members":${membersJson(ids)}}}"""))) {
      status shouldBe StatusCodes.BadRequest
      responseAs[String] should include(text)
    }
    layouts(d) shouldBe before
  }

  "PATCH /api/panels/:id on a group" should {
    "refuse an added panel that is already in another group" in {
      val d = createDashboard("pr-taken")
      val ps = Vector.fill(4)(createPanel(d))
      createGroup(d, Seq(ps(0), ps(1)))
      val g2 = createGroup(d, Seq(ps(2), ps(3)))
      expectRejectedContaining(d, g2, Seq(ps(2), ps(3), ps(0)), "a panel can belong to at most one group")
    }

    "refuse a group added as a member" in {
      val d = createDashboard("pr-nested")
      val Vector(a, b, c, e) = Vector.fill(4)(createPanel(d))
      val g1 = createGroup(d, Seq(a, b))
      val g2 = createGroup(d, Seq(c, e))
      expectRejectedContaining(d, g2, Seq(c, e, g1), "Groups cannot be nested")
    }

    "refuse the group itself as a member" in {
      val d = createDashboard("pr-self")
      val Vector(a, b) = Vector.fill(2)(createPanel(d))
      val g = createGroup(d, Seq(a, b))
      expectRejectedContaining(d, g, Seq(a, b, g), "A group cannot contain itself")
    }

    "answer one not-found message for an unknown id and for a panel of another dashboard" in {
      val d     = createDashboard("pr-notfound")
      val other = createDashboard("pr-notfound-other")
      val Vector(a, b) = Vector.fill(2)(createPanel(d))
      val foreign = createPanel(other)
      val g = createGroup(d, Seq(a, b))
      expectRejectedContaining(d, g, Seq(a, b, foreign), "Member panel not found on this dashboard")
      expectRejectedContaining(d, g, Seq(a, b, UUID.randomUUID().toString), "Member panel not found on this dashboard")
    }

    "refuse fewer than 2 and more than 8 members" in {
      val d  = createDashboard("pr-count")
      val ps = Vector.fill(10)(createPanel(d))
      val g  = createGroup(d, Seq(ps(0), ps(1)))
      expectRejectedContaining(d, g, Seq(ps(0)), "A group needs 2 to 8 members")
      expectRejectedContaining(d, g, ps.take(9), "A group needs 2 to 8 members")
    }

    "refuse a deleted member id that is resubmitted unchanged, and accept the list without it" in {
      val d = createDashboard("pr-dangling")
      val Vector(a, b, c) = Vector.fill(3)(createPanel(d))
      val g = createGroup(d, Seq(a, b, c))
      deleteOk(s"/api/panels/$c")
      expectRejectedContaining(d, g, Seq(a, b, c), "Member panel not found on this dashboard")
      send(Patch(s"/api/panels/$g", json(s"""{"config":{"members":${membersJson(Seq(a, b))}}}"""))) {
        status shouldBe StatusCodes.OK
      }
    }
  }
}
