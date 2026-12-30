package com.helio.testsupport.twitch

import com.helio.api.{ApiRoutes, JsonProtocols}
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.email.{AppOrigin, EmailProvider}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ConnectorCredentialRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.twitch.TwitchGrantRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.twitch.{TwitchHttp, TwitchSettings, TwitchTokenClient, TwitchTokenProvider}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.RlsTestRoleGrants
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethod, HttpMethods, HttpRequest, HttpResponse, RequestEntity, Uri}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.security.SecureRandom
import java.util.{Base64, UUID}
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

final case class Answer(status: Int, body: String, headers: Map[String, String]) {
  def json: JsObject = body.parseJson.asJsObject
}

/** The real `ApiRoutes` tree over an embedded Postgres with a NON-bypass app role and `helio_privileged`, Twitch being [[FakeTwitch]] on
 *  loopback. Any host other than 127.0.0.1 is recorded as an escape and refused, and `afterAll` fails the suite if there was one. */
trait TwitchFixture extends HelioRouteTest with BeforeAndAfterAll with BeforeAndAfterEach with JsonProtocols { this: AnyWordSpec with Matchers =>

  protected implicit lazy val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected lazy val testEc: ExecutionContext                   = typedSystem.executionContext

  protected val ownerA = "00000000-0000-0000-0000-0000000000a1" // tier owner
  protected val ownerB = "00000000-0000-0000-0000-0000000000a2" // tier owner
  protected val freeC  = "00000000-0000-0000-0000-0000000000a3" // tier free

  protected val fake    = new FakeTwitch
  protected val escapes = new ConcurrentLinkedQueue[String]()

  private var pg: EmbeddedPostgres                = _
  private var pools: List[JdbcBackend.Database]   = Nil
  protected var superDb: JdbcBackend.Database     = _
  protected var ctx: DbContext                    = _
  protected var routes: Route                     = _
  protected var apiRoutes: ApiRoutes              = _

  protected val keyedBackend: EncryptedSecretBackend = {
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2257")))
  }

  protected def onlyLoopback(host: String): Try[Array[InetAddress]] =
    if (host == "127.0.0.1") Success(Array(InetAddress.getByName("127.0.0.1")))
    else { escapes.add(host); Failure(new java.net.UnknownHostException("not loopback")) }

  protected def twitchHttp(): TwitchHttp = new TwitchHttp(fake.base, fake.base, onlyLoopback, (_, _) => false)

  protected def flags(spec: String = "twitchSource=owner"): FeatureFlagResolver =
    FeatureFlagResolver.build(FeatureFlags.all, Some(spec), log = FeatureFlagLog.Silent)

  protected def settings(): TwitchSettings = TwitchSettings(
    clientId = Some(fake.ClientId), clientSecret = Some(fake.ClientSecret),
    redirectUri = Some("https://api.helio.test/api/twitch/oauth/callback"), http = Some(twitchHttp()), secretBackend = Some(keyedBackend)
  )

