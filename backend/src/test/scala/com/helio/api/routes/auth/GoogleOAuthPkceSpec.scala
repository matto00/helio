package com.helio.api.routes.auth

import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, HttpCookie, RawHeader, SameSite, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api._
import com.helio.api.http.{AuthDirectives, CookieConfig}
import com.helio.domain.model.{UserId, UserMfa}
import com.helio.services.auth.{EmailVerificationStates, MfaService}
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.{URI, URLDecoder}
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import scala.concurrent.Future

/** HEL-1857 task 1.3: PKCE S256 on the Google leg, and the binding cookie is cleared on every response the callback route
 *  completes itself. Uses the issued state's own verifier and nonce, so it is compile-red until the store returns them. */
class GoogleOAuthPkceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with BeforeAndAfterAll
    with GoogleOAuthRoutesSupport {

  private val CookieName = "helio_oauth_binding"
  private val secureCfg  = CookieConfig(secure = true)

  private def s256(verifier: String): String =
    Base64.getUrlEncoder.withoutPadding.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)))

  private def query(url: String): Map[String, String] =
    URI.create(url).getRawQuery.split("&").map(_.split("=", 2)).map(p => p(0) -> URLDecoder.decode(p(1), "UTF-8")).toMap

  private def bindingOf(hs: Seq[HttpHeader]): Option[HttpCookie] = hs.collectFirst { case `Set-Cookie`(c) if c.name == CookieName => c }

  private def callback(route: Route, state: String, nonce: Option[String], q: String = "code=the-code"): (Int, Option[HttpCookie]) = {
    val base = Get(s"/api/auth/google/callback?$q&state=$state")
    val req  = nonce.fold(base)(n => base.addHeader(Cookie(CookieName -> n)))
    req ~> route ~> check { (status.intValue, bindingOf(headers)) }
  }

  private def assertCleared(cookie: Option[HttpCookie], label: String): Unit = withClue(s"$label: ") {
    val c = cookie.getOrElse(fail("no clearing Set-Cookie for the binding cookie"))
    c.maxAge shouldBe Some(0L)
    c.path shouldBe Some("/api/auth/google")
    c.httpOnly shouldBe true
    c.secure shouldBe true
    c.sameSite shouldBe Some(SameSite.None)
  }

  "the consent URL" should {
    "carry a code_challenge equal to base64url(SHA-256(stored verifier))" in {
      cleanDb()
      val route = recordingRoutes()
      Post("/api/auth/google/start").addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)) ~> route ~> check {
        val q        = query(responseAs[JsObject].fields("authorizationUrl").convertTo[String])
        val verifier = await(db.run(sql"SELECT code_verifier FROM oauth_states WHERE state = ${q("state")}".as[String].head))
        verifier.length shouldBe 43
        q("code_challenge_method") shouldBe "S256"
        q("code_challenge") shouldBe s256(verifier)
      }
    }
  }

  "the token exchange" should {
    "receive the verifier stored for that state" in {
      cleanDb(); exchanges.clear()
      val issued = await(oauthStateStore.issue())
      val route  = recordingRoutes(cookieConfig = secureCfg)
      callback(route, issued.state, Some(issued.bindingNonce))._1 shouldBe 200
      exchanges.size shouldBe 1
      exchanges.peek() shouldBe (("the-code", issued.codeVerifier))
    }
  }

  "every callback response the route completes itself" should {
    "clear the binding cookie: success, access_denied, error, missing code, bad state, 403, 409, 502 and 500" in {
      cleanDb()
      def fresh = await(oauthStateStore.issue())

      val ok = fresh
      assertCleared(callback(recordingRoutes(cookieConfig = secureCfg), ok.state, Some(ok.bindingNonce))._2, "success")

      val denied = fresh
      val (c1, k1) = callback(recordingRoutes(cookieConfig = secureCfg), denied.state, Some(denied.bindingNonce), "error=access_denied")
      c1 shouldBe 400; assertCleared(k1, "access_denied")

      val oerr = fresh
      val (c2, k2) = callback(recordingRoutes(cookieConfig = secureCfg), oerr.state, Some(oerr.bindingNonce), "error=server_error")
      c2 shouldBe 400; assertCleared(k2, "oauth error")

      val nocode = fresh
      val (c3, k3) = callback(recordingRoutes(cookieConfig = secureCfg), nocode.state, Some(nocode.bindingNonce), "x=1")
      c3 shouldBe 400; assertCleared(k3, "missing code")

      val (c4, k4) = callback(recordingRoutes(cookieConfig = secureCfg), "unknown-state", Some("unknown-nonce"))
      c4 shouldBe 400; assertCleared(k4, "bad state")

      val (c5, k5) = callback(recordingRoutes(cookieConfig = secureCfg), "unknown-state", None)
      c5 shouldBe 400; assertCleared(k5, "no cookie")

      val unverified = fresh
      val noEmail    = GoogleProfile("google-sub-pkce-403", None, Some("No Email"), None)
      val (c6, k6)   = callback(recordingRoutes(profile = noEmail, cookieConfig = secureCfg), unverified.state, Some(unverified.bindingNonce))
      c6 shouldBe 403; assertCleared(k6, "403")

      await(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), 'pkce-shared@example.test', 'x')"))
      val clash   = fresh
      val clashP  = stubProfile("google-sub-pkce-409", "pkce-shared@example.test", Some(JsBoolean(true)))
      val (c7, k7) = callback(recordingRoutes(profile = clashP, cookieConfig = secureCfg), clash.state, Some(clash.bindingNonce))
      c7 shouldBe 409; assertCleared(k7, "409")

      val bad = fresh
      val (c8, k8) = callback(
        recordingRoutes(cookieConfig = secureCfg, exchange = Future.failed(new RuntimeException("Google token exchange failed: 400 Bad Request"))),
        bad.state, Some(bad.bindingNonce)
      )
      c8 shouldBe 502; assertCleared(k8, "502")

      val boom = fresh
      val (c9, k9) = callback(
        recordingRoutes(cookieConfig = secureCfg, exchange = Future.failed(new RuntimeException("unexpected"))),
        boom.state, Some(boom.bindingNonce)
      )
      c9 shouldBe 500; assertCleared(k9, "500")
    }

    "clear the binding cookie on an MFA-required response, without a session cookie" in {
      cleanDb()
      val profile = stubProfile("google-sub-pkce-mfa", "pkce-mfa@example.test", Some(JsBoolean(true)), Some("Mfa"))
      val first   = await(oauthStateStore.issue())
      var userId  = ""
      Get(s"/api/auth/google/callback?code=c&state=${first.state}").addHeader(Cookie(CookieName -> first.bindingNonce)) ~>
        recordingRoutes(profile = profile) ~> check {
          status shouldBe StatusCodes.OK
          userId = responseAs[AuthResponse].user.id
        }
      val now = Instant.now()
      await(mfaRepo.upsertUserMfa(UserMfa(UserId(userId), "AAAAAAAAAAAAAAAA", enabled = false, 0L, now, None)))
      await(mfaRepo.confirmEnrollment(UserId(userId), 0L, now))
      val mfaService = new MfaService(mfaRepo, userRepo, emailVerification = EmailVerificationStates.NotTracked)(typedSystem.executionContext)
      val second     = await(oauthStateStore.issue())
      val route      = recordingRoutes(service = makeAuthService(mfaService = Some(mfaService)), profile = profile, cookieConfig = secureCfg)
      Get(s"/api/auth/google/callback?code=c&state=${second.state}").addHeader(Cookie(CookieName -> second.bindingNonce)) ~> route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[MfaRequiredResponse].mfaRequired shouldBe true
        assertCleared(bindingOf(headers), "mfa")
        headers.collect { case `Set-Cookie`(c) => c.name } should not contain "helio_session"
      }
    }
  }
}
