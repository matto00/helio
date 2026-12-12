package com.helio.api.routes.proposals

import com.helio.services.proposals.DashboardAuthoringParsing
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.util.UUID

/** HEL-2084: a dashboard proposal carries an optional `appearance` (`{background, gridBackground, canvas?}`). Validate and
 *  apply run the PATCH route's canvas decoder and its upload-ownership check against the caller (the dashboard's future
 *  owner); a refusal is the PATCH route's `400` and creates nothing. A proposal without `appearance` is unchanged. */
class DashboardApplyProposalBackgroundSpec extends ApplyProposalSpecBase {

  private val Fixed = "canvas.uploadId does not name an image you can use as this dashboard's background"

  private def withAppearance(appearance: String, name: String = "Background Proposal"): String =
    s"""{"dashboardName":"$name","panels":[],"appearance":$appearance}"""

  private def appearance(canvas: String, bg: String = "#20232f", grid: String = "#263040"): String =
    s"""{"background":"$bg","gridBackground":"$grid","canvas":$canvas}"""

  private val gradient = """{"kind":"gradient","stops":["#9ca3af","#a1a1aa"],"direction":"to-bottom-right"}"""
  private val texture  = """{"kind":"texture","texture":"paper"}"""

  private def validateProposal(body: String) =
    Post("/api/dashboards/validate-proposal", json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def assertRefused(body: String, mention: String): Unit = {
    val dashboards = dashboardCount()
    validateProposal(body) ~> routes ~> check {
      status shouldBe StatusCodes.BadRequest
      responseAs[String] should include(mention)
    }
    apply(body) ~> routes ~> check {
      status shouldBe StatusCodes.BadRequest
      responseAs[String] should include(mention)
    }
    dashboardCount() shouldBe dashboards
  }

  private def appliedAppearance(body: String): JsObject = {
    validateProposal(body) ~> routes ~> check { status shouldBe StatusCodes.OK }
    apply(body) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("appearance").asJsObject
    }
  }

  "dashboard proposals with an appearance" should {

    "validate and apply a gradient canvas" in {
      val a = appearance(gradient)
      appliedAppearance(withAppearance(a)) shouldBe a.parseJson.asJsObject
    }

    "validate and apply a texture canvas" in {
      val a = appearance(texture)
      appliedAppearance(withAppearance(a)) shouldBe a.parseJson.asJsObject
    }

    "validate and apply an image canvas for the caller's own upload" in {
      val own = seedImageUpload(userId)
      val a   = appearance(s"""{"kind":"image","uploadId":"$own","fit":"contain"}""")
      appliedAppearance(withAppearance(a)) shouldBe a.parseJson.asJsObject
    }

    "keep the appearance when the proposal also carries panels and a layout" in {
      val a    = appearance(gradient)
      val body = s"""{"dashboardName":"With Panels","appearance":$a,"panels":[{"title":"Note","type":"text","layout":{"x":0,"y":0,"w":4,"h":2}}]}"""
      apply(body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val obj = responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject
        obj.fields("appearance") shouldBe a.parseJson
        obj.fields("layout").asJsObject.fields("lg").convertTo[Vector[JsValue]] should have size 1
      }
    }

    "refuse a foreign upload at validate and apply, creating no dashboard and no panel" in {
      val foreign = seedImageUpload(otherId)
      val panels  = totalPanelCount()
      assertRefused(withAppearance(appearance(s"""{"kind":"image","uploadId":"$foreign","fit":"cover"}""")), Fixed)
      totalPanelCount() shouldBe panels
    }

    "refuse a missing upload with the same message" in
      assertRefused(withAppearance(appearance(s"""{"kind":"image","uploadId":"${UUID.randomUUID()}","fit":"cover"}""")), Fixed)

    "refuse an unknown canvas kind, naming the field" in
      assertRefused(withAppearance(appearance("""{"kind":"video"}""")), "canvas.kind")

    "refuse a gradient with one stop, naming the field" in
      assertRefused(withAppearance(appearance("""{"kind":"gradient","stops":["#9ca3af"],"direction":"radial"}""")), "canvas.stops")

    "refuse an appearance missing a colour, naming it" in {
      assertRefused(withAppearance(s"""{"gridBackground":"#263040","canvas":$texture}"""), "background")
      assertRefused(withAppearance(s"""{"background":"#20232f","canvas":$texture}"""), "gridBackground")
    }

    "behave exactly as before for a proposal without an appearance" in {
      apply("""{"dashboardName":"Plain","panels":[]}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val a = responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("appearance").asJsObject
        a.fields.keySet shouldBe Set("background", "gridBackground")
      }
    }

    // CR2: the hand-written reader must fail a proposal WITHOUT appearance exactly as jsonFormat2 did: the client 400 is
    // built from the NoSuchElementException cause and the field path (BodyDecodeErrors), and the model-facing text names the key.
    "name a missing dashboardName in the 400 exactly as before" in {
      validateProposal("""{"panels":[]}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("A required field is missing. (field: dashboardName)")
      }
    }

    "name a missing panels in the 400 exactly as before" in {
      validateProposal("""{"dashboardName":"x"}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("A required field is missing. (field: panels)")
      }
    }

    "carry the (field: dashboardName) path for a wrong-typed dashboardName" in {
      validateProposal("""{"dashboardName":5,"panels":[]}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("(field: dashboardName)")
      }
    }

    "carry the (field: panels) path for a panel missing its title" in {
      validateProposal("""{"dashboardName":"x","panels":[{"type":"text"}]}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("(field: panels)")
      }
    }

    "carry the (field: appearance) path for a wrong-typed colour" in {
      validateProposal("""{"dashboardName":"x","panels":[],"appearance":{"background":5,"gridBackground":"#000000"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("(field: appearance)")
      }
    }

    "keep the authoring repair prompt naming the missing member" in {
      val Left(message) = DashboardAuthoringParsing.parseProposal("""{"dashboardName":"x"}""")
      message should include("Object is missing required member 'panels'")
    }
  }
}
