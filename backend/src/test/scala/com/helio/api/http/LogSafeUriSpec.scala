package com.helio.api.http

import org.apache.pekko.http.scaladsl.model.Uri
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1861: `LogSafeUri.render` keeps method, path and parameter names, masks every value, and never throws. */
class LogSafeUriSpec extends AnyWordSpec with Matchers {

  private def render(raw: String): String = {
    val i = raw.indexOf('?')
    // `withRawQueryString` takes the query verbatim (Relaxed), so a query a strict parse would refuse still reaches the renderer.
    if (i < 0) LogSafeUri.render("GET", Uri(raw))
    else LogSafeUri.render("GET", Uri(raw.take(i)).withRawQueryString(raw.drop(i + 1), Uri.ParsingMode.Relaxed))
  }
  private val M = LogSafeUri.Mask

  "LogSafeUri.render" should {
    "render a uri with no query as method and path" in {
      render("http://h/api/x") shouldBe "GET /api/x"
      render("http://h/api/x?") shouldBe "GET /api/x"
    }
    "mask the value of one parameter and keep its name" in {
      render("http://h/api/x?token=secret-1") shouldBe s"GET /api/x?token=$M"
    }
    "mask every value of several and repeated parameters" in {
      val out = render("http://h/api/x?code=c1&state=s1&state=s2&limit=5")
      out shouldBe s"GET /api/x?code=$M&state=$M&state=$M&limit=$M"
      List("c1", "s1", "s2").foreach(v => out should not include v)
    }
    "mask an encoded value" in {
      render("http://h/api/x?token=a%20b%2Fc") shouldBe s"GET /api/x?token=$M"
    }
    "mask the whole query when a pair is malformed, without throwing" in {
      render("http://h/api/x?token=%25zz") shouldBe s"GET /api/x?token=$M"
      render("http://h/api/x?a=1&&b=2") shouldBe s"GET /api/x?$M"
      render("http://h/api/x?secretvalue") shouldBe s"GET /api/x?$M"
      render("http://h/api/x?=secretvalue") shouldBe s"GET /api/x?$M"
      render("http://h/api/x?sec%20ret=1") shouldBe s"GET /api/x?$M"
      List("http://h/api/x?secretvalue", "http://h/api/x?=secretvalue").foreach(u => render(u) should not include "secretvalue")
    }
    "never leak a value whose name contains odd characters" in {
      render("http://h/api/x?to%20ken=secretvalue") should not include "secretvalue"
    }
  }
}
