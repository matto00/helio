package com.helio.api.routes.auth

import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, Cookie, HttpCookie, RawHeader, SameSite, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api._
import com.helio.api.http.{AuthDirectives, CookieConfig}
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.URI
import java.net.URLDecoder

/** HEL-1857: the OAuth state is bound to the browser that started it (a cookie only that browser holds), and the start
 *  endpoint and the legacy redirect set it. The token exchange is observed only through [[GoogleOAuthRoutesSupport]]. */
class GoogleOAuthBindingRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with BeforeAndAfterAll
    with GoogleOAuthRoutesSupport {

  private val CookieName = "helio_oauth_binding"
  private val BadState   = "Invalid or missing OAuth state parameter"

  private final case class Started(state: String, url: String, cookie: Option[HttpCookie], noStore: Boolean)

  private def csrf: RawHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  private def bindingOf(hs: Seq[HttpHeader]): Option[HttpCookie] =
    hs.collectFirst { case `Set-Cookie`(c) if c.name == CookieName => c }

  private def queryOf(url: String): Map[String, String] =
    URI.create(url).getRawQuery.split("&").map(_.split("=", 2)).map(p => p(0) -> URLDecoder.decode(p(1), "UTF-8")).toMap

  private def start(route: Route): Started =
    Post("/api/auth/google/start").addHeader(csrf) ~> route ~> check {
      status shouldBe StatusCodes.OK
      val url = responseAs[JsObject].fields("authorizationUrl").convertTo[String]
      Started(queryOf(url)("state"), url, bindingOf(headers), header[`Cache-Control`].exists(_.value.contains("no-store")))
    }

  private def legacy(route: Route): (String, Option[HttpCookie]) =
    Get("/api/auth/google") ~> route ~> check {
      status shouldBe StatusCodes.Found
      (header("Location").map(_.value()).getOrElse(""), bindingOf(headers))
    }

  private def callback(route: Route, state: String, nonce: Option[String]): (Int, String, Boolean) = {
    val base = Get(s"/api/auth/google/callback?code=c&state=$state")
    val req  = nonce.fold(base)(n => base.addHeader(Cookie(CookieName -> n)))
    req ~> route ~> check { (status.intValue, responseAs[String], headers.exists { case `Set-Cookie`(c) => c.name == "helio_session"; case _ => false }) }
  }

  "POST /api/auth/google/start" should {
    "answer 200 with an S256 consent URL, no-store and a binding cookie" in {
      cleanDb()
      val s = start(recordingRoutes())
      s.url should startWith("https://accounts.google.com/o/oauth2/v2/auth?")
      val q = queryOf(s.url)
      q("code_challenge_method") shouldBe "S256"
      q("code_challenge").length shouldBe 43
      s.noStore shouldBe true
      s.cookie.map(_.value.length).getOrElse(0) should be >= 22 // 128 bits, base64url
    }
  }

  "GET /api/auth/google (legacy redirect)" should {
    "set the binding cookie and carry the S256 challenge" in {
      cleanDb()
      val (location, cookie) = legacy(recordingRoutes())
      cookie should not be empty
      queryOf(location)("code_challenge_method") shouldBe "S256"
      queryOf(location).get("code_challenge") should not be empty
    }
  }

  "GET /api/auth/google/callback binding" should {
    "accept the browser that started the flow and exchange once" in {
      cleanDb(); exchanges.clear()
      val route = recordingRoutes()
      val s     = start(route)
      val (code, _, session) = callback(route, s.state, s.cookie.map(_.value))
      code shouldBe 200
      session shouldBe true
      exchanges.size shouldBe 1
    }

    "refuse a callback with no binding cookie: 400, no exchange, no session, state still usable" in {
      cleanDb(); exchanges.clear()
      val route = recordingRoutes()
      val s     = start(route)
      val (code, body, session) = callback(route, s.state, None)
      code shouldBe 400
      body should include(BadState)
      session shouldBe false
      exchanges.size shouldBe 0
      callback(route, s.state, s.cookie.map(_.value))._1 shouldBe 200
    }

    "refuse a binding cookie from a different start or legacy kickoff" in {
      cleanDb(); exchanges.clear()
      val route = recordingRoutes()
      val a     = start(route)
      val b     = start(route)
      val (code, body, session) = callback(route, a.state, b.cookie.map(_.value))
      code shouldBe 400
      body should include(BadState)
      session shouldBe false
      val (_, legacyCookie) = legacy(route)
      callback(route, a.state, legacyCookie.map(_.value))._1 shouldBe 400
      exchanges.size shouldBe 0
      callback(route, a.state, a.cookie.map(_.value))._1 shouldBe 200
    }
  }

  "the binding cookie attributes (HEL-1857 D4)" should {
    "be HttpOnly; Secure; SameSite=None; Max-Age=300; Path=/api/auth/google under COOKIE_SECURE=true" in {
      cleanDb()
      val route = recordingRoutes(cookieConfig = CookieConfig(secure = true))
      Seq(start(route).cookie, legacy(route)._2).foreach { c =>
        val cookie = c.getOrElse(fail("no binding cookie"))
        cookie.httpOnly shouldBe true
        cookie.secure shouldBe true
        cookie.sameSite shouldBe Some(SameSite.None)
        cookie.maxAge shouldBe Some(300L)
        cookie.path shouldBe Some("/api/auth/google")
        cookie.toString should include("SameSite=None")
      }
    }

    "be HttpOnly; SameSite=Lax without Secure under COOKIE_SECURE unset" in {
      cleanDb()
      val cookie = start(recordingRoutes(cookieConfig = CookieConfig(secure = false))).cookie.getOrElse(fail("no binding cookie"))
      cookie.httpOnly shouldBe true
      cookie.secure shouldBe false
      cookie.sameSite shouldBe Some(SameSite.Lax)
      cookie.maxAge shouldBe Some(300L)
      cookie.path shouldBe Some("/api/auth/google")
    }
  }
}
