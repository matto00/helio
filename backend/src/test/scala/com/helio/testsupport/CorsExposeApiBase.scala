package com.helio.testsupport

import com.helio.api.{ApiRoutes, ConnectorSignInSettings, JsonProtocols}
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.util.{Clock, SystemClock}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.auth.LoginThrottleConfig
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.services.telemetry.ProductTelemetryConfig
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethod, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** HEL-1990: a fresh assembled `ApiRoutes(...).routes` per call to [[newRoutes]] (so each refusal path owns its limiter and its
 *  small config) over one embedded Postgres, with three seeded users, each with a session token. No production seam is added: every
 *  knob below is an existing `ApiRoutes` constructor parameter. */
abstract class CorsExposeApiBase
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with CorsExposeAssertions
    with BeforeAndAfterAll {

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database         = _
  protected var ctx: DbContext                   = _

  protected val userA = "00000000-0000-0000-0000-0000000000c1"
  protected val userB = "00000000-0000-0000-0000-0000000000c2"
  protected val userC = "00000000-0000-0000-0000-0000000000c3"
  private val tokens  = Map("tok-a" -> userA, "tok-b" -> userB, "tok-c" -> userC)

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)(typedSystem.executionContext)
    await(db.run(DBIO.sequence(tokens.values.toSeq.map { id =>
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@helio.test"}, now())"
    })))
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close(); super.afterAll() }

  protected def tokenOf(user: String): String = tokens.collectFirst { case (t, id) if id == user => t }.get

  private val sessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      if (token == "broken-session") Future.failed(new RuntimeException("session store is down"))
      else Future.successful(tokens.get(token).map(id => AuthenticatedUser(UserId(id))))
  }

  private val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit] = Future.successful(())
    def read(path: String): Future[Array[Byte]]               = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                    = Future.successful(())
    def exists(path: String): Future[Boolean]                 = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  /** The REST driver of the assembled routes; a spec that serves real reads from a fake overrides it (HEL-595). */
  protected def restDriver: RestApiConnectorDriver = new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP"))))

  /** Null (not wired) unless a spec needs run history or the audit trail. */
  protected def runRepo: PipelineRunRepository   = null
  protected def auditRepo: AuditEventRepository = null
  /** Null unless a spec sends an access token. */
  protected def tokenRepo: ApiTokenRepository = null
  /** HEL-2275: the public origins and token client of a sign-in; a spec that signs in gives its own. */
  protected def signInSettings: ConnectorSignInSettings = ConnectorSignInSettings()

  /** The assembly behind the route tree [[newRoutes]] last answered, for a spec that drives a service directly. */
  protected var assembled: ApiRoutes = _

  /** A new assembled route tree; every parameter is an existing `ApiRoutes` constructor argument. */
  protected def newRoutes(
      // Pinned (not `fromEnv()`): an exported RATE_LIMIT_REQUESTS_PER_WINDOW of 3 or less would make request-count checks ambiguous.
      rateLimitConfig: RateLimitConfig = RateLimitConfig(120, 60),
      guardConfig: PipelineRunGuardConfig = PipelineRunGuardConfig.fromEnv(),
      telemetryConfig: ProductTelemetryConfig = ProductTelemetryConfig.fromEnv(),
      loginConfig: LoginThrottleConfig = LoginThrottleConfig.Defaults,
      loginClock: Clock = SystemClock,
      signIn: ConnectorSignInSettings = signInSettings
  ): Route = {
    val dataSourceRepo = new DataSourceRepository(ctx)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)
    assembled = new ApiRoutes(
      new DashboardRepository(ctx), new PanelRepository(ctx), dataSourceRepo, new ResourcePermissionRepository(ctx), stubFileSystem,
      restDriver,
      new UserRepository(db), sessionRepo, new UserPreferenceRepository(db), pipelineRepo, new PipelineStepRepository(ctx),
      new PipelineRunCache(),
      pipelineRunRepo = runRepo,
      auditEventRepo = auditRepo,
      apiTokenRepo = tokenRepo,
      rateLimitConfig = rateLimitConfig,
      pipelineRunGuardConfig = guardConfig,
      productTelemetryConfig = telemetryConfig,
      loginThrottleConfig = loginConfig,
      loginThrottleClock = loginClock,
      dbContext = ctx,
      connectorSignIn = signIn
    )
    assembled.routes
  }

  /** A request as `user`: session cookie, the CSRF header and an allowed `Origin`, as a cross-site browser sends it. */
  protected def asUser(user: String, method: HttpMethod, path: String, body: Option[String] = None): HttpRequest = {
    val base = HttpRequest(method, path)
    withOrigin(body.fold(base)(b => base.withEntity(HttpEntity(ContentTypes.`application/json`, b))))
      .addHeader(Cookie(SessionCookies.Name -> tokenOf(user)))
      .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
  }

  protected def seedDataset(owner: String): String = {
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, 'ds', 'dataset', '{"columns":[],"rows":[]}', $owner::uuid, now(), now())"""
    ))
    id
  }
}
