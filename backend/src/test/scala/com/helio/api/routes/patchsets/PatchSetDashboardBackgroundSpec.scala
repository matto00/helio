package com.helio.api.routes.patchsets

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2084 D5: the refinement patch-set path is the agent's undoable way to change a dashboard background. For each canvas
 *  kind, a `dashboard` update previews, applies and is undone through the real routes, undo restoring the prior
 *  canvas (or its absence), and a foreign image upload refuses the whole set under the PATCH route's message. */
class PatchSetDashboardBackgroundSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private val Fixed = "canvas.uploadId"

  private def appearanceOf(dashboardId: String): JsValue =
    send(Get("/api/dashboards")) {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").convertTo[Vector[JsObject]]
        .find(_.fields("id") == JsString(dashboardId)).get.fields("appearance")
    }

  private def patchBody(dashboardId: String, appearance: String): String =
    s"""{"edits":[{"target":{"kind":"dashboard","id":"$dashboardId"},"op":"update","patch":{"appearance":$appearance}}]}"""

  private def appearanceJson(canvas: String): String =
    s"""{"background":"#20232f","gridBackground":"#263040","canvas":$canvas}"""

  // Built per test: the image kind needs an upload seeded once the database exists.
  private val kinds: Seq[(String, () => String)] = Seq(
    "gradient" -> (() => """{"kind":"gradient","stops":["#9ca3af","#a1a1aa","#d4d4d8"],"direction":"radial"}"""),
    "texture"  -> (() => """{"kind":"texture","texture":"grain"}"""),
    "image"    -> (() => s"""{"kind":"image","uploadId":"${seedImageUpload(userId)}","fit":"contain"}""")
  )

  "a dashboard appearance patch-set" should {

    kinds.foreach { case (name, canvasOf) =>
      s"preview, apply and undo a $name canvas, undo restoring the prior canvas" in {
        val canvas = canvasOf()
        val d      = createDashboard(s"patch-bg-$name")
        val prior  = appearanceOf(d)
        val target = appearanceJson(canvas)
        val body   = patchBody(d, target)

        send(Post("/api/patch-sets/preview", json(body))) {
          status shouldBe StatusCodes.OK
          responseAs[String].parseJson.asJsObject.fields("edits").convertTo[Vector[JsObject]].head
            .fields("after").asJsObject.fields("appearance") shouldBe target.parseJson
        }
        appearanceOf(d) shouldBe prior

        val applicationId = send(Post("/api/patch-sets/apply", json(body))) {
          status shouldBe StatusCodes.OK
          responseAs[String].parseJson.asJsObject.fields("applicationId").convertTo[String]
        }
        appearanceOf(d) shouldBe target.parseJson

        send(Post(s"/api/patch-sets/$applicationId/undo")) { status shouldBe StatusCodes.OK }
        appearanceOf(d) shouldBe prior
      }
    }

    "undo back to a prior canvas of another kind" in {
      val d      = createDashboard("patch-bg-restore-prior")
      val first  = appearanceJson("""{"kind":"texture","texture":"paper"}""")
      send(Patch(s"/api/dashboards/$d", json(s"""{"appearance":$first}"""))) { status shouldBe StatusCodes.OK }
      val applicationId = send(Post("/api/patch-sets/apply", json(patchBody(d, appearanceJson("""{"kind":"gradient","stops":["#9ca3af","#a1a1aa"],"direction":"to-right"}"""))))) {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("applicationId").convertTo[String]
      }
      send(Post(s"/api/patch-sets/$applicationId/undo")) { status shouldBe StatusCodes.OK }
      appearanceOf(d) shouldBe first.parseJson
    }

    "refuse the whole set when an image canvas names a foreign upload, writing nothing" in {
      val d1      = createDashboard("patch-bg-foreign-1")
      val d2      = createDashboard("patch-bg-foreign-2")
      val prior   = appearanceOf(d1)
      val foreign = seedImageUpload(otherId)
      val body =
        s"""{"edits":[
           |{"target":{"kind":"dashboard","id":"$d2"},"op":"update","patch":{"name":"Renamed by the set"}},
           |{"target":{"kind":"dashboard","id":"$d1"},"op":"update","patch":{"appearance":${appearanceJson(s"""{"kind":"image","uploadId":"$foreign","fit":"cover"}""")}}}
           |]}""".stripMargin
      // A mid-set refusal is a normal 200 reporting what was rolled back and why (no application is journaled).
      send(Post("/api/patch-sets/apply", json(body))) {
        status shouldBe StatusCodes.OK
        val response = responseAs[String].parseJson.asJsObject
        response.fields("failure").convertTo[String] should include(Fixed)
        response.fields.get("applicationId") shouldBe None
      }
      appearanceOf(d1) shouldBe prior
      val names = send(Get("/api/dashboards")) {
        responseAs[String].parseJson.asJsObject.fields("items").convertTo[Vector[JsObject]].map(_.fields("name").convertTo[String])
      }
      names should not contain "Renamed by the set"
    }
  }
}
