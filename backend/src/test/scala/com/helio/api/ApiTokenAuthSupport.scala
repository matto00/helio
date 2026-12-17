package com.helio.api

import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.services.auth.ApiTokenService
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.RlsTestRoleGrants
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[ApiTokenAuthSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait ApiTokenAuthSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var appDb: JdbcBackend.Database        = _ // SET ROLE helio_app_test (RLS enforced)
  protected var privilegedDb: JdbcBackend.Database = _ // SET ROLE helio_privileged (BYPASSRLS)
  protected var ctx: DbContext                     = _
  protected var apiTokenRepo: ApiTokenRepository   = _
  protected var routes: Route                      = _

  protected val userIdA = "00000000-0000-0000-0000-0000000000aa"
  protected val userIdB = "00000000-0000-0000-0000-0000000000bb"
  protected val sessionA = "valid-session-a"
  protected val sessionB = "valid-session-b"

  // Stub session repo: PAT resolution is what this spec exercises for real,
  // while session auth (already covered elsewhere) bootstraps token creation.
  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(token match {
        case `sessionA` => Some(AuthenticatedUser(UserId(userIdA)))
        case `sessionB` => Some(AuthenticatedUser(UserId(userIdB)))
        case _          => None
      })
  }

  protected val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    val superDs = embeddedPostgres.getPostgresDatabase
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    // Non-BYPASSRLS app role + grants — identical setup to RlsOwnerTablesSpec
    // so RLS policies genuinely evaluate on the app pool.
    val superConn = superDs.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute(
        """DO $$ BEGIN
          |  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'helio_app_test') THEN
          |    CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN;
          |  END IF;
          |END $$""".stripMargin
      )
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
      RlsTestRoleGrants.grantAndProve(superConn, "helio_app_test")
    } finally {
      superConn.close()
    }

    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx = new DbContext(appDb, privilegedDb)(typedSystem.executionContext)

    val routeEc            = typedSystem.executionContext
    val dashboardRepo      = new DashboardRepository(ctx)(routeEc)
    val panelRepo          = new PanelRepository(ctx)(routeEc)
    val dataSourceRepo     = new DataSourceRepository(ctx)(routeEc)
    val userRepo           = new UserRepository(appDb)(routeEc)
    val userPreferenceRepo = new UserPreferenceRepository(appDb)(routeEc)
    val permissionRepo     = new ResourcePermissionRepository(ctx)(routeEc)
    val pipelineRepo       = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    val pipelineStepRepo   = new PipelineStepRepository(ctx)(routeEc)
    apiTokenRepo           = new ApiTokenRepository(ctx)(routeEc)

    routes = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      stubFileSystem,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      userRepo, stubSessionRepo, userPreferenceRepo,
      pipelineRepo, pipelineStepRepo,
      new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
      apiTokenRepo = apiTokenRepo,
      dbContext = ctx
    ).routes

    // Seed the two owners (privileged: users has no RLS but the pool is the
    // canonical seeding path).
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userIdA::uuid, 'a@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userIdB::uuid, 'b@helio.test', now())""",
      // HEL-1716 D6: POST /api/tokens inserts only while the calling session ROW exists, so the stubbed sessions get real rows.
      sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
             VALUES (${TokenHashing.sha256Hex(sessionA)}, $userIdA::uuid, now(), now() + interval '1 day')""",
      sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
             VALUES (${TokenHashing.sha256Hex(sessionB)}, $userIdB::uuid, now(), now() + interval '1 day')"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close()
    privilegedDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** Truncate mutable state between tests via the privileged pool so cleanup
   *  is never gated by RLS. Users are kept. HEL-369: `pipelines`/`data_types`/
   *  `data_sources` added for the scoped-token mint-time ownership/editor
   *  checks below. */
  protected def cleanDb(): Unit =
    await(ctx.withSystemContext(
      sqlu"TRUNCATE TABLE api_tokens, resource_permissions, panels, dashboards, pipelines, data_sources CASCADE"
    ))

  /** HEL-369: seed a pipeline (+ its required data_source/data_type FK rows)
   *  owned by `ownerUserId`, for scoped-token mint-time validation and the
   *  scope-confinement tests below. Mirrors `PipelineRunRoutesSpec`'s
   *  `seedPipelineWithDtId` raw-SQL fixture pattern. */
  protected def seedPipelineOwnedBy(ownerUserId: String): String = {
    val dsId = UUID.randomUUID().toString
    val dtId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $ownerUserId::uuid, now(), now())""",
      
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $ownerUserId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    pid
  }

  /** Grant `role` ("editor"/"viewer") on `pipelineId` to `granteeUserId`, via
   *  the real `POST /api/pipelines/:id/permissions` route (session-authenticated
   *  as the pipeline owner). */
  protected def grantPipelinePermission(ownerSession: String, pipelineId: String, granteeUserId: String, role: String): Unit =
    Post(s"/api/pipelines/$pipelineId/permissions", jsonEntity(s"""{"granteeId":"$granteeUserId","role":"$role"}"""))
      .addHeader(sessionCookie(ownerSession)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
    }

  // HEL-287: session auth (sessionA/sessionB below) moved from an
  // `Authorization` bearer header to a `helio_session` cookie; PAT auth
  // (`bearer`, used with actual `helio_pat_...` tokens) is unaffected — it
  // remains the sole surviving `Authorization` header credential. Mutating
  // session-cookie requests also need the CSRF header.
  protected def bearer(token: String) = Authorization(OAuth2BearerToken(token))
  protected def sessionCookie(token: String) = Cookie(SessionCookies.Name -> token)
  protected def csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  protected def jsonEntity(body: String) = HttpEntity(ContentTypes.`application/json`, body)

  /** Create a PAT through the real route (session-cookie authenticated) and
   *  return (id, rawToken). */
  protected def createPat(session: String, name: String, body: Option[String] = None): (String, String) = {
    val payload = body.getOrElse(s"""{"name":"$name"}""")
    Post("/api/tokens", jsonEntity(payload)).addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      val fields = responseAs[String].parseJson.asJsObject.fields
      (fields("id").convertTo[String], fields("token").convertTo[String])
    }
  }

  protected def createDashboard(session: String, name: String): Unit =
    Post("/api/dashboards", jsonEntity(s"""{"name":"$name"}""")).addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
    }

  /** HEL-369: variant returning the created dashboard's id, needed by the
   *  scoped-token-on-public-route regression test below (targets
   *  `GET /api/dashboards/:id/panels`). */
  protected def createDashboardReturningId(session: String, name: String): String =
    Post("/api/dashboards", jsonEntity(s"""{"name":"$name"}""")).addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  /** GET /api/dashboards as a PAT (`authToken` is always a `helio_pat_...`
   *  raw token in this spec — session auth never reaches this helper). */
  protected def dashboardNames(authToken: String): Set[String] =
    Get("/api/dashboards").addHeader(bearer(authToken)) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
        .fields("items").convertTo[Vector[JsValue]]
        .map(_.asJsObject.fields("name").convertTo[String])
        .toSet
    }
}
