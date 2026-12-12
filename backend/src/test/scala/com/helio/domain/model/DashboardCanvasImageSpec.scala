package com.helio.domain.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2083 D1: the `image` kind of [[DashboardCanvas]]: strict decode naming the field, bare canonical UUID, lenient read. */
class DashboardCanvasImageSpec extends AnyWordSpec with Matchers {

  private val id = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90"

  private def image(extra: String = "", fit: String = "\"cover\"", uploadId: String = s"\"$id\""): JsValue =
    s"""{"kind":"image","uploadId":$uploadId,"fit":$fit$extra}""".parseJson

  "DashboardCanvas.decode (image)" should {
    "accept a canonical lowercase UUID with cover and contain" in {
      DashboardCanvas.decode(image()) shouldBe Right(DashboardCanvas.Image(id, "cover"))
      DashboardCanvas.decode(image(fit = "\"contain\"")) shouldBe Right(DashboardCanvas.Image(id, "contain"))
    }

    "round-trip through encode with exactly kind, uploadId and fit" in {
      val encoded = DashboardCanvas.encode(DashboardCanvas.Image(id, "contain"))
      encoded.fields.keySet shouldBe Set("kind", "uploadId", "fit")
      DashboardCanvas.decode(encoded) shouldBe Right(DashboardCanvas.Image(id, "contain"))
    }

    "reject an unknown fit naming fit" in {
      DashboardCanvas.decode(image(fit = "\"stretch\"")).left.getOrElse("") should include("fit")
    }

    "reject a non-UUID, a URL, an upper-case id and a non-string uploadId naming uploadId" in {
      Seq("\"not-a-uuid\"", s"\"/api/uploads/image/$id\"", s"\"${id.toUpperCase}\"", "\"\"", "7", "null").foreach { bad =>
        withClue(bad) { DashboardCanvas.decode(image(uploadId = bad)).left.getOrElse("") should include("uploadId") }
      }
    }

    "reject an unknown key naming it" in {
      DashboardCanvas.decode(image(extra = ""","url":"http://x"""")).left.getOrElse("") should include("url")
    }

    "reject a missing field naming it" in {
      DashboardCanvas.decode(s"""{"kind":"image","fit":"cover"}""".parseJson).left.getOrElse("") should include("uploadId")
      DashboardCanvas.decode(s"""{"kind":"image","uploadId":"$id"}""".parseJson).left.getOrElse("") should include("fit")
    }

    "read leniently: a stored image canvas with a bad id reads as absent, a good one as the image" in {
      DashboardCanvas.decodeLenient(image(uploadId = "\"nope\"")) shouldBe None
      DashboardCanvas.decodeLenient(image()) shouldBe Some(DashboardCanvas.Image(id, "cover"))
    }
  }
}
