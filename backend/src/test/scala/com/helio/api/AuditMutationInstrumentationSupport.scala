package com.helio.api

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.ContentSourceSupport
import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api.protocols.auth.{MfaConfirmRequest, MfaEnrollResponse}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{ApiTokenId, AuditEvent, AuditEventId, AuditSource, AuthenticatedUser, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ConnectorCredentialRepository, MfaRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.infrastructure.persistence.{Database, DbContext}
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.sources.SourceService
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testsupport.PdfFixtures
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import javax.imageio.ImageIO
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[AuditMutationInstrumentationSpec]] and its siblings, moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait AuditMutationInstrumentationSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres           = _
  protected var db: JdbcBackend.Database                     = _
  protected var dashboardRepo: DashboardRepository           = _
  protected var panelRepo: PanelRepository                   = _
  protected var dataSourceRepo: DataSourceRepository         = _
  protected var userRepo: UserRepository                     = _
  protected var userPreferenceRepo: UserPreferenceRepository = _
  protected var permissionRepo: ResourcePermissionRepository = _
  protected var pipelineRepo: PipelineRepository              = _
  protected var pipelineStepRepo: PipelineStepRepository      = _
  protected var auditEventRepo: AuditEventRepository          = _
  protected var apiTokenRepo: ApiTokenRepository               = _
  protected var mfaRepo: MfaRepository                        = _
  protected var realSessionRepo: SlickUserSessionRepository   = _
  // HEL-838 tasks.md 2.1: simplified `DbContext(db, db)` pattern (both pools
  // the same superuser connection) — this spec doesn't exercise RLS, only
  // audit-row wiring, so `WorkspaceTeardownServiceSupport`'s dual-role harness
  // is unnecessary here. Needed so `workspaceTeardownServiceOpt` is `Some`
  // and `POST /api/workspace/teardown` is mounted (task 2.1).
  protected var dbContext: DbContext                          = _
  protected var connectorRepo: ConnectorRepository             = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))

    val ctx            = new DbContext(db, db)(typedSystem.executionContext)
    dashboardRepo      = new DashboardRepository(ctx)(typedSystem.executionContext)
    panelRepo          = new PanelRepository(ctx)(typedSystem.executionContext)
    dataSourceRepo     = new DataSourceRepository(ctx)(typedSystem.executionContext)
    userRepo           = new UserRepository(db)(typedSystem.executionContext)
    userPreferenceRepo = new UserPreferenceRepository(db)(typedSystem.executionContext)
    permissionRepo     = new ResourcePermissionRepository(ctx)(typedSystem.executionContext)
    pipelineRepo       = new PipelineRepository(ctx, dataSourceRepo)(typedSystem.executionContext)
    pipelineStepRepo   = new PipelineStepRepository(ctx)(typedSystem.executionContext)
    auditEventRepo     = new AuditEventRepository(ctx)(typedSystem.executionContext)
    apiTokenRepo       = new ApiTokenRepository(ctx)(typedSystem.executionContext)
    mfaRepo            = new MfaRepository(db)(typedSystem.executionContext)
    realSessionRepo    = new SlickUserSessionRepository(db)(typedSystem.executionContext)
    dbContext          = ctx
    // HEL-822: real ConnectorRepository fixture for the direct SourceService.createRest(...)
    // unit-level tests below, which need a repository to synthesize an implicit Connector
    // through for their bare-`url` requests.
    connectorRepo      = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))(typedSystem.executionContext)
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    // HEL-471: audit_events is append-only (BEFORE TRUNCATE/UPDATE/DELETE
    // trigger) — it cannot be part of the TRUNCATE statement below. DELETE
    // is also rejected by the same trigger, so each test's fixture data is
    // cleared, and audit rows are read (never wiped) per test via the
    // per-test filtering `allAuditRows()` already does on `action`.
    await(db.run(sqlu"TRUNCATE TABLE api_tokens, resource_permissions, user_sessions, users, panels, dashboards, data_sources RESTART IDENTITY CASCADE"))
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ('00000000-0000-0000-0000-000000000099'::uuid, 'test@helio.test', now())"""))
    // HEL-1716 D6: POST /api/tokens inserts only while the calling session ROW exists, so the stubbed session gets a real one.
    await(db.run(sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
                        VALUES (${TokenHashing.sha256Hex(testToken)}, '00000000-0000-0000-0000-000000000099'::uuid, now(), now() + interval '1 day')"""))
  }

  protected val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                       = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  protected def stubConnector: RestApiConnectorDriver = new RestApiConnectorDriver(Some(_ => Future.successful(Left("no real HTTP in tests"))))

  protected val testUserId = "00000000-0000-0000-0000-000000000099"
  protected val testToken  = "valid-test-token"
  protected val testUser   = AuthenticatedUser(UserId(testUserId))

  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(if (token == testToken) Some(testUser) else None)
  }

  /** `auditEventRepo` is always the real, embedded-Postgres-backed repo —
   *  this is the "real/embedded audit repo" the acceptance criteria ask for. */
  protected def routesFor(): Route = {
    val raw = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem, stubConnector,
      userRepo, stubSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
      auditEventRepo = auditEventRepo,
      mfaRepo = mfaRepo,
      apiTokenRepo = apiTokenRepo,
      dbContext = dbContext,
      // HEL-952 task 8.1b: admits this spec's known-safe "localhost" SQL host past the
      // egress guard (real, unmodified isBlockedAddress for every other host) — repairs the
      // sql-refresh audit tests below now that createSql/refresh enforce the guard.
      sqlUrlIsBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    ).routes
    val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
    Directives.mapRequest { (req: HttpRequest) =>
      val withCookie = req.withHeaders(req.headers :+ Cookie(SessionCookies.Name -> testToken))
      withCookie.withHeaders(withCookie.headers :+ csrfHeader)
    } {
      raw
    }
  }

  /** Same wiring as [[routesFor]] but WITHOUT the automatic session-cookie
   *  injection (HEL-483) — needed so a test can supply its own credential
   *  (a PAT bearer header, specifically) without the cookie taking priority
   *  per `AuthDirectives.resolveIdentity`'s session-over-header precedence. */
  protected def rawRoutesFor(): Route =
    new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem, stubConnector,
      userRepo, stubSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
      auditEventRepo = auditEventRepo,
      mfaRepo = mfaRepo,
      apiTokenRepo = apiTokenRepo,
      dbContext = dbContext
    ).routes

  /** Routes backed by the REAL, embedded-Postgres `SlickUserSessionRepository`
   *  — `routesFor()`'s `stubSessionRepo` only resolves the one fixed
   *  `testToken`, so it cannot authenticate a session token minted by an
   *  actual `POST /api/auth/register`/`login` call. Used by the MFA and
   *  proposal-apply-rollback tests, which need to log in as a real user and
   *  carry that user's own session cookie (no default credential injected —
   *  callers supply their own via `Cookie`/CSRF headers). */
  protected def realSessionRoutesFor(): Route =
    new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem, stubConnector,
      userRepo, realSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
      auditEventRepo = auditEventRepo,
      mfaRepo = mfaRepo,
      apiTokenRepo = apiTokenRepo,
      dbContext = dbContext
    ).routes

  protected val csrfHeaderValue = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  /** `realSessionRoutesFor()`, wrapped so every request carries `token`'s
   *  session cookie + the CSRF header — mirrors `MfaApiRoutesSpec.
   *  authedRoutes`/`ApiRoutesSpec.withDefaultCredentials`. */
  protected def authedRealRoutes(token: String): Route =
    Directives.mapRequest { (req: HttpRequest) =>
      req.withHeaders(req.headers ++ Seq(Cookie(SessionCookies.Name -> token), csrfHeaderValue))
    } {
      realSessionRoutesFor()
    }

  /** `AuditService.record` is fire-and-forget (never awaited into the
   *  response chain — design.md Decision 2), so the audit row can persist
   *  slightly AFTER the HTTP response the route test's `check {}` block
   *  observes. Polls briefly instead of asserting immediately. */
  protected def eventuallyAuditRows(predicate: AuditEvent => Boolean): Seq[AuditEvent] = {
    val deadline = System.nanoTime() + 2.seconds.toNanos
    var rows     = allAuditRows().filter(predicate)
    while (rows.isEmpty && System.nanoTime() < deadline) {
      Thread.sleep(25)
      rows = allAuditRows().filter(predicate)
    }
    rows
  }

  /** Reads every persisted audit row (system context — this is a test, no
   *  caller-scoped ACL to honor). */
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

  /** Reads the `helio_session` value set by a `Set-Cookie` response header —
   *  mirrors `ApiRoutesSpec.sessionCookieValue`/`MfaApiRoutesSpec.
   *  sessionCookieValue`. Must be called from inside a `check {}` block. */
  protected def sessionCookieValue(response: HttpResponse): String =
    response.headers.collectFirst { case `Set-Cookie`(cookie) if cookie.name == SessionCookies.Name => cookie.value }
      .getOrElse(fail(s"no Set-Cookie: ${SessionCookies.Name} header in response"))

  /** Computes the current valid TOTP code for `secret` directly via
   *  `java-otp` — mirrors `MfaApiRoutesSpec.totpCodeFor` exactly (independent
   *  of the service's own verification path). Local, single-use imports per
   *  CONTRIBUTING's documented exception. */
  protected def totpCodeFor(secret: String): String = {
    import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator
    import org.apache.commons.codec.binary.Base32
    import javax.crypto.spec.SecretKeySpec

    val totp = new TimeBasedOneTimePasswordGenerator()
    val key  = new SecretKeySpec(new Base32().decode(secret), totp.getAlgorithm)
    totp.generateOneTimePasswordString(key, Instant.now())
  }

  /** Enrolls + confirms MFA for the session at `token` (mirrors
   *  `MfaApiRoutesSpec.enableMfa`), resetting the replay watermark
   *  afterward so an immediately-following independent verification in the
   *  same 30s window isn't spuriously replay-rejected. */
  protected def enableMfa(token: String): String = {
    val authed: Route = authedRealRoutes(token)
    var secret = ""
    Post("/api/auth/mfa/enroll") ~> authed ~> check {
      status shouldBe StatusCodes.OK
      secret = responseAs[MfaEnrollResponse].secret
    }
    Post("/api/auth/mfa/enroll/confirm", MfaConfirmRequest(totpCodeFor(secret))) ~> authed ~> check {
      status shouldBe StatusCodes.OK
    }
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"UPDATE user_mfa SET last_used_step = -1"))
    secret
  }
}
