package com.helio.services.security

import org.scalatest.OptionValues
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1859 D9: the sanitizer is the only thing between a browser's (untrusted) report and the log line. Every value of
 *  the result is from a fixed set or a rebuilt origin. */
class CspReportSanitizerSpec extends AnyWordSpec with Matchers with OptionValues {

  private val Token = "SECRET-TOKEN-9f3a"

  private def report(fields: (String, JsValue)*): String =
    JsObject("csp-report" -> JsObject(fields: _*)).compactPrint
  private def s(v: String): JsValue = JsString(v)

  private val chrome = report(
    "document-uri" -> s("https://helioapp.dev/dashboards/abc/panels?token=" + Token),
    "referrer"     -> s("https://elsewhere.example/?r=" + Token),
    "violated-directive" -> s("img-src"),
    "effective-directive" -> s("img-src"),
    "original-policy" -> s("default-src 'self'; report-uri https://x/" + Token),
    "disposition" -> s("report"),
    "blocked-uri" -> s("https://img.example.com:8443/a/b.png?sig=" + Token + "#frag"),
    "source-file" -> s("https://helioapp.dev/assets/index.js?" + Token),
    "script-sample" -> s(Token)
  )

  "sanitize" should {
    "keep a known directive, the blocked origin, a route pattern and the disposition" in {
      val line = CspReportSanitizer.sanitize(chrome).value
      line.directive shouldBe "img-src"
      line.blocked shouldBe "https://img.example.com:8443"
      line.route shouldBe "/dashboards/:dashboardId/panels"
      line.disposition shouldBe "report"
      line.likelySource shouldBe "page"
    }

    "never carry the token in any field, however it is placed" in {
      val tokenEverywhere = report(
        "document-uri" -> s("https://helioapp.dev/" + Token + "?q=" + Token + "#" + Token),
        "referrer" -> s(Token),
        "violated-directive" -> s(Token),
        "effective-directive" -> s(Token),
        "original-policy" -> s(Token),
        "disposition" -> s(Token),
        // The blocked ORIGIN (scheme and host) is the one thing the owner ruling lets a log line carry, so the host here is
        // token-free: the user info, path, query and fragment are where the token sits, and none of them may survive.
        "blocked-uri" -> s("https://user:" + Token + "@host.example/" + Token + "?" + Token + "#" + Token),
        "source-file" -> s("https://" + Token + ".example/" + Token),
        "script-sample" -> s(Token)
      )
      val line = CspReportSanitizer.sanitize(tokenEverywhere).value
      List(line.directive, line.blocked, line.route, line.disposition, line.likelySource).foreach { v =>
        v.toLowerCase should not include Token.toLowerCase
      }
      line.blocked shouldBe "https://host.example"
      line.directive shouldBe "other"
      line.route shouldBe "other"
      line.disposition shouldBe "other"
    }

    "sanitize a real Chromium report (the seam fixture the browser spec compares its live report with)" in {
      val real = Files.readString(Paths.get("../shared-test-fixtures/csp-reports/chromium-inline-script-report.json"))
      CspReportSanitizer.sanitize(real).value shouldBe CspReportLine("script-src-elem", "inline", "/login", "report", "page")
    }

    "drop user info, path, query and fragment from a blocked URL" in {
      val line = CspReportSanitizer
        .sanitize(report("effective-directive" -> s("connect-src"), "blocked-uri" -> s("wss://u:p@Api.Example.com/x?y#z")))
        .value
      line.blocked shouldBe "wss://api.example.com"
    }

    "log a keyword for inline, eval and data" in {
      for (kw <- List("inline", "eval", "wasm-eval", "data", "blob"))
        CspReportSanitizer.sanitize(report("effective-directive" -> s("script-src"), "blocked-uri" -> s(kw))).value.blocked shouldBe kw
      CspReportSanitizer.sanitize(report("effective-directive" -> s("img-src"), "blocked-uri" -> s("data:image/png;base64,AAAA" + Token))).value.blocked shouldBe "data"
    }

    "reject a host with control characters or odd characters" in {
      for (bad <- List("https://ho\nst.example/", "https://ho st.example/", "https://exa\u0000mple.com/", "https://ex_ample.com/"))
        CspReportSanitizer.sanitize(report("effective-directive" -> s("img-src"), "blocked-uri" -> s(bad))).value.blocked shouldBe "other"
    }

    "cap the host at 253 characters" in {
      val host = ("a" * 63 + ".") * 4 + "com"
      CspReportSanitizer.sanitize(report("effective-directive" -> s("img-src"), "blocked-uri" -> s(s"https://$host/"))).value.blocked shouldBe "other"
    }

    "take the first word of violated-directive when effective-directive is absent" in {
      CspReportSanitizer.sanitize(report("violated-directive" -> s("script-src-elem 'self' 'sha256-x'"))).value.directive shouldBe "script-src-elem"
    }

    "mark a browser extension as the likely source, from a URL or a bare scheme" in {
      for (b <- List("chrome-extension://abcdef/x.js", "chrome-extension", "moz-extension://u/y", "safari-web-extension://z"))
        withClue(b) {
          val line = CspReportSanitizer.sanitize(report("effective-directive" -> s("script-src"), "blocked-uri" -> s(b))).value
          line.likelySource shouldBe "extension"
          line.blocked should (startWith("chrome-extension") or startWith("moz-extension") or startWith("safari-web-extension"))
          line.blocked should not include "abcdef"
        }
      CspReportSanitizer
        .sanitize(report("effective-directive" -> s("script-src"), "blocked-uri" -> s("inline"), "source-file" -> s("moz-extension://u/c.js")))
        .value
        .likelySource shouldBe "extension"
    }

    "name the document of a service worker report" in {
      CspReportSanitizer.sanitize(report("document-uri" -> s("https://helioapp.dev/sw.js"), "effective-directive" -> s("connect-src"))).value.route shouldBe "/sw.js"
    }

    "read other routes as other" in {
      CspReportSanitizer.sanitize(report("document-uri" -> s("https://helioapp.dev/not/a/route"), "effective-directive" -> s("img-src"))).value.route shouldBe "other"
      CspReportSanitizer.sanitize(report("document-uri" -> s("not a uri %%"), "effective-directive" -> s("img-src"))).value.route shouldBe "other"
    }

    "return nothing for a body that is not a report" in {
      for (body <- List("", "not json", "[]", "{}", """{"csp-report": 5}""", """{"csp-report": {}}""", "{" * 5000))
        withClue(body.take(20)) { CspReportSanitizer.sanitize(body) shouldBe None }
    }
  }
}
