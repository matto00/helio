package com.helio.api

import com.helio.api.http.{AuthDirectives, SessionCookies}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, RawHeader, `Set-Cookie`}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
import com.helio.infrastructure.persistence.{Database, DbContext}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.JdbcBackend
import java.time.Instant
import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[ApiRoutesSpec]] and its siblings, moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait ApiRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres            = _
  protected var db: JdbcBackend.Database                      = _
  protected var dashboardRepo: DashboardRepository            = _
  protected var panelRepo: PanelRepository                    = _
  protected var dataSourceRepo: DataSourceRepository          = _
  protected var connectorRepo: ConnectorRepository            = _
  protected var userRepo: UserRepository                      = _
  protected var userPreferenceRepo: UserPreferenceRepository  = _
  protected var permissionRepo: ResourcePermissionRepository  = _
  protected var pipelineRepo: PipelineRepository              = _
  protected var pipelineStepRepo: PipelineStepRepository         = _
  protected var realSessionRepo: SlickUserSessionRepository   = _
  // HEL-822: promoted from a beforeAll-local val to a field so rawRoutes() below can pass it
  // as dbContext — SourceService.createRest's bare-url dual-support path needs a real
  // ConnectorRepository (constructed by ApiRoutes when dbContext is present).
  protected var ctx: DbContext = _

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

    ctx                = new DbContext(db, db)(typedSystem.executionContext)
    dashboardRepo      = new DashboardRepository(ctx)(typedSystem.executionContext)
    panelRepo          = new PanelRepository(ctx)(typedSystem.executionContext)
    dataSourceRepo     = new DataSourceRepository(ctx)(typedSystem.executionContext)
    userRepo           = new UserRepository(db)(typedSystem.executionContext)
    userPreferenceRepo = new UserPreferenceRepository(db)(typedSystem.executionContext)
    permissionRepo     = new ResourcePermissionRepository(ctx)(typedSystem.executionContext)
    pipelineRepo       = new PipelineRepository(ctx, dataSourceRepo)(typedSystem.executionContext)
    pipelineStepRepo   = new PipelineStepRepository(ctx)(typedSystem.executionContext)
    realSessionRepo    = new SlickUserSessionRepository(db)(typedSystem.executionContext)
    connectorRepo      = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))(typedSystem.executionContext))(typedSystem.executionContext)
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE resource_permissions, user_sessions, users, panels, dashboards, data_sources RESTART IDENTITY CASCADE"))
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ('00000000-0000-0000-0000-000000000099'::uuid, 'test@helio.test', now())"""))
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ('00000000-0000-0000-0000-000000000098'::uuid, 'other@helio.test', now())"""))
  }

  protected val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                         = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                       = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                            = Future.successful(())
    def exists(path: String): Future[Boolean]                                                         = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage]  = Future.successful(ListPage(Seq.empty, None))
  }

  protected def stubConnector(response: Either[String, JsValue]): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(response)))

  // Fixed test user injected by the stub session repository
  protected val testUserId  = "00000000-0000-0000-0000-000000000099"
  protected val testToken   = "valid-test-token"
  protected val testUser    = AuthenticatedUser(UserId(testUserId))

  protected val otherUserId = "00000000-0000-0000-0000-000000000098"
  protected val otherToken  = "valid-other-token"
  protected val otherUser   = AuthenticatedUser(UserId(otherUserId))

  // Stub session repo: returns testUser for testToken, otherUser for otherToken, None otherwise
  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(token match {
        case `testToken`  => Some(testUser)
        case `otherToken` => Some(otherUser)
        case _            => None
      })
  }

  /** Builds the raw routes (no automatic auth header). */
  protected def rawRoutes(connector: RestApiConnectorDriver = stubConnector(Left("no real HTTP in tests"))): Route =
    new ApiRoutes(dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem, connector, userRepo, stubSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
      // HEL-822: dbContext wired so SourceService.createRest's bare-url dual-support path has a
      // real ConnectorRepository to synthesize an implicit Connector through.
      dbContext = ctx
    ).routes

  /** Routes that use the real DB-backed session repository (needed for auth/me tests). */
  protected def realSessionRoutes(): Route =
    new ApiRoutes(dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem, stubConnector(Left("no real HTTP in tests")), userRepo, realSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext), dbContext = ctx).routes

  import org.apache.pekko.http.scaladsl.server.Directives.mapRequest

  // HEL-287: session auth moved from an `Authorization` bearer header to a
  // `helio_session` cookie; a custom header is required on non-GET requests
  // once that cookie is present (see AuthDirectives.requireCsrfHeader).
  protected val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  /** Injects the given session token as a `helio_session` cookie (unless the
   *  request already carries one) and the CSRF header (unless already
   *  present) — mirrors what a real browser session + `httpClient.ts`
   *  produce, so the bulk of this suite doesn't need to know about either
   *  mechanism explicitly. */
  protected def withDefaultCredentials(token: String)(req: HttpRequest): HttpRequest = {
    val withCookie =
      if (req.header[Cookie].exists(_.cookies.exists(_.name == SessionCookies.Name))) req
      else req.withHeaders(req.headers :+ Cookie(SessionCookies.Name -> token))
    if (withCookie.headers.exists(_.is(AuthDirectives.CsrfHeaderName.toLowerCase))) withCookie
    else withCookie.withHeaders(withCookie.headers :+ csrfHeader)
  }

  /** Routes with the valid session cookie + CSRF header pre-applied to every
   *  request that does not already carry its own `helio_session` cookie.
   *  This keeps all existing happy-path tests working without modification
   *  while still allowing the auth-route tests to supply their own
   *  credentials.
   */
  protected def routes(connector: RestApiConnectorDriver = stubConnector(Left("no real HTTP in tests"))): Route =
    mapRequest(withDefaultCredentials(testToken)) {
      rawRoutes(connector)
    }

  /** Routes authenticated as the second (non-owner) user. */
  protected def otherUserRoutes(): Route =
    mapRequest(withDefaultCredentials(otherToken)) {
      rawRoutes()
    }

  /** Reads the `helio_session` value set by a `Set-Cookie` response header —
   *  the only place the raw session token is exposed post-HEL-287 (the JSON
   *  body no longer carries it). Must be called from inside a `check {}`
   *  block, where `header[T]` resolves against the actual response. */
  protected def sessionCookieValue(response: HttpResponse): String =
    response.headers.collectFirst { case `Set-Cookie`(cookie) if cookie.name == SessionCookies.Name => cookie.value }
      .getOrElse(fail(s"no Set-Cookie: ${SessionCookies.Name} header in response"))

  protected def assertResourceMeta(meta: ResourceMetaResponse): Unit = {
    meta.createdBy should not be empty
    meta.createdAt should not be empty
    meta.lastUpdated should not be empty
  }

  protected def assertDashboardAppearance(appearance: DashboardAppearanceResponse): Unit = {
    appearance.background should not be empty
    appearance.gridBackground should not be empty
  }

  protected def assertDashboardLayout(layout: DashboardLayoutResponse): Unit = {
    layout.lg should not be null
    layout.md should not be null
    layout.sm should not be null
    layout.xs should not be null
  }

  protected def assertPanelAppearance(appearance: PanelAppearanceResponse): Unit = {
    appearance.background should not be empty
    appearance.color should not be empty
    appearance.transparency should be >= 0.0
    appearance.transparency should be <= 1.0
  }
}
