package com.helio.api.routes.panels

import com.helio.api.JsonProtocols
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.SameHashNames
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2221: `POST /api/panels/:id/submit` refuses (400, the plain `ErrorResponse`, no name quoted) a JSON `values` object, or a multipart body, naming more
 *  than 8 keys that share one hash code, and does not refuse eight for their hash codes. */
class FormSubmitSameHashRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with FormPanelRouteFixture {

  private val names9 = SameHashNames.sameHash(9)

  private def panel(): String = {
    val src = seedDataset(ownerId, s"same-hash-${System.nanoTime()}")
    seedFormPanel(seedDashboard(ownerId), ownerId, formConfig(src, validFieldsJson))
  }

  private def values(names: Seq[String]): String =
    JsObject("values" -> JsObject(("quantity" -> JsNumber(3)) +: names.map(n => n -> (JsString("x"): JsValue)): _*)).compactPrint

  private def refusedForNames(): Unit = {
    status shouldBe StatusCodes.BadRequest
    val text = responseAs[String]
    text should include("hash code")
    names9.foreach(n => text should not include n)
  }

  "POST /api/panels/:id/submit" should {
    "refuse nine same-hash value names with 400 and no name" in {
      submit(panel(), values(names9)) ~> routes ~> check { refusedForNames() }
    }

    "not refuse eight same-hash value names for their hash codes" in {
      submit(panel(), values(names9.take(8))) ~> routes ~> check {
        responseAs[String] should not include "hash code"
      }
    }

    "refuse a multipart body with nine same-hash part names with 400 and no name" in {
      val files = names9.map(n => (n, "f.txt", Array[Byte](1, 2, 3)))
      submitMultipart(panel(), """{"quantity":3,"note":"hello"}""", files) ~> routes ~> check { refusedForNames() }
    }

    "not refuse a multipart body with eight same-hash part names for their hash codes" in {
      val files = names9.take(8).map(n => (n, "f.txt", Array[Byte](1, 2, 3)))
      submitMultipart(panel(), """{"quantity":3,"note":"hello"}""", files) ~> routes ~> check {
        responseAs[String] should not include "hash code"
      }
    }
  }
}
