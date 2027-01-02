package com.helio.testsupport

import com.helio.api._
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.util.Clock
import com.helio.infrastructure.email.EmailProvider
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, MfaRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, ImageUploadRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.account.AccountDeletionService
import com.helio.services.sources.StoredObjectDeletionService
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender, TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethod, HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.Path
import java.time.{Duration, Instant}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** HEL-562: the whole route tree and the deletion job on the PRODUCTION shape of row level security: the schema migrated by a
 *  NOSUPERUSER NOBYPASSRLS owner, the app pool as that role, the privileged pool as `helio_privileged`. `superDb` only seeds
 *  and looks. No blanket grant is added, so a grant the migrations miss fails here. */
abstract class AccountDeletionHarness
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with TempDirectorySupport
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var pg: EmbeddedPostgres                 = _
  private var appDb: JdbcBackend.Database          = _
  protected var privilegedDb: JdbcBackend.Database = _
  protected var superDb: JdbcBackend.Database      = _
  protected var ctx: DbContext                     = _
  protected var api: ApiRoutes                     = _
  protected var routes: Route                      = _
  protected var uploads: Path                      = _
  protected var files: LocalFileSystem             = _

  /** The job's and the drain's clock; `later` moves it, so no spec waits. */
  protected object clock extends Clock {
    @volatile private var offset = Duration.ZERO
    def now(): Instant                   = Instant.now().plus(offset)
    def later(minutes: Long): Unit       = offset = offset.plusMinutes(minutes)
    def reset(): Unit                    = offset = Duration.ZERO
  }

  /** The only sender these specs have: without it `ApiRoutes` would read the developer's email settings and send real mail. */
  protected val mail = new RecordingEmailSender()

  protected val OwnerList: Set[String] = Set("boss@owners.test", "deputy@owners.test")

  /** The deletion job on this spec's clock, with a fixed owner list. */
  protected def deletionJob(afterStep: String => Future[Unit] = _ => Future.unit, owners: Set[String] = OwnerList): AccountDeletionService =
    api.accountDeletionJob(clock, afterStep, owners)

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  protected def run(action: DBIO[Int]): Int = await(superDb.run(action))

  protected def text(query: String): Vector[String] = await(superDb.run(sql"#$query".as[String]))

  protected def count(from: String): Int = text(s"SELECT count(*) FROM $from").head.toInt

  /** Several statements as the superuser, in one transaction (the V99 trigger wants a pipeline's root at commit). */
  protected def script(statements: String): Unit =
    await(superDb.run(SimpleDBIO { c =>
      val s = c.connection.createStatement()
      try { s.execute(s"BEGIN; $statements; COMMIT;"); () } finally s.close()
    }))

  protected def featureFlagsFor: FeatureFlagResolver = FeatureFlagResolver.default

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val c = pg.getPostgresDatabase.getConnection
    try {
      val s = c.createStatement()
      Seq(
        "CREATE ROLE helio_owner_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'",
        "ALTER SCHEMA public OWNER TO helio_owner_test",
        "GRANT CREATE, USAGE ON SCHEMA public TO helio_owner_test",
        "CREATE ROLE helio_privileged BYPASSRLS NOLOGIN",
        "GRANT helio_privileged TO helio_owner_test WITH ADMIN OPTION"
      ).foreach(s.execute)
      s.close()
    } finally c.close()
    val url = pg.getJdbcUrl("helio_owner_test", "postgres")
    Flyway.configure().dataSource(url, "helio_owner_test", "test").locations("classpath:db/migration").load().migrate()

    def pool(role: Option[String]): JdbcBackend.Database = {
      val cfg = new HikariConfig()
      cfg.setJdbcUrl(url); cfg.setUsername("helio_owner_test"); cfg.setPassword("test"); cfg.setMaximumPoolSize(5)
      cfg.addDataSourceProperty("stringtype", "unspecified")
      role.foreach(r => cfg.setConnectionInitSql(s"SET ROLE $r"))
      JdbcBackend.Database.forDataSource(new HikariDataSource(cfg), Some(5))
    }
    appDb        = pool(None)
    privilegedDb = pool(Some("helio_privileged"))
    superDb      = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(5))
    ctx          = new DbContext(appDb, privilegedDb)

    uploads = newTempDir("hel562-uploads")
    files   = new LocalFileSystem(uploads)
    val dataSourceRepo = new DataSourceRepository(ctx)
    api = new ApiRoutes(
      new DashboardRepository(ctx), new PanelRepository(ctx), dataSourceRepo, new ResourcePermissionRepository(ctx), files,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP")))), new UserRepository(appDb),
      new SlickUserSessionRepository(appDb), new UserPreferenceRepository(appDb), new PipelineRepository(ctx, dataSourceRepo),
      new PipelineStepRepository(ctx), new PipelineRunCache(),
      pipelineScheduleRepo = new PipelineScheduleRepository(ctx),
      pipelineRunRepo = new PipelineRunRepository(ctx),
      apiTokenRepo = new ApiTokenRepository(ctx),
      imageUploadRepo = new ImageUploadRepository(ctx),
      alertRuleRepo = new AlertRuleRepository(ctx),
      alertEventRepo = new AlertEventRepository(ctx),
      agentPreferencesRepo = new AgentPreferencesRepository(ctx),
      agentMemoryRepo = new AgentMemoryRepository(ctx),
      mfaRepo = new MfaRepository(appDb),
      auditEventRepo = new AuditEventRepository(ctx),
      clientIpEnv = Map.empty,
      featureFlags = featureFlagsFor,
      dbContext = ctx,
      emailProvider = Some(EmailProvider(Some(mail), None))
    )
    routes = api.routes
  }

  override def afterAll(): Unit = {
    if (appDb != null) { appDb.close(); privilegedDb.close(); superDb.close() }
    if (pg != null) pg.close()
    super.afterAll()
  }

  protected def drain(): Int =
    await(new StoredObjectDeletionService(new StoredObjectDeletionRepository(ctx), files, clock, batchSize = 500).runPass())

  protected def json(s: String): HttpEntity.Strict = HttpEntity(ContentTypes.`application/json`, s)

  private val csrf = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  /** A browser request in `session`, with the CSRF header. */
  protected def browser(method: HttpMethod, path: String, session: String, body: Option[String] = None): HttpRequest = {
    val base = HttpRequest(method, path).addHeader(Cookie(SessionCookies.Name -> session)).addHeader(csrf)
    body.fold(base)(b => base.withEntity(json(b)))
  }

  final case class Account(id: String, email: String, password: String, session: String)

  /** Registers through the API, so the account has a real password hash and a real session. */
  protected def register(name: String, password: String = "correct horse battery"): Account = {
    val email = s"$name@hel562.test"
    val body  = s"""{"email":"$email","password":"$password","displayName":"$name"}"""
    HttpRequest(HttpMethods.POST,"/api/auth/register").withEntity(json(body)) ~> routes ~> check {
      val session = header[`Set-Cookie`].get.cookie.value
      val id      = responseAs[String].parseJson.asJsObject.fields("user").asJsObject.fields("id").convertTo[String]
      Account(id, email, password, session)
    }
  }
}
