package com.helio.api.routes.panels

import com.helio.api.JsonProtocols
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.StorableValues._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2270: a form submission holding a value that could not be read back is a field error and adds no row, sent as JSON or as
 *  a multipart `values` part, with the character raw or escaped. */
class FormSubmitStorableValueSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with FormSubmitRoutesSupport {

  private def seedForm(): (String, String) = {
    val src = seedDataset(ownerId, "storable-form")
    val panel = seedFormPanel(seedDashboard(ownerId), ownerId, formConfig(validFieldsJson).replace("__DS__", src))
    (src, panel)
  }

  private def values(note: String): String = s"""{"values":{"quantity":3,"note":"$note","status":"a"}}"""

  private def fieldErrors(body: String): Vector[(String, String)] =
    body.parseJson.asJsObject.fields("fieldErrors") match {
      case JsArray(es) => es.map(_.asJsObject.fields).map(f => (f("field").convertTo[String], f("reason").convertTo[String]))
      case other       => fail(s"no field errors: $other")
    }

  forms.foreach { case (form, ch) =>
    s"a submission holding U+FFFF ($form)" should {
      "be refused as a field error on that field, adding no row, as JSON" in {
        val (src, panel) = seedForm()
        submit(panel, values(s"x${ch}y")) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.BadRequest)
          fieldErrors(responseAs[String]) shouldBe Vector("note" -> CharacterReason)
        }
        rowCount(src) shouldBe 0
      }

      "be refused the same way in a multipart values part" in {
        val (src, panel) = seedForm()
        submitMultipart(panel, s"""{"quantity":3,"note":"x${ch}y","status":"a"}""", Seq.empty) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.BadRequest)
          fieldErrors(responseAs[String]) shouldBe Vector("note" -> CharacterReason)
        }
        rowCount(src) shouldBe 0
      }
    }
  }

  "a file whose name holds U+FFFF" should {
    "be refused as a field error on the file field, storing no file and no row" in {
      val src    = seedDataset(ownerId, "file-name-form", """[{"name":"photo","type":"binary-ref","required":false}]""")
      val config = formConfig("""[{"sourceField":"photo","control":"file"}]""").replace("__DS__", src)
      val panel  = seedFormPanel(seedDashboard(ownerId), ownerId, config)
      val before = writtenPaths.size
      submitMultipart(panel, "{}", Seq(("photo", s"re${RawChar}port.pdf", "bytes".getBytes("UTF-8")))) ~> routes ~> check {
        withClue(responseAs[String].replace(RawChar, "<U+FFFF>"))(status shouldBe StatusCodes.BadRequest)
        fieldErrors(responseAs[String]) shouldBe Vector("photo" -> CharacterReason)
      }
      writtenPaths.size shouldBe before
      rowCount(src) shouldBe 0
    }
  }

  "a form over a long number" should {
    "be stored, and the dashboard's panels still read" in {
      val schema    = """[{"name":"amount","type":"float","required":false}]"""
      val src       = seedDataset(ownerId, "long-number-form", schema)
      val dashboard = seedDashboard(ownerId)
      val body = s"""{"dashboardId":"$dashboard","type":"form","config":{"dataSourceId":"$src","submit":{"writeMode":"append"},
                    |"fields":[{"sourceField":"amount","control":"select","options":[1e150],"initialValue":1e150}]}}""".stripMargin
      Post("/api/panels", json(body)).addHeader(sessionCookie(ownerToken)).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      }
      Get(s"/api/dashboards/$dashboard/panels").addHeader(sessionCookie(ownerToken)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] should include("initialValue")
      }
    }

    "refuse an option that could not be read back, without printing it" in {
      val src       = seedDataset(ownerId, "extreme-form", """[{"name":"amount","type":"float","required":false}]""")
      val dashboard = seedDashboard(ownerId)
      val body = s"""{"dashboardId":"$dashboard","type":"form","config":{"dataSourceId":"$src","submit":{"writeMode":"append"},
                    |"fields":[{"sourceField":"amount","control":"select","options":[1e500]}]}}""".stripMargin
      Post("/api/panels", json(body)).addHeader(sessionCookie(ownerToken)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("field 'amount': an option is a number that cannot be stored")
        responseAs[String] should not include "E+500"
      }
    }
  }

  "a multipart values part that is not a JSON object" should {
    "be a 400 with the body error, adding no row" in {
      val (src, panel) = seedForm()
      Seq("""{"note": secret-value""", """["secret-value"]""", "secret-value").foreach { bad =>
        submitMultipart(panel, bad, Seq.empty) ~> routes ~> check {
          withClue(bad)(status shouldBe StatusCodes.BadRequest)
          responseAs[String] should include("The request body is not valid JSON.")
          responseAs[String] should not include "secret-value"
        }
      }
      rowCount(src) shouldBe 0
    }
  }
}
