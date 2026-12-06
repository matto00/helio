package com.helio.api.routes.auth

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.`Set-Cookie`
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api.routes.auth.OAuthRoutes
import com.helio.api._
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.audit.AuditService
import com.helio.services.auth.UserTierConfig
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.JdbcBackend
import spray.json._
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt

/** Tests for GET /api/auth/google and GET /api/auth/google/callback.
  *
  * Google HTTP calls are replaced by a subclass of AuthRoutes that overrides
  * `exchangeCodeForToken` and `fetchGoogleProfile` so no real network requests
  * are made. The DB layer (user insert/upsert) uses a real embedded Postgres
  * instance to exercise the full repository path.
  */
class GoogleOAuthRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with BeforeAndAfterAll
    with GoogleOAuthRoutesSupport {

  "GET /api/auth/google" should {

    "redirect to Google consent URL" in {
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback")
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      Get("/api/auth/google") ~> route ~> check {
        status shouldBe StatusCodes.Found
        val location = header("Location").map(_.value()).getOrElse("")
        location should include("accounts.google.com")
        location should include("test-client-id")
        location should include("state=")
      }
    }
  }

  "GET /api/auth/google/callback" should {

    "return 400 when error=access_denied" in {
      cleanDb()
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback")
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      // First get a valid state by hitting the initiation route
      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }

      Get(s"/api/auth/google/callback?error=access_denied&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "OAuth access denied"
      }
    }

    "return 400 when error is another value" in {
      cleanDb()
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback")
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }

      Get(s"/api/auth/google/callback?error=server_error&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "OAuth error: server_error"
      }
    }

    "return 400 when state is missing" in {
      cleanDb()
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback")
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      Get("/api/auth/google/callback?code=some-code") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        // HEL-1019 evaluation-1.md CR2/CR3: assert the exact wire body, not a substring — the
        // field is `message` (ErrorResponse is `jsonFormat1(ErrorResponse.apply)` over `message`,
        // ResourceProtocol.scala), never `error`.
        responseAs[ErrorResponse].message shouldBe "Invalid or missing OAuth state parameter"
      }
    }

    "return 400 when state is invalid (forged / never issued)" in {
      cleanDb()
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback")
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      // A well-formed binding cookie from a real kickoff, so the request reaches the state lookup this test is named for
      // (without a cookie the route short-circuits before it).
      Get("/api/auth/google") ~> route ~> check { extractStateFromLocation(header("Location").map(_.value()).getOrElse("")) }
      boundNonce should not be empty

      Get("/api/auth/google/callback?code=some-code&state=bad-state") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "Invalid or missing OAuth state parameter"
      }
    }

    "return 400 with the exact body when state has expired (tasks.md 4.4)" in {
      cleanDb()
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback")
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }

      // Backdate this specific row's expiry directly in the shared `db` fixture, exactly as
      // OAuthStateRepositorySpec's own expiry test does — rather than sleeping 300s.
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"UPDATE oauth_states SET expires_at = now() - interval '1 second' WHERE state = $stateParam"))

      Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "Invalid or missing OAuth state parameter"
      }
    }

    "return 400 with the exact body on replay of an already-consumed state (tasks.md 4.5)" in {
      cleanDb()
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.failed(new RuntimeException("Google token exchange failed: 400 Bad Request"))
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(GoogleProfile("x", None, None, None))
      }
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }

      // First callback consumes the state (fails downstream at the token exchange, which is
      // irrelevant here — the state check itself must have passed to reach that failure).
      Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.BadGateway
      }

      // Second callback with the SAME state must be rejected by the state check, with the exact
      // body — single-use holds at the route level, not just in the repository spec.
      Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "Invalid or missing OAuth state parameter"
      }
    }
  }

  "GET /api/auth/google/callback happy path" should {

    "return 200 with AuthResponse for a new Google user" in {
      cleanDb()

      val profile    = GoogleProfile("google-sub-001", Some("alice@example.com"), Some("Alice"), Some("https://pic.url/alice"), emailVerified = true)
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-abc")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(profile)
      }
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }

      Get(s"/api/auth/google/callback?code=auth-code-123&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AuthResponse]
        resp.expiresAt should not be empty
        resp.user.email shouldBe "alice@example.com"
        resp.user.displayName shouldBe Some("Alice")
        resp.user.avatarUrl shouldBe Some("https://pic.url/alice")
        // HEL-703: not on the (empty, default) allowlist — defaults to free.
        resp.user.tier shouldBe "free"
        // HEL-287 CodeQL #8: the session token is delivered via `Set-Cookie`
        // only — never in the JSON body.
        val sessionCookie = headers.collectFirst { case `Set-Cookie`(c) if c.name == "helio_session" => c }
        sessionCookie should not be empty
        sessionCookie.map(_.value) should not be Some("")
      }
    }

    // HEL-703 tasks.md 6.3 (design.md D4) — first-login creation assigns owner per the allowlist.
    "assigns tier = owner on first-time creation when the email is on the allowlist" in {
      cleanDb()

      val profile = stubProfile("google-sub-owner-create", "owner-create@example.com", Some(JsBoolean(true)), Some("Owner"))
      val tierConfig = UserTierConfig(Set("owner-create@example.com"), UserTierConfig.DefaultBetaDailyMessageLimit)
      val oauthRoutes = new OAuthRoutes(makeAuthService(tierConfig), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-owner-create")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(profile)
      }
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[AuthResponse].user.tier shouldBe "owner"
      }
    }

    // HEL-703 tasks.md 6.3 (design.md D4) — a returning user is promoted when their email joins
    // the allowlist between logins, and the promotion is persisted (not just reflected in this
    // one response).
    "promotes a returning user to owner when their email is on the allowlist, and persists it" in {
      cleanDb()

      val profile = stubProfile("google-sub-owner-promote", "owner-promote@example.com", Some(JsBoolean(true)), Some("Promotee"))

      def routesWith(tierConfig: UserTierConfig): Route = {
        val oauthRoutes = new OAuthRoutes(makeAuthService(tierConfig), "test-client-id", "test-secret", "http://localhost/callback") {
          override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
            Future.successful("access-token-owner-promote")
          override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
            Future.successful(profile)
        }
        pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }
      }

      // First login — not yet on the allowlist, created as free.
      val notYetAllowlisted = routesWith(UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit))
      var stateParam1 = ""
      Get("/api/auth/google") ~> notYetAllowlisted ~> check {
        stateParam1 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=code-1&state=$stateParam1") ~> notYetAllowlisted ~> check {
        status shouldBe StatusCodes.OK
        responseAs[AuthResponse].user.tier shouldBe "free"
      }

      // Second login — now on the allowlist: promoted, and the response reflects it immediately.
      val nowAllowlisted = routesWith(UserTierConfig(Set("owner-promote@example.com"), UserTierConfig.DefaultBetaDailyMessageLimit))
      var stateParam2 = ""
      Get("/api/auth/google") ~> nowAllowlisted ~> check {
        stateParam2 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=code-2&state=$stateParam2") ~> nowAllowlisted ~> check {
        status shouldBe StatusCodes.OK
        responseAs[AuthResponse].user.tier shouldBe "owner"
      }

      // Persisted — a raw read confirms it, not just this response.
      import slick.jdbc.PostgresProfile.api._
      val storedTier = await(db.run(sql"SELECT tier FROM users WHERE email = 'owner-promote@example.com'".as[String].head))
      storedTier shouldBe "owner"
    }

    // HEL-1852 / HEL-1856: an allowlisted email Google reports as unverified (or does not report) never gets owner -- the sign-in is refused (403).
    "refuses an allowlisted email Google reports unverified or without email_verified, so it never gets owner" in {
      Seq[(String, Option[JsValue])](("unverified", Some(JsBoolean(false))), ("missing", None)).foreach { case (label, verified) =>
        cleanDb()
        val profile = stubProfile(s"google-sub-unv-$label", "owner@example.test", verified, Some("Claimant"))
        val tierConfig = UserTierConfig(Set("owner@example.test"), UserTierConfig.DefaultBetaDailyMessageLimit)
        val oauthRoutes = new OAuthRoutes(makeAuthService(tierConfig), "test-client-id", "test-secret", "http://localhost/callback") {
          override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = Future.successful("access-token-unv")
          override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = Future.successful(profile)
        }
        val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }
        var stateParam = ""
        Get("/api/auth/google") ~> route ~> check {
          stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
        }
        Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
          status shouldBe StatusCodes.Forbidden
          responseAs[JsObject].fields("code") shouldBe JsString("GOOGLE_EMAIL_UNVERIFIED")
        }
        import slick.jdbc.PostgresProfile.api._
        sqlCount(sql"SELECT count(*) FROM users") shouldBe 0
      }
    }

    // HEL-1852 (design D5) / HEL-1856: a Google first sign-in whose normalised email collides with an existing
    // PASSWORD account is refused with 409 EMAIL_REGISTERED_WITH_PASSWORD (no link) and no second row is created.
    "refuses a Google first sign-in colliding with an existing password account with 409, creating no second row" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), 'shared@example.test', 'x')"))
      val profile = stubProfile("google-sub-collide", "Shared@Example.test", Some(JsBoolean(true)))
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = Future.successful("access-token-collide")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = Future.successful(profile)
      }
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }
      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[JsObject].fields("code") shouldBe JsString("EMAIL_REGISTERED_WITH_PASSWORD")
      }
      await(db.run(sql"SELECT count(*) FROM users".as[Int].head)) shouldBe 1
    }
  }
}
