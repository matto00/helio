package com.helio.api.routes.auth

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api.routes.auth.OAuthRoutes
import com.helio.api._
import com.helio.api.http.{AuthDirectives, CookieConfig, OAuthBindingCookie}
import com.helio.domain.model.{ApiTokenId, AuditEvent, AuditEventId, AuditSource, UserId}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{MfaRepository, OAuthStateRepository, SlickUserSessionRepository, UserRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.audit.AuditService
import com.helio.services.auth.{AuthService, MfaService, UserTierConfig}
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.{JdbcBackend, SQLActionBuilder}
import spray.json._
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[GoogleOAuthRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait GoogleOAuthRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with Directives with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var userRepo: UserRepository           = _
  protected var mfaRepo: MfaRepository             = _
  protected var auditEventRepo: AuditEventRepository = _
  protected var auditService: AuditService           = _
  protected var oauthStateStore: OAuthStateRepository = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(
      embeddedPostgres.getPostgresDatabase,
      Some(10)
    )

    userRepo = new UserRepository(db)(typedSystem.executionContext)
    mfaRepo  = new MfaRepository(db)(typedSystem.executionContext)
    // HEL-840: real embedded-Postgres-backed audit fixtures — this spec had
    // none before (auditService stayed null-default everywhere); needed to
    // assert on `auth.register`/`auth.login` rows written by `completeOAuth`.
    auditEventRepo = new AuditEventRepository(new DbContext(db, db)(typedSystem.executionContext))(typedSystem.executionContext)
    auditService    = new AuditService(auditEventRepo)
    // HEL-1019: real Postgres-backed store — this spec's existing single-process HTTP tests all
    // route through it identically to the real production wiring; the load-bearing
    // cross-process proof lives in `OAuthStateRepositorySpec`, which constructs two independent
    // `OAuthStateRepository` instances directly (no HTTP layer needed for that proof).
    oauthStateStore = new OAuthStateRepository(new DbContext(db, db)(typedSystem.executionContext))(typedSystem.executionContext)
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  // HEL-703: `tierConfig` defaults to an empty allowlist (no owner emails, default beta cap) so
  // every pre-existing test in this file is unaffected; allowlist-specific tests below pass their
  // own `UserTierConfig` directly (design.md D4 — specs inject their own, never `fromEnv()`).
  // HEL-702: `mfaService` defaulted the same way — `AuthService`'s own defaulted `mfaService` ctor
  // param is the thing doing the work here, this helper just forwards it. Both are named at their
  // call sites below rather than positional (mechanical HEL-702/HEL-703 merge conflict resolution).
  protected def makeAuthService(
      tierConfig: UserTierConfig = UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit),
      mfaService: Option[MfaService] = None,
      // HEL-840: defaulted so every existing positional call site above is unaffected —
      // `None`/`null` behaves as "audit disabled", matching every other service in this ticket.
      withAudit: Boolean = false
  ): AuthService =
    new AuthService(userRepo, tierConfig, mfaService, if (withAudit) auditService else null, oauthStateStore)(
      typedSystem.executionContext
    )

  // HEL-1852: Google's userinfo response is stubbed as JSON and read through the production
  // reader, so `email_verified` is parsed exactly as `fetchGoogleProfileImpl` would.
  protected def stubProfile(sub: String, email: String, verified: Option[JsValue], name: Option[String] = None): GoogleProfile =
    googleProfileFormat.read(JsObject(
      Map("sub" -> JsString(sub), "email" -> JsString(email)) ++ verified.map("email_verified" -> _) ++ name.map(n => "name" -> JsString(n))
    ))

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    boundNonce = "" // each test starts with no implicit binding cookie (order-independent)
    // HEL-471: audit_events is append-only (BEFORE TRUNCATE/UPDATE/DELETE trigger) — it cannot be
    // part of this TRUNCATE; per-test filtering on `allAuditRows()` reads without wiping.
    await(db.run(sqlu"TRUNCATE TABLE mfa_login_challenges, mfa_backup_codes, user_mfa, user_sessions, users, oauth_states RESTART IDENTITY CASCADE"))
  }

  /** Reads every persisted audit row (system context — this is a test, no caller-scoped ACL to
   *  honor). Mirrors `AuditMutationInstrumentationSpec.allAuditRows`. */
  protected def allAuditRows(): Seq[AuditEvent] = {
    import slick.jdbc.PostgresProfile.api._
    val rows = await(db.run(sql"""SELECT id, actor_user_id, actor_token_id, source, action, resource_type, resource_id, metadata, created_at FROM audit_events""".as[(String, Option[String], Option[String], String, String, String, Option[String], String, Timestamp)]))
    rows.map { case (id, actor, token, source, action, resourceType, resourceId, metadata, createdAt) =>
      AuditEvent(
        id           = AuditEventId(id),
        actorUserId  = actor.map(UserId(_)),
        actorTokenId = token.map(ApiTokenId(_)),
        source       = AuditSource.fromString(source).getOrElse(AuditSource.System),
        action       = action,
        resourceType = resourceType,
        resourceId   = resourceId,
        metadata     = metadata.parseJson,
        createdAt    = createdAt.toInstant
      )
    }
  }

  /** `AuditService.record` is fire-and-forget — poll briefly instead of asserting immediately.
   *  Mirrors `AuditMutationInstrumentationSpec.eventuallyAuditRows`. */
  protected def eventuallyAuditRows(predicate: AuditEvent => Boolean): Seq[AuditEvent] = {
    val deadline = System.nanoTime() + 2.seconds.toNanos
    var rows     = allAuditRows().filter(predicate)
    while (rows.isEmpty && System.nanoTime() < deadline) {
      Thread.sleep(25)
      rows = allAuditRows().filter(predicate)
    }
    rows
  }


  /** HEL-1856: drives the REAL callback route (state issue, then callback) with a stubbed Google profile; returns the status,
   *  raw body and whether a session cookie was set. No Google call is made. */
  protected def googleCallback(profile: GoogleProfile, service: AuthService = makeAuthService()): (Int, String, Boolean) = {
    val oauthRoutes = new OAuthRoutes(service, "test-client-id", "test-secret", "http://localhost/callback") {
      override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = Future.successful("stub-access")
      override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = Future.successful(profile)
    }
    val route = pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }
    var state = ""
    Get("/api/auth/google") ~> route ~> check {
      state = extractStateFromLocation(header("Location").map(_.value()).getOrElse(""))
    }
    Get(s"/api/auth/google/callback?code=c&state=$state") ~> route ~> check {
      (status.intValue, responseAs[String], headers.exists { case `Set-Cookie`(c) => c.name == "helio_session"; case _ => false })
    }
  }

  /** HEL-1857: every token exchange the route attempted, as `(code, codeVerifier)`. The ONE place a spec observes the exchange. */
  protected val exchanges = new ConcurrentLinkedQueue[(String, String)]()

  /** HEL-1857: real `OAuthRoutes` whose Google legs are stubbed; the exchange is recorded in [[exchanges]]. */
  protected def recordingRoutes(
      service: AuthService = makeAuthService(),
      cookieConfig: CookieConfig = CookieConfig(secure = false),
      profile: GoogleProfile = GoogleProfile("google-sub-bind", Some("bind@example.test"), Some("Bind"), None, emailVerified = true),
      exchange: => Future[String] = Future.successful("stub-access")
  ): Route = {
    val oauthRoutes = new OAuthRoutes(service, "test-client-id", "test-secret", "http://localhost/callback", cookieConfig) {
      override protected def exchangeCodeForTokenImpl(code: String, codeVerifier: String): Future[String] = { exchanges.add((code, codeVerifier)); exchange }
      override protected def fetchGoogleProfileImpl(accessToken: String): Future[GoogleProfile] = Future.successful(profile)
    }
    pathPrefix("api") { pathPrefix("auth") { oauthRoutes.routes } }
  }

  /** HEL-1856: POSTs a register body through the REAL `AuthRoutes` (the session repo is unused by `/register`). */
  protected def registerViaRoute(service: AuthService, email: String): (Int, String) = {
    val authRoutes = new AuthRoutes(
      service,
      new AuthDirectives(new SlickUserSessionRepository(db)(typedSystem.executionContext))(typedSystem.executionContext),
      CookieConfig(secure = false)
    )
    val route = pathPrefix("api") { pathPrefix("auth") { authRoutes.routes } }
    val body  = JsObject("email" -> JsString(email), "password" -> JsString("password123")).compactPrint
    Post("/api/auth/register", HttpEntity(ContentTypes.`application/json`, body)) ~> route ~> check {
      (status.intValue, responseAs[String])
    }
  }

  protected def sqlCount(q: SQLActionBuilder): Int = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(q.as[Int].head))
  }

  /** HEL-1857: the binding-cookie nonce set by the most recent legacy kickoff read through [[extractStateFromLocation]]. */
  protected var boundNonce: String = ""

  /** HEL-1857: the specs that predate the binding drive kickoff, then callback, in sequence. A callback built with `Get`
   *  carries the cookie of the last kickoff those specs read, as the browser that started the flow would. The
   *  binding specs (`GoogleOAuthBindingRoutesSpec`, `GoogleOAuthPkceSpec`) never call [[extractStateFromLocation]], so
   *  their callbacks carry exactly the cookie they set explicitly. */
  override val Get = new RequestBuilder(HttpMethods.GET) {
    override def apply(uri: String): HttpRequest = {
      val request = super.apply(uri)
      if (boundNonce.nonEmpty && uri.startsWith("/api/auth/google/callback")) request.addHeader(Cookie(OAuthBindingCookie.Name -> boundNonce))
      else request
    }
  }

  // Helper to extract the state param from a redirect URL; also remembers the kickoff response's binding cookie
  // (call it inside the `check` of the kickoff request).
  protected def extractStateFromLocation(location: String): String = {
    headers.collectFirst { case `Set-Cookie`(c) if c.name == OAuthBindingCookie.Name => c.value }.foreach(boundNonce = _)
    location.split("state=").last.split("&").head
  }
}
