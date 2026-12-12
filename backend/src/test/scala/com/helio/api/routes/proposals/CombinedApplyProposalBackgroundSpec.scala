package com.helio.api.routes.proposals

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2084: the dashboard half of a combined proposal carries an `appearance` too. A foreign image upload, a malformed
 *  canvas or a missing colour is refused BEFORE the pipeline phase writes anything (apply) and by the propose-side dry
 *  run (validate), with the PATCH route's message. */
class CombinedApplyProposalBackgroundSpec extends CombinedApplyProposalSpecBase {

  private val Fixed = "canvas.uploadId does not name an image you can use as this dashboard's background"

  private def combined(appearance: String): String =
    s"""{
       |  "pipeline": {
       |    "pipelineName": "Background Combined Pipeline",
       |    "roots":[{"type":"static","name":"Background Combined Static",
       |      "config":{"columns":[{"name":"name","type":"string"}],"rows":[["x"]]}}],
       |    "steps": [],
       |    "outputs": [{"kind":"table","name":"Background Combined Output"}]
       |  },
       |  "dashboard": {
       |    "dashboardName": "Background Combined Dashboard",
       |    "appearance": $appearance,
       |    "panels": [{"title":"Total","type":"output","outputId":"$$pipelineOutput"}]
       |  }
       |}""".stripMargin

  private def image(uploadId: String): String =
    s"""{"background":"#20232f","gridBackground":"#263040","canvas":{"kind":"image","uploadId":"$uploadId","fit":"cover"}}"""

  private def assertRefusedWithNothingCreated(appearance: String, mention: String): Unit = {
    val before = allCounts()
    Post("/api/proposals/validate", json(combined(appearance))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.BadRequest
      responseAs[String] should include(mention)
    }
    apply(combined(appearance)) ~> routes ~> check {
      status shouldBe StatusCodes.BadRequest
      responseAs[String] should include(mention)
    }
    allCounts() shouldBe before
  }

  "combined proposals with a dashboard appearance" should {

    "apply an own image canvas and store it on the dashboard" in {
      val own = seedImageUpload(userId)
      apply(combined(image(own))) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val applied = responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject
        val a       = applied.fields("dashboard").asJsObject.fields("appearance").asJsObject
        a.fields("canvas").asJsObject.fields("uploadId") shouldBe JsString(own)
      }
    }

    "refuse a foreign image before the pipeline is created" in
      assertRefusedWithNothingCreated(image(seedImageUpload(otherId)), Fixed)

    "refuse a malformed canvas before the pipeline is created" in
      assertRefusedWithNothingCreated("""{"background":"#20232f","gridBackground":"#263040","canvas":{"kind":"video"}}""", "canvas.kind")

    "refuse a missing colour at validate and apply, before the pipeline is created" in
      assertRefusedWithNothingCreated("""{"gridBackground":"#263040","canvas":{"kind":"texture","texture":"paper"}}""", "background")
  }
}
