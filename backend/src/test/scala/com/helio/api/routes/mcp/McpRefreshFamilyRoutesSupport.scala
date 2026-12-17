package com.helio.api.routes.mcp

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.api.ApiRoutes
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.auth.ApiTokenService
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.JsonSchemaValidation
import com.networknt.schema.JsonSchema
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.security.MessageDigest
import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[McpRefreshFamilyRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait McpRefreshFamilyRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var appDb: JdbcBackend.Database        = _
  protected var privilegedDb: JdbcBackend.Database = _
  protected var ctx: DbContext                     = _
  protected var routes: Route                      = _

  protected val userIdA  = "00000000-0000-0000-0000-0000000000aa"
  protected val userIdB  = "00000000-0000-0000-0000-0000000000bb"
  protected val sessionA = "valid-session-a"

  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(if (token == sessionA) Some(AuthenticatedUser(UserId(userIdA))) else None)
  }

  protected val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  protected lazy val createRequestSchema  = JsonSchemaValidation.compile("mcp/mcp-refresh-family-create-request.schema.json")
  protected lazy val createResponseSchema = JsonSchemaValidation.compile("mcp/mcp-refresh-family-create-response.schema.json")
  protected lazy val rotateRequestSchema  = JsonSchemaValidation.compile("mcp/mcp-refresh-family-rotate-request.schema.json")
  protected lazy val rotateResponseSchema = JsonSchemaValidation.compile("mcp/mcp-refresh-family-rotate-response.schema.json")
  protected lazy val conflictSchema       = JsonSchemaValidation.compile("mcp/mcp-refresh-family-conflict-response.schema.json")

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superDs = embeddedPostgres.getPostgresDatabase
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()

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
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
    } finally superConn.close()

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
    val ec               = typedSystem.executionContext
    val dataSourceRepo   = new DataSourceRepository(ctx)(ec)
    routes = new ApiRoutes(
      new DashboardRepository(ctx)(ec), new PanelRepository(ctx)(ec), dataSourceRepo,
      new ResourcePermissionRepository(ctx)(ec), stubFileSystem,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      new UserRepository(appDb)(ec), stubSessionRepo, new UserPreferenceRepository(appDb)(ec),
      new PipelineRepository(ctx, dataSourceRepo)(ec), new PipelineStepRepository(ctx)(ec),
      new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, new PipelineRepository(ctx, dataSourceRepo)(ec))(ec),
      apiTokenRepo = new ApiTokenRepository(ctx)(ec),
      auditEventRepo = new AuditEventRepository(ctx)(ec),
      dbContext = ctx
    ).routes

    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userIdA::uuid, 'a@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userIdB::uuid, 'b@helio.test', now())""",
      // HEL-1716 D6: POST /api/tokens inserts only while the calling session ROW exists.
      sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
             VALUES (${TokenHashing.sha256Hex(sessionA)}, $userIdA::uuid, now(), now() + interval '1 day')"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close()
    privilegedDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def cleanDb(): Unit =
    await(ctx.withSystemContext(sqlu"TRUNCATE TABLE api_tokens, pipelines, data_sources CASCADE"))

  protected def sha(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8")).map("%02x".format(_)).mkString

  protected def bearer(token: String)        = Authorization(OAuth2BearerToken(token))
  protected def sessionCookie(token: String) = Cookie(SessionCookies.Name -> token)
  protected def csrfHeader                   = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
  protected def json(body: String)           = HttpEntity(ContentTypes.`application/json`, body)

  protected val Resource = "https://mcp.example/mcp"

  /** A PAT for `session`'s user through the real route; returns (id, raw). */
  protected def createPat(session: String, body: String = """{"name":"MCP connector: t","expiresInDays":90}"""): (String, String) =
    Post("/api/tokens", json(body)).addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      val f = responseAs[String].parseJson.asJsObject.fields
      (f("id").convertTo[String], f("token").convertTo[String])
    }

  /** A PAT for user B, minted directly (the stub session repo knows only user A). */
  protected def createPatForB(): (String, String) = {
    val id  = UUID.randomUUID().toString
    val raw = ApiTokenService.generateRawToken()
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, expires_at)
             VALUES ($id::uuid, $userIdB::uuid, ${sha(raw)}, 'b', now() + interval '90 days')"""
    ))
    (id, raw)
  }

  protected def createBody(client: String, jti: String, resource: String = Resource): String =
    JsObject("clientIdHash" -> JsString(sha(client)), "resource" -> JsString(resource), "jtiHash" -> JsString(sha(jti))).compactPrint

  protected def rotateBody(client: String, presented: String, next: String, resource: String = Resource): String =
    JsObject(
      "clientIdHash" -> JsString(sha(client)), "resource" -> JsString(resource),
      "presentedJtiHash" -> JsString(sha(presented)), "nextJtiHash" -> JsString(sha(next))
    ).compactPrint

  protected def validate(schema: JsonSchema, body: String): Unit =
    withClue(s"schema violations for $body: ") { JsonSchemaValidation.validationErrors(schema, body) shouldBe empty }

  protected def createFamily(pat: String, client: String = "client-1", jti: String = "jti-0"): String = {
    val body = createBody(client, jti)
    validate(createRequestSchema, body)
    Post("/api/mcp-refresh-families", json(body)).addHeader(bearer(pat)) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      validate(createResponseSchema, responseAs[String])
      responseAs[String].parseJson.asJsObject.fields("familyId").convertTo[String]
    }
  }

  protected def rotateStatus(pat: String, familyId: String, body: String): (StatusCode, String) =
    Post(s"/api/mcp-refresh-families/$familyId/rotate", json(body)).addHeader(bearer(pat)) ~> routes ~> check {
      (status, responseAs[String])
    }

  protected def familyRow(id: String): Option[(String, Int)] =
    await(ctx.withSystemContext(
      sql"SELECT current_jti_hash, generation FROM mcp_refresh_families WHERE id = $id::uuid".as[(String, Int)].headOption
    ))

  protected def count(sqlText: DBIO[Int]): Int = await(ctx.withSystemContext(sqlText))
  protected def patExists(id: String): Boolean =
    count(sql"SELECT COUNT(*) FROM api_tokens WHERE id = $id::uuid".as[Int].head) == 1

  protected def awaitAudit(tokenId: String): Vector[(String, String)] = {
    val deadline = System.nanoTime() + 5.seconds.toNanos
    def read() = await(ctx.withSystemContext(
      sql"SELECT metadata::text, source FROM audit_events WHERE action = 'token.revoke' AND resource_id = $tokenId".as[(String, String)]
    )).toVector
    var rows = read()
    while (rows.isEmpty && System.nanoTime() < deadline) { Thread.sleep(50); rows = read() }
    rows
  }
}
