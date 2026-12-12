package com.helio.api

import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2029 (slice A): the optional `canvas` of a dashboard appearance over the real routes: write, validation, replace
 *  semantics, omitted-not-null, a stored-bad canvas reading as absent, duplicate, export/import and the public list's
 *  `dashboardBackground`. Shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesDashboardCanvasSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  private def json(body: String) = HttpEntity(ContentTypes.`application/json`, body)

  private val gradient =
    """{"kind":"gradient","stops":["#112233","#445566","#778899"],"direction":"radial"}"""
  private val texture = """{"kind":"texture","texture":"paper"}"""

  private def appearanceBody(canvas: Option[String], bg: String = "transparent", grid: String = "transparent"): String =
    s"""{"appearance":{"background":"$bg","gridBackground":"$grid"${canvas.fold("")(c => s""","canvas":$c""")}}}"""

  private def newDashboard(): String = {
    var id = ""
    Post("/api/dashboards", CreateDashboardRequest(Some("Canvas"))) ~> routes() ~> check {
      id = responseAs[DashboardResponse].id
    }
    id
  }

  private def patch(id: String, body: String) = Patch(s"/api/dashboards/$id", json(body))

  private def appearanceJson(id: String): JsObject = {
    var out = JsObject()
    Get("/api/dashboards") ~> routes() ~> check {
      val raw = responseAs[String].parseJson.asJsObject
      out = raw.fields("items").asInstanceOf[JsArray].elements
        .map(_.asJsObject).find(_.fields("id") == JsString(id)).get.fields("appearance").asJsObject
    }
    out
  }

  "dashboard canvas" should {

    "store a gradient, return it on PATCH and on the list, and omit canvas (not null) when absent" in {
      cleanDb()
      val id = newDashboard()
      appearanceJson(id).fields.keySet should not contain "canvas"
      patch(id, appearanceBody(Some(gradient))) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val a = responseAs[String].parseJson.asJsObject.fields("appearance").asJsObject
        a.fields("canvas") shouldBe gradient.parseJson
      }
      appearanceJson(id).fields("canvas") shouldBe gradient.parseJson
    }

    "lowercase stored hex stops" in {
      cleanDb()
      val id = newDashboard()
      patch(id, appearanceBody(Some("""{"kind":"gradient","stops":["#AABBCC","#DDEEFF"],"direction":"to-bottom"}"""))) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }
      appearanceJson(id).fields("canvas").asJsObject.fields("stops") shouldBe """["#aabbcc","#ddeeff"]""".parseJson
    }

    "replace semantics: an appearance without canvas clears it" in {
      cleanDb()
      val id = newDashboard()
      patch(id, appearanceBody(Some(texture))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      patch(id, appearanceBody(None, bg = "#1e293b")) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      appearanceJson(id).fields.keySet should not contain "canvas"
    }

    "reject an invalid canvas with 400 naming the field and leave the stored appearance unchanged" in {
      cleanDb()
      val id = newDashboard()
      patch(id, appearanceBody(Some(gradient))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      val cases = Seq(
        "stops"     -> """{"kind":"gradient","stops":["#111111","#222222","#333333","#444444"],"direction":"to-bottom"}""",
        "stops"     -> """{"kind":"gradient","stops":["#111111"],"direction":"to-bottom"}""",
        "stops"     -> """{"kind":"gradient","stops":["#111111","red"],"direction":"to-bottom"}""",
        "direction" -> """{"kind":"gradient","stops":["#111111","#222222"],"direction":"sideways"}""",
        "kind"      -> """{"kind":"marble","stops":["#111111","#222222"]}""",
        "texture"   -> """{"kind":"texture","texture":"marble"}""",
        "direction" -> """{"kind":"texture","texture":"grain","direction":"radial"}""",
        "texture"   -> """{"kind":"gradient","stops":["#111111","#222222"],"direction":"radial","texture":"grain"}""",
        "extra"     -> """{"kind":"texture","texture":"grain","extra":1}"""
      )
      cases.foreach { case (field, canvas) =>
        patch(id, appearanceBody(Some(canvas))) ~> routes() ~> check {
          withClue(canvas) {
            status shouldBe StatusCodes.BadRequest
            responseAs[String] should include(field)
          }
        }
      }
      appearanceJson(id).fields("canvas") shouldBe gradient.parseJson
    }

    "read a stored canvas that no longer parses as absent" in {
      cleanDb()
      val id = newDashboard()
      await(db.run(sqlu"""UPDATE dashboards SET appearance = '{"background":"#123456","gridBackground":"transparent","canvas":{"kind":"marble"}}' WHERE id = $id"""))
      val a = appearanceJson(id)
      a.fields.keySet should not contain "canvas"
      a.fields("background") shouldBe JsString("#123456")
    }

    "duplicate carries the canvas exactly" in {
      cleanDb()
      val id = newDashboard()
      patch(id, appearanceBody(Some(gradient))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      var copyId = ""
      Post(s"/api/dashboards/$id/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        copyId = responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
      }
      appearanceJson(copyId).fields("canvas") shouldBe gradient.parseJson
    }

    "export then import keeps a texture canvas, and an import with an unknown texture is 400 naming texture" in {
      cleanDb()
      val id = newDashboard()
      patch(id, appearanceBody(Some(texture))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      var snapshot = ""
      Get(s"/api/dashboards/$id/export") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        snapshot = responseAs[String]
        snapshot.parseJson.asJsObject.fields("dashboard").asJsObject.fields("appearance").asJsObject.fields("canvas") shouldBe texture.parseJson
      }
      var importedId = ""
      Post("/api/dashboards/import", json(snapshot)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        importedId = responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
      }
      appearanceJson(importedId).fields("canvas") shouldBe texture.parseJson

      val bad = snapshot.replace("\"paper\"", "\"marble\"")
      Post("/api/dashboards/import", json(bad)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("texture")
      }
    }

    "the export of a dashboard with no canvas omits the key" in {
      cleanDb()
      val id = newDashboard()
      Get(s"/api/dashboards/$id/export") ~> routes() ~> check {
        responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("appearance").asJsObject.fields.keySet should not contain "canvas"
      }
    }

    "the public panel list carries exactly dashboardBackground {color, gridColor, canvas?} for owner and public callers" in {
      cleanDb()
      val id = newDashboard()
      patch(id, appearanceBody(Some(gradient), bg = "#1e293b", grid = "#0f172a")) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      Post(s"/api/dashboards/$id/permissions", json("""{"role":"viewer"}""")) ~> routes() ~> check { status shouldBe StatusCodes.Created }
      val expected = JsObject("color" -> JsString("#1e293b"), "gridColor" -> JsString("#0f172a"), "canvas" -> gradient.parseJson)
      Get(s"/api/dashboards/$id/panels") ~> routes() ~> check {
        responseAs[String].parseJson.asJsObject.fields("dashboardBackground") shouldBe expected
        responseAs[String].parseJson.asJsObject.fields.keySet should not contain "appearance"
      }
      Get(s"/api/dashboards/$id/panels") ~> rawRoutes() ~> check {
        responseAs[String].parseJson.asJsObject.fields("dashboardBackground") shouldBe expected
      }
      patch(id, appearanceBody(None)) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      Get(s"/api/dashboards/$id/panels") ~> rawRoutes() ~> check {
        responseAs[String].parseJson.asJsObject.fields("dashboardBackground") shouldBe
          JsObject("color" -> JsString("transparent"), "gridColor" -> JsString("transparent"))
      }
    }
  }
}
