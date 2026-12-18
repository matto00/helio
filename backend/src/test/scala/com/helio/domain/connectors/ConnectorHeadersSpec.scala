package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1717 task 4.1: every D1/D2 rule of `ConnectorHeaders.validate`. A refusal names the header and never echoes its value. */
class ConnectorHeadersSpec extends AnyWordSpec with Matchers {

  private def cfg(headers: JsValue, extra: (String, JsValue)*): JsObject =
    JsObject(Map("defaultHeaders" -> headers) ++ extra)

  private def hs(pairs: (String, String)*): JsObject = JsObject(pairs.map { case (k, v) => k -> JsString(v) }: _*)

  private def refusal(config: JsObject): String = {
    val r = ConnectorHeaders.validate(config)
    withClue(s"expected a refusal for $config: ") { r.isLeft shouldBe true }
    r.left.toOption.get
  }

  private def accepted(config: JsObject): JsObject = {
    val r = ConnectorHeaders.validate(config)
    withClue(s"expected acceptance of $config: $r ") { r.isRight shouldBe true }
    r.toOption.get
  }

  "ConnectorHeaders.validate" should {
    "leave a config without defaultHeaders unchanged" in {
      val c = JsObject("authType" -> JsString("none"))
      accepted(c) shouldBe c
    }

    "accept an empty object and valid headers, keeping the other config keys" in {
      accepted(cfg(JsObject.empty, "authType" -> JsString("bearer"))).fields("authType") shouldBe JsString("bearer")
      val out = accepted(cfg(hs("apollo-require-preflight" -> "true", "X-Team" -> "a")))
      out.fields("defaultHeaders") shouldBe hs("apollo-require-preflight" -> "true", "X-Team" -> "a")
    }

    "trim leading and trailing spaces of a value before storing it" in {
      accepted(cfg(hs("X-A" -> "  padded value  "))).fields("defaultHeaders") shouldBe hs("X-A" -> "padded value")
    }

    "refuse a value that is not an object of string to string, naming the field" in {
      refusal(cfg(JsArray(JsString("x")))) should include("defaultHeaders")
      refusal(cfg(JsString("x"))) should include("defaultHeaders")
      refusal(cfg(JsNull)) should include("defaultHeaders")
      val msg = refusal(cfg(JsObject("X-N" -> JsNumber(1))))
      msg should include("X-N")
    }

    "refuse an empty name and a name that is not an RFC 9110 token" in {
      refusal(cfg(hs("" -> "v"))) should include("name")
      refusal(cfg(hs("   " -> "v"))) should include("name")
      List("Bad Name", "Bad:Name", "Bad\"Name", "Bad(Name)", "Bad/Name", "Bad\tName", "Näme").foreach { n =>
        withClue(n) { refusal(cfg(hs(n -> "v"))) should include(n) }
      }
      accepted(cfg(hs("!#$%&'*+-.^_`|~09azAZ" -> "v")))
    }

    "refuse a name over 64 characters and accept exactly 64" in {
      val long = "X" * 65
      refusal(cfg(hs(long -> "v"))) should include(long)
      accepted(cfg(hs(("X" * 64) -> "v")))
    }

    "refuse CR, LF and NUL in a value, naming the header and never the value" in {
      List("ok\r\nX-Evil: 1", "a\nb", "a\rb", "a\u0000b").foreach { v =>
        val msg = refusal(cfg(hs("X-A" -> v)))
        msg should include("X-A")
        msg should not include v
      }
    }

    "refuse a value over 2048 characters and accept exactly 2048" in {
      val msg = refusal(cfg(hs("X-A" -> ("v" * 2049))))
      msg should include("X-A")
      msg should not include ("v" * 2049)
      accepted(cfg(hs("X-A" -> ("v" * 2048))))
    }

    "refuse more than 20 headers and accept exactly 20" in {
      val twentyOne = hs((1 to 21).map(i => s"X-H$i" -> "v"): _*)
      refusal(cfg(twentyOne)) should include("20")
      accepted(cfg(hs((1 to 20).map(i => s"X-H$i" -> "v"): _*)))
    }

    "refuse two names that are equal ignoring case" in {
      val msg = refusal(cfg(JsObject("X-Team" -> JsString("a"), "x-team" -> JsString("b"))))
      msg.toLowerCase should include("x-team")
    }

    "refuse every reserved name, in any case, and name it" in {
      val reserved = List(
        "Authorization", "Proxy-Authorization", "Cookie", "Host", "Content-Length", "Transfer-Encoding", "Connection",
        "Upgrade", "TE", "Keep-Alive", "Proxy-Connection", "Trailer", "Expect"
      )
      reserved.foreach { n =>
        withClue(n) {
          refusal(cfg(hs(n -> "v-secret-value"))) should include(n)
          val swapped = n.toUpperCase
          refusal(cfg(hs(swapped -> "v-secret-value"))) should include(swapped)
          refusal(cfg(hs(n.toLowerCase -> "v-secret-value"))) should not include "v-secret-value"
        }
      }
    }

    "point an Authorization refusal at the api_key alternative" in {
      refusal(cfg(hs("authorization" -> "Bearer other"), "authType" -> JsString("bearer"))).toLowerCase should include("api_key")
    }

    "refuse the apiKeyName of an api_key connector placed in a header, but not for a query placement or another auth type" in {
      val header = Seq("authType" -> JsString("api_key"), "apiKeyName" -> JsString("X-Api-Key"), "apiKeyPlacement" -> JsString("header"))
      refusal(cfg(hs("x-api-key" -> "v"), header: _*)) should include("x-api-key")
      val query = Seq("authType" -> JsString("api_key"), "apiKeyName" -> JsString("X-Api-Key"), "apiKeyPlacement" -> JsString("query"))
      accepted(cfg(hs("x-api-key" -> "v"), query: _*))
      accepted(cfg(hs("x-api-key" -> "v"), "authType" -> JsString("bearer"), "apiKeyName" -> JsString("X-Api-Key")))
    }

    "never show the internal defaultHeaders key in a per-header refusal (the UI shows the text as is)" in {
      List(
        hs("Bad Name" -> "v"), hs("X-A" -> "a\nb"), hs("X-A" -> ("v" * 2049)), hs("Authorization" -> "v"),
        hs("Content-Type" -> "garbage"), hs(("X" * 65) -> "v"), JsObject("X-N" -> JsNumber(1)), hs("" -> "v")
      ).foreach(h => withClue(h) { refusal(cfg(h)) should not include "defaultHeaders" })
      refusal(cfg(JsObject("X-T" -> JsString("a"), "x-t" -> JsString("b")))) should not include "defaultHeaders"
    }

    "refuse a Content-Type whose parameter has no value, such as application/json; charset" in {
      refusal(cfg(hs("Content-Type" -> "application/json; charset"))) should include("Content-Type")
    }

    "accept a Content-Type that parses and refuse one that does not" in {
      accepted(cfg(hs("Content-Type" -> "application/json")))
      accepted(cfg(hs("content-type" -> "application/vnd.api+json; charset=utf-8")))
      val msg = refusal(cfg(hs("Content-Type" -> "garbage")))
      msg should include("Content-Type")
    }
  }
}