  private val sessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      if (token == "broken-session") Future.failed(new RuntimeException("session store is down"))
      else Future.successful(Map("s-a" -> ownerA, "s-b" -> ownerB, "s-c" -> freeC).get(token).map(id => AuthenticatedUser(UserId(id))))
  }

  private val noFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  private def pool(role: String, size: Int): JdbcBackend.Database = {
    val cfg = new HikariConfig()
    cfg.setDataSource(pg.getPostgresDatabase)
    cfg.setMaximumPoolSize(size)
    cfg.setConnectionInitSql(s"SET ROLE $role")
    val db = JdbcBackend.Database.forDataSource(new HikariDataSource(cfg), Some(size))
    pools = db :: pools
    db
  }

  /** A second backend instance's database access: its own app and privileged pools. */
  protected def newContext(): DbContext = new DbContext(pool("helio_app_test", 6), pool("helio_privileged", 4))(testEc)

  protected def buildRoutes(resolver: FeatureFlagResolver = flags(), twitch: TwitchSettings = settings()): ApiRoutes = {
    val dataSourceRepo = new DataSourceRepository(ctx)(testEc)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(testEc)
    new ApiRoutes(
      new DashboardRepository(ctx)(testEc), new PanelRepository(ctx)(testEc), dataSourceRepo,
      new ResourcePermissionRepository(ctx)(testEc), noFileSystem,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      new UserRepository(superDb)(testEc), sessionRepo, new UserPreferenceRepository(superDb)(testEc),
      pipelineRepo, new PipelineStepRepository(ctx)(testEc), new PipelineRunCache(),
      pipelineRunRepo = new PipelineRunRepository(ctx)(testEc),
      apiTokenRepo = new ApiTokenRepository(ctx)(testEc),
      auditEventRepo = new AuditEventRepository(ctx)(testEc),
      googleClientId = "g", googleClientSecret = "g", googleRedirectUri = "http://localhost/api/auth/google/callback",
      dbContext = ctx,
      emailProvider = Some(EmailProvider(None, AppOrigin.parse("https://app.helio.test").toOption)),
      featureFlags = resolver,
      twitch = twitch
    )
  }

  protected def grantRepo(context: DbContext): TwitchGrantRepository =
    new TwitchGrantRepository(context, new ConnectorCredentialRepository(context, keyedBackend)(testEc))(testEc)

  protected def tokenClient(): TwitchTokenClient =
    new TwitchTokenClient(twitchHttp(), fake.ClientId, fake.ClientSecret, "https://api.helio.test/api/twitch/oauth/callback")(testEc)

  protected def provider(repo: TwitchGrantRepository): TwitchTokenProvider = new TwitchTokenProvider(repo, tokenClient())(typedSystem)

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    val conn = pg.getPostgresDatabase.getConnection
    try {
      val stmt = conn.createStatement()
      stmt.execute("CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN")
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.close()
    } finally conn.close()
    superDb = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(8))
    pools = superDb :: pools
    ctx = newContext()
    sql(sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES
               ($ownerA::uuid, 'a@hel2257.test', now(), 'owner'), ($ownerB::uuid, 'b@hel2257.test', now(), 'owner'),
               ($freeC::uuid, 'c@hel2257.test', now(), 'free')""")
    apiRoutes = buildRoutes()
    routes = apiRoutes.routes
  }

  override def beforeEach(): Unit = {
    super.beforeEach()
    sql(sqlu"TRUNCATE TABLE twitch_grants, twitch_grant_states, connector_credentials, data_sources, pipelines CASCADE")
    fake.reset()
  }

  override def afterAll(): Unit = {
    try {
      escapes.isEmpty shouldBe true
      ()
    } finally {
      fake.stop(); pools.foreach(_.close()); pg.close(); super.afterAll()
    }
  }

  protected def await[A](f: Future[A]): A = Await.result(f, 40.seconds)
  protected def sql[A](action: slick.dbio.DBIOAction[A, slick.dbio.NoStream, Nothing]): A = await(superDb.run(action))
  protected def count(table: String): Int = sql(sql"SELECT count(*) FROM #$table".as[Int].head)

  // ---- HTTP ----

  // A def: a spec that rebuilds `routes` per test (a fresh request-limit budget) is served by the new tree.
  private var built: (Route, HttpRequest => Future[HttpResponse]) = _
  private def handler: HttpRequest => Future[HttpResponse] = {
    if (built == null || (built._1 ne routes)) built = routes -> Route.toFunction(routes)(system.classicSystem)
    built._2
  }

  protected def request(method: HttpMethod, uri: String, session: Option[String] = Some("s-a"), body: Option[String] = None): HttpRequest = {
    val base = HttpRequest(method, Uri(uri), entity = body.fold(HttpEntity.Empty: RequestEntity)(b => HttpEntity(ContentTypes.`application/json`, b)))
    session.fold(base)(s => base.addHeader(Cookie(SessionCookies.Name -> s)).addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)))
  }

  protected def sendF(req: HttpRequest, through: Option[Route] = None): Future[Answer] = {
    val h = through.fold(handler)(r => Route.toFunction(r)(system.classicSystem))
    h(req).flatMap(res => res.entity.toStrict(30.seconds, 16L * 1024 * 1024)(materializer).map { e =>
      Answer(res.status.intValue(), e.data.utf8String, res.headers.map(x => x.name().toLowerCase -> x.value()).toMap)
    })
  }

  protected def send(req: HttpRequest, through: Option[Route] = None): Answer = await(sendF(req, through))

  protected def get(uri: String, session: String = "s-a"): Answer     = send(request(HttpMethods.GET, uri, Some(session)))
  protected def post(uri: String, body: Option[String] = None, session: String = "s-a"): Answer =
    send(request(HttpMethods.POST, uri, Some(session), body))

  /** Starts the flow and returns the consent URL's query. */
  protected def startFlow(session: String = "s-a"): Map[String, String] = {
    val answer = post("/api/twitch/oauth/start", session = session)
    withClue(answer.body)(answer.status shouldBe 200)
    Uri(answer.json.fields("authorizationUrl").asInstanceOf[JsString].value).query().toMap
  }

  /** The callback as the browser makes it; returns the status code in the redirect. */
  protected def callback(state: String, code: String = fake.GoodCode, session: Option[String] = Some("s-a"), extra: String = ""): String = {
    val answer = send(request(HttpMethods.GET, s"/api/twitch/oauth/callback?code=$code&state=$state$extra", session))
    withClue(answer.body)(answer.status shouldBe 302)
    answer.headers("location").split("twitch=").last
  }

  protected def connect(session: String = "s-a"): Unit = {
    callback(startFlow(session)("state"), session = Some(session)) shouldBe "connected"
    ()
  }

  protected def createBody(dataset: String, name: String = "tw"): String =
    JsObject("name" -> JsString(name), "type" -> JsString("twitch"), "config" -> JsObject("dataset" -> JsString(dataset))).compactPrint

  protected def createSource(dataset: String = "current_stream", session: String = "s-a"): String = {
    val answer = post("/api/sources", Some(createBody(dataset)), session)
    withClue(answer.body)(answer.status shouldBe 201)
    withClue(answer.body)(answer.json.fields.get("fetchError").filter(_ != JsNull) shouldBe None)
    answer.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
  }

  protected def preview(sourceId: String, session: String = "s-a"): Answer = get(s"/api/sources/$sourceId/preview", session)

  protected def rows(answer: Answer): Vector[JsObject] = {
    withClue(answer.body)(answer.status shouldBe 200)
    answer.json.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject)
  }

  // ---- grant state, moved by SQL (the database clock judges every time rule) ----

  protected def expireAccess(user: String = ownerA): Unit = {
    sql(sqlu"UPDATE twitch_grants SET access_expires_at = now() - interval '1 second' WHERE user_id = $user::uuid"); ()
  }

  protected def staleValidation(user: String = ownerA): Unit = {
    sql(sqlu"UPDATE twitch_grants SET last_validated_at = now() - interval '2 hours', validation_attempted_at = NULL WHERE user_id = $user::uuid"); ()
  }

  protected def reconnectNeeded(user: String = ownerA): Boolean =
    sql(sql"SELECT (refresh_credential_id IS NULL)::text FROM twitch_grants WHERE user_id = $user::uuid".as[String].head) == "true"
}
