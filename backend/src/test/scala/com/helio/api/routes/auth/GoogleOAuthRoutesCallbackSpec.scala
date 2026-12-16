package com.helio.api.routes.auth

import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.`Set-Cookie`
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api.routes.auth.OAuthRoutes
import com.helio.api._
import com.helio.domain.model.{UserId, UserMfa}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.audit.AuditService
import com.helio.services.auth.{AuthService, EmailVerificationStates, MfaService, UserTierConfig}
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

/** HEL-1976: the rest of the callback happy path, token-exchange failure, MFA and audit instrumentation (same subjects as the original [[GoogleOAuthRoutesSpec]]); shared setup in [[GoogleOAuthRoutesSupport]]. */
class GoogleOAuthRoutesCallbackSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with BeforeAndAfterAll
    with GoogleOAuthRoutesSupport {

  "GET /api/auth/google/callback happy path" should {

    // HEL-703 tasks.md 6.3 (design.md D4) — a profile with no `email` falls back to the synthetic
    // `google:<sub>@helio.invalid` address. That shape can never coincidentally match a real
    // admin's allowlist entry, so a user who never shared their email stays `free` even when a
    // (realistic, unrelated) owner email is configured.
    "a profile with no email is refused with 403 (HEL-1856: no synthetic google:<sub>@helio.invalid account) even with an allowlist configured" in {
      cleanDb()

      val profile = GoogleProfile("google-sub-no-email", None, Some("No Email"), None)
      val tierConfig = UserTierConfig(Set("owner@example.test"), UserTierConfig.DefaultBetaDailyMessageLimit)
      val oauthRoutes = new OAuthRoutes(makeAuthService(tierConfig), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-no-email")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(profile)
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
    }

    "return 200 with same user on second login (returning Google user)" in {
      cleanDb()

      val profile = GoogleProfile("google-sub-002", Some("bob@example.com"), Some("Bob"), Some("https://pic.url/bob"), emailVerified = true)

      def makeOAuthRoutes() = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-xyz")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(profile)
      }

      var firstUserId = ""
      val routes1     = makeOAuthRoutes()
      val route1: Route = pathPrefix("api") { pathPrefix("auth") { routes1.routes } }

      var stateParam1 = ""
      Get("/api/auth/google") ~> route1 ~> check {
        stateParam1 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=code-first&state=$stateParam1") ~> route1 ~> check {
        status shouldBe StatusCodes.OK
        firstUserId = responseAs[AuthResponse].user.id
      }

      // Second login — same google_id, should return same user ID, no duplicate
      val routes2     = makeOAuthRoutes()
      val route2: Route = pathPrefix("api") { pathPrefix("auth") { routes2.routes } }

      var stateParam2 = ""
      Get("/api/auth/google") ~> route2 ~> check {
        stateParam2 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=code-second&state=$stateParam2") ~> route2 ~> check {
        status shouldBe StatusCodes.OK
        val secondUserId = responseAs[AuthResponse].user.id
        secondUserId shouldBe firstUserId
      }

      import slick.jdbc.PostgresProfile.api._
      val count = await(db.run(sql"SELECT COUNT(*) FROM users WHERE google_id = 'google-sub-002'".as[Int].head))
      count shouldBe 1
    }
  }

  "GET /api/auth/google/callback token-exchange failure" should {

    "return 502 when Google token exchange fails" in {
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

      Get(s"/api/auth/google/callback?code=bad-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.BadGateway
        responseAs[ErrorResponse].message shouldBe "Failed to exchange authorization code"
      }
    }
  }

  "GET /api/auth/google/callback unexpected internal failure" should {

    // HEL-311: any Failure that isn't a recognized upstream OAuth error must
    // return a generic 500 body — never `ex.getMessage` — with the exception
    // detail logged server-side (full exception + stack trace).
    "return a generic 500 without leaking the exception message, and log the detail" in {
      cleanDb()

      val secret = "leaky-internal-detail-should-not-surface-hel311"
      val oauthRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-abc")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.failed(new RuntimeException(secret))
      }
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      val logbackLogger = LoggerFactory.getLogger(oauthRoutes.getClass).asInstanceOf[LogbackLogger]
      val appender       = new ListAppender[ILoggingEvent]()
      appender.start()
      logbackLogger.addAppender(appender)

      try {
        var stateParam = ""
        Get("/api/auth/google") ~> route ~> check {
          stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
        }

        Get(s"/api/auth/google/callback?code=some-code&state=$stateParam") ~> route ~> check {
          status shouldBe StatusCodes.InternalServerError
          val body = responseAs[String]
          body should not include secret
          body should include("Internal server error")
        }

        // The full exception (with the secret detail) must be logged server-side.
        import scala.jdk.CollectionConverters._
        val events = appender.list.asScala.toSeq
        events should not be empty
        val logged = events.find(e => Option(e.getThrowableProxy).exists(_.getMessage == secret))
        logged shouldBe defined
      } finally {
        logbackLogger.detachAppender(appender)
      }
    }
  }

  "GET /api/auth/google/callback with MFA enabled (HEL-702)" should {

    "return 200 {mfaRequired, challengeToken} with no session cookie, instead of a session" in {
      cleanDb()

      val profile = GoogleProfile("google-sub-mfa", Some("mfa-oauth@example.com"), Some("MFA User"), None, emailVerified = true)

      // First callback (no MFA yet) creates the user — same happy-path
      // AuthService every other test in this file uses.
      val firstRoutes = new OAuthRoutes(makeAuthService(), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = Future.successful("access-token-mfa-1")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = Future.successful(profile)
      }
      val firstRoute: Route = pathPrefix("api") { pathPrefix("auth") { firstRoutes.routes } }

      var stateParam1 = ""
      Get("/api/auth/google") ~> firstRoute ~> check {
        stateParam1 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      var userId = ""
      Get(s"/api/auth/google/callback?code=mfa-code-1&state=$stateParam1") ~> firstRoute ~> check {
        status shouldBe StatusCodes.OK
        userId = responseAs[AuthResponse].user.id
      }

      // Enable MFA directly for that user (bypassing the enrollment HTTP
      // surface, which is out of scope for this OAuth-focused spec).
      val now = Instant.now()
      await(mfaRepo.upsertUserMfa(UserMfa(UserId(userId), "AAAAAAAAAAAAAAAA", enabled = false, 0L, now, None)))
      await(mfaRepo.confirmEnrollment(UserId(userId), 0L, now))

      // Second callback, this time through an MFA-aware AuthService — same
      // returning-Google-user path as "return 200 with same user on second
      // login" above, but now gated.
      val mfaService  = new MfaService(mfaRepo, userRepo, emailVerification = EmailVerificationStates.NotTracked)(typedSystem.executionContext)
      // Named (not positional) since makeAuthService's first param is now
      // tierConfig (HEL-703 merge) — see makeAuthService's own doc comment.
      val secondRoutes = new OAuthRoutes(makeAuthService(mfaService = Some(mfaService)), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = Future.successful("access-token-mfa-2")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = Future.successful(profile)
      }
      val secondRoute: Route = pathPrefix("api") { pathPrefix("auth") { secondRoutes.routes } }

      var stateParam2 = ""
      Get("/api/auth/google") ~> secondRoute ~> check {
        stateParam2 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=mfa-code-2&state=$stateParam2") ~> secondRoute ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[MfaRequiredResponse]
        resp.mfaRequired shouldBe true
        resp.challengeToken should not be empty
        // HEL-1857: the callback also expires the binding cookie, so only the SESSION cookie must be absent.
        headers.collect { case `Set-Cookie`(c) => c.name } shouldBe Seq("helio_oauth_binding")
        val body = responseAs[String]
        body should not include "\"user\""
      }
    }
  }

  "GET /api/auth/google/callback audit instrumentation (HEL-840)" should {

    "write exactly one auth.register row and exactly one auth.login row for a first-time Google signup" in {
      cleanDb()

      val profile = GoogleProfile("google-sub-audit-new", Some("audit-new@example.com"), Some("Audit New"), None, emailVerified = true)
      val oauthRoutes = new OAuthRoutes(makeAuthService(withAudit = true), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-audit-new")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(profile)
      }
      val route: Route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }

      var stateParam = ""
      Get("/api/auth/google") ~> route ~> check {
        stateParam = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      var userId = ""
      Get(s"/api/auth/google/callback?code=audit-new-code&state=$stateParam") ~> route ~> check {
        status shouldBe StatusCodes.OK
        userId = responseAs[AuthResponse].user.id
      }

      val registerRows = eventuallyAuditRows(r => r.action == "auth.register" && r.actorUserId.contains(UserId(userId)))
      registerRows should have size 1
      eventuallyAuditRows(r => r.action == "auth.login" && r.actorUserId.contains(UserId(userId))) should have size 1
    }

    "write no auth.register row for a returning Google login (negative-assertion barrier per " +
      "design.md Test plan)" in {
      cleanDb()

      val profile = GoogleProfile("google-sub-audit-returning", Some("audit-returning@example.com"), Some("Audit Returning"), None, emailVerified = true)
      def makeOAuthRoutes() = new OAuthRoutes(makeAuthService(withAudit = true), "test-client-id", "test-secret", "http://localhost/callback") {
        override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] =
          Future.successful("access-token-audit-returning")
        override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] =
          Future.successful(profile)
      }

      // First login — creates the account (and its own auth.register row, asserted by the
      // "first-time" case above; this test only cares about the SECOND call).
      val firstRoute: Route = pathPrefix("api") { pathPrefix("auth") { makeOAuthRoutes().routes } }
      var stateParam1 = ""
      Get("/api/auth/google") ~> firstRoute ~> check {
        stateParam1 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      var userId = ""
      Get(s"/api/auth/google/callback?code=code-first&state=$stateParam1") ~> firstRoute ~> check {
        status shouldBe StatusCodes.OK
        userId = responseAs[AuthResponse].user.id
      }
      eventuallyAuditRows(r => r.action == "auth.register" && r.actorUserId.contains(UserId(userId))) should have size 1

      // Second login — returning user, no new auth.register row.
      val secondRoute: Route = pathPrefix("api") { pathPrefix("auth") { makeOAuthRoutes().routes } }
      var stateParam2 = ""
      Get("/api/auth/google") ~> secondRoute ~> check {
        stateParam2 = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
      }
      Get(s"/api/auth/google/callback?code=code-second&state=$stateParam2") ~> secondRoute ~> check {
        status shouldBe StatusCodes.OK
      }

      // Barrier: a real audited mutation (register a different, unrelated user) drains the
      // fire-and-forget write path before we assert the second login above wrote no new row.
      val barrierAuthService = makeAuthService(withAudit = true)
      val barrierEmail       = s"audit-returning-barrier-${UUID.randomUUID()}@example.com"
      await(barrierAuthService.register(RegisterRequest(barrierEmail, "barrier-password-1234", None)))

      import slick.jdbc.PostgresProfile.api._
      val barrierUserId = await(db.run(sql"SELECT id FROM users WHERE email = '#$barrierEmail'".as[String].head))
      eventuallyAuditRows(r => r.action == "auth.register" && r.actorUserId.contains(UserId(barrierUserId))) should have size 1

      allAuditRows().count(r => r.action == "auth.register" && r.actorUserId.contains(UserId(userId))) shouldBe 1
    }
  }
}
