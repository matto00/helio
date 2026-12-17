package com.helio.api.routes.security

import com.helio.services.security.CspReportLogger
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonLogCapture
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, HttpCookiePair, RawHeader, Referer, `User-Agent`}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._

/** HEL-1859 D8/D9: the public report endpoint. It answers 204 to everything it accepts or ignores, logs only sanitized
 *  values, and a token placed in EVERY field of the request (body, URL, cookie, headers) appears in NO log output of the
 *  request: the capture is on the root logger, not only on the new logger. */
class CspReportRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private val Token = "SECRET-TOKEN-9f3a"
  private val CspType = ContentType(MediaType.customWithFixedCharset("application", "csp-report", HttpCharsets.`UTF-8`))
  private val now = new AtomicLong(0L)
  private def routeWith(readTimeout: FiniteDuration = 5.seconds) =
    new CspReportRoutes(new CspReportLogger(() => now.get), readTimeout = readTimeout).routes

  private def body(marker: String, extra: (String, JsValue)*): String =
    JsObject(
      "csp-report" -> JsObject(
        Map(
          "document-uri"        -> JsString("https://helioapp.dev/home?x=" + Token),
          "effective-directive" -> JsString("img-src"),
          "violated-directive"  -> JsString("img-src"),
          "blocked-uri"         -> JsString(s"https://$marker.example.com/p?q=$Token"),
          "disposition"         -> JsString("report")
        ) ++ extra
      )
    ).compactPrint

  private def post(entityBody: String, ct: ContentType = CspType, path: String = "/api/csp-reports") =
    HttpRequest(HttpMethods.POST, path, entity = HttpEntity(ct, ByteString(entityBody)))

  private def violationLines(out: String, marker: String) =
    JsonLogCapture.jsonLines(out).filter(l => l.toString.contains("csp_violation") && l.toString.contains(marker))

  "POST /api/csp-reports" should {
    "answer 204 with no body and log one sanitized line" in JsonLogCapture.withCapture("ROOT") { out =>
      Fixture.run(post(body("ok-1"))) { r =>
        r.status shouldBe StatusCodes.NoContent
        r.entity.isKnownEmpty() shouldBe true
      }
      val lines = violationLines(out(), "ok-1.example.com")
      lines should have size 1
      lines.head.fields("cspRoute").toString should include("/home")
      lines.head.fields("cspBlocked").toString should include("https://ok-1.example.com")
    }

    "never log the token, whatever field carries it, in ANY log output of the request" in JsonLogCapture.withCapture("ROOT") { out =>
      val req = post(
        body("tok-1", "referrer" -> JsString(Token), "script-sample" -> JsString(Token), "source-file" -> JsString("https://h/" + Token), "original-policy" -> JsString(Token)),
        path = "/api/csp-reports?t=" + Token
      ).withHeaders(
        Cookie(HttpCookiePair("helio_session", Token)),
        RawHeader("X-Helio-Requested-With", Token),
        RawHeader("X-Share-Token", Token),
        RawHeader("X-Forwarded-For", "203.0.113.77"),
        Referer(Uri("https://helioapp.dev/dashboards/a/panels?token=" + Token)),
        `User-Agent`("Agent/" + Token),
        RawHeader("Origin", "https://helioapp.dev")
      )
      Fixture.run(req)(_.status shouldBe StatusCodes.NoContent)
      val all = out()
      all should include("tok-1.example.com")
      all.toLowerCase should not include Token.toLowerCase // the sanitizer lower-cases hosts: compare without case
      all should not include "203.0.113.77"
      all should not include "Agent/"
    }

    "answer 204 and log nothing for every ignored input" in JsonLogCapture.withCapture("ROOT") { out =>
      val cases = List(
        "wrong type" -> post(body("ign-1"), ContentTypes.`application/json`),
        "text" -> post(body("ign-1"), ContentTypes.`text/plain(UTF-8)`),
        "bad json" -> post("{not json ign-1"),
        "missing report" -> post("""{"other":"ign-1"}"""),
        "empty" -> post(""),
        "too large" -> post(body("ign-1", "original-policy" -> JsString("x" * (17 * 1024))))
      )
      cases.foreach { case (name, req) =>
        withClue(name) { Fixture.run(req)(_.status shouldBe StatusCodes.NoContent) }
      }
      violationLines(out(), "ign-1") shouldBe empty
    }

    "answer 204 for no Origin, a null Origin and a foreign Origin" in JsonLogCapture.withCapture("ROOT") { out =>
      val origins = List(None, Some(RawHeader("Origin", "null")), Some(RawHeader("Origin", "https://evil.example")))
      origins.zipWithIndex.foreach { case (o, i) =>
        val req = post(body(s"org-$i"))
        Fixture.run(o.fold(req)(h => req.withHeaders(h)))(_.status shouldBe StatusCodes.NoContent)
      }
      (0 to 2).foreach(i => violationLines(out(), s"org-$i.example.com") should have size 1)
    }

    "ignore a session cookie without the CSRF header (no authentication is read)" in JsonLogCapture.withCapture("ROOT") { out =>
      Fixture.run(post(body("csrf-1")).withHeaders(Cookie(HttpCookiePair("helio_session", "x"))))(_.status shouldBe StatusCodes.NoContent)
      violationLines(out(), "csrf-1.example.com") should have size 1
    }

    "give up on a body that never finishes, with 204" in JsonLogCapture.withCapture("ROOT") { out =>
      val slow = HttpRequest(
        HttpMethods.POST,
        "/api/csp-reports",
        entity = HttpEntity.Chunked.fromData(CspType, Source.single(ByteString("{\"csp-report\":")).concat(Source.maybe[ByteString]))
      )
      Fixture.run(slow, routeWith(300.millis))(_.status shouldBe StatusCodes.NoContent)
      violationLines(out(), "slow") shouldBe empty
    }

    "not answer GET" in {
      Get("/api/csp-reports") ~> routeWith() ~> check { handled shouldBe false }
    }

    "log 60 lines of 1,000 reports in a minute, one budget-reached line, and answer 204 to all" in JsonLogCapture.withCapture("ROOT") { out =>
      now.set(10L * 60 * 1000)
      val route = routeWith()
      (1 to 1000).foreach(_ => Post("/api/csp-reports", HttpEntity(CspType, body("flood-2"))) ~> route ~> check(status shouldBe StatusCodes.NoContent))
      violationLines(out(), "flood-2.example.com") should have size 60
      JsonLogCapture.jsonLines(out()).count(_.toString.contains("csp_violation_budget_reached")) should be >= 1
    }
  }

  private object Fixture {
    def run[T](req: HttpRequest, route: Route = routeWith())(assertion: HttpResponse => T): T =
      req ~> route ~> check(assertion(response))
  }
}
