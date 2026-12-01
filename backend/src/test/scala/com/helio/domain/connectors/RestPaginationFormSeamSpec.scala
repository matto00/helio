package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.file.{Files, Paths}

/** HEL-1899 D4: `shared-test-fixtures/rest-pagination-form.json` is asserted here on `RestPagination.parse`/`toJson`
 *  and in `restPagination.seam.test.ts` on the web form's composer/validator, so the add-source form cannot send a
 *  paging config the server rejects, or hold back one it accepts. */
class RestPaginationFormSeamSpec extends AnyWordSpec with Matchers {

  private val fixture = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/rest-pagination-form.json"))).asJsObject
  private val cases   = fixture.fields("cases").asInstanceOf[JsArray].elements.map(_.asJsObject.fields)
  private val limits  = fixture.fields("limits").asJsObject.fields.view.mapValues(_.asJsObject.fields).toMap

  private def int(v: JsValue): Int = v.asInstanceOf[JsNumber].value.toIntExact

  "the shared paging fixture" should {
    "carry the limits RestPagination enforces" in {
      int(limits("maxRequests")("min")) shouldBe 1
      int(limits("maxRequests")("max")) shouldBe RestPagination.MaxMaxRequests
      int(limits("maxRequests")("default")) shouldBe RestPagination.DefaultMaxRequests
    }

    "have its other limits proven by the parser at each edge" in {
      def accepts(style: String, key: String, v: Int, extra: (String, JsValue)*) =
        RestPagination.parse(JsObject(Map("style" -> JsString(style), key -> JsNumber(v)) ++ extra)).isRight
      for ((style, key, extra) <- Seq(
             ("page", "startPage", Seq.empty[(String, JsValue)]),
             ("page", "pageSize", Seq.empty[(String, JsValue)]),
             ("offset", "limit", Seq.empty[(String, JsValue)])
           )) {
        val lo = int(limits(key)("min")); val hi = int(limits(key)("max"))
        withClue(s"$key min")   { accepts(style, key, lo, extra: _*) shouldBe true }
        withClue(s"$key min-1") { accepts(style, key, lo - 1, extra: _*) shouldBe false }
        withClue(s"$key max")   { accepts(style, key, hi, extra: _*) shouldBe true }
        withClue(s"$key max+1") { accepts(style, key, hi + 1, extra: _*) shouldBe false }
      }
    }

    "agree with the server on every case" in {
      cases should not be empty
      cases.foreach { c =>
        val name   = c("name").convertTo[String]
        val expect = c("expect").asJsObject.fields
        withClue(name) {
          expect.get("wire") match {
            case Some(JsNull)  => () // no pagination key is sent, so there is nothing for the parser to see
            case Some(wire) =>
              val parsed = RestPagination.parse(wire)
              parsed.isRight shouldBe true
              RestPagination.toJson(parsed.toOption.get) shouldBe wire
            case None =>
              expect.get("wireIfSent").foreach { sent =>
                val parsed = RestPagination.parse(sent)
                parsed.isLeft shouldBe true
                parsed.left.toOption.get should include(s"pagination.${expect("errorField").convertTo[String]}")
              }
          }
        }
      }
    }
  }
}
