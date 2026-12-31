package com.helio.api.routes.googlesheets

import com.helio.api.ApiRoutes
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.{GoogleSheetsApi, RestApiConnectorDriver}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.util.Clock
import com.helio.infrastructure.email.{AppOrigin, EmailProvider}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ConnectorCredentialRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.googlesheets.{GoogleSheetsGrantRepository, GoogleSheetsGrantStateRepository}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsSettings, GoogleSheetsTokenProvider, GoogleTokenClient, GoogleTokenGrant}
import com.helio.services.sources.ContentSourceSupport
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.domain.features.FeatureFlagResolver
import com.helio.testsupport.{FeatureFlagTestSupport, JsonSchemaValidation, RlsTestRoleGrants}
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes, Uri}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.net.InetAddress
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** A settable wall clock, so a spec moves "now" instead of sleeping. */
final class MutableClock(start: Instant) extends Clock {
  @volatile private var current: Instant = start
  override def now(): Instant            = current
  def set(instant: Instant): Unit        = current = instant
}

/** The token client the specs hand the routes: Google is never called. Each leg records its arguments and answers
 *  whatever `onExchange` / `onRefresh` currently produce. */
final class StubGoogleTokenClient(redirectUri: String)(implicit sys: ActorSystem[_])
    extends GoogleTokenClient("test-client", "test-secret", redirectUri) {

  val exchangeCalls = new ConcurrentLinkedQueue[(String, String)]()
  val refreshCalls  = new ConcurrentLinkedQueue[String]()
  val revokeCalls   = new ConcurrentLinkedQueue[String]()
  @volatile var onRevoke: String => Future[Boolean] = _ => Future.successful(true)

  override protected def revokeImpl(refreshToken: String): Future[Boolean] = {
    revokeCalls.add(refreshToken)
    onRevoke(refreshToken)
  }

  @volatile var onExchange: (String, String) => Future[GoogleTokenGrant] = StubGoogleTokenClient.defaultExchange
  @volatile var onRefresh: String => Future[GoogleTokenGrant]            = StubGoogleTokenClient.defaultRefresh

  override protected def exchangeCodeImpl(code: String, codeVerifier: String): Future[GoogleTokenGrant] = {
    exchangeCalls.add((code, codeVerifier))
    onExchange(code, codeVerifier)
  }

  override protected def refreshImpl(refreshToken: String): Future[GoogleTokenGrant] = {
    refreshCalls.add(refreshToken)
    onRefresh(refreshToken)
  }

  def reset(): Unit = {
    exchangeCalls.clear()
    refreshCalls.clear()
    revokeCalls.clear()
    onRevoke = _ => Future.successful(true)
    onExchange = StubGoogleTokenClient.defaultExchange
    onRefresh  = StubGoogleTokenClient.defaultRefresh
  }
}

object StubGoogleTokenClient {
  val AccessToken1  = "stub-access-token-1"
  val RefreshToken1 = "stub-refresh-token-1"
  val AccessToken2  = "stub-access-token-2"

  val defaultExchange: (String, String) => Future[GoogleTokenGrant] =
    (_, _) => Future.successful(GoogleTokenGrant(AccessToken1, Some(RefreshToken1), 3600L, GoogleSheetsScopes.Readonly))
  val defaultRefresh: String => Future[GoogleTokenGrant] =
    _ => Future.successful(GoogleTokenGrant(AccessToken2, None, 3600L, GoogleSheetsScopes.Readonly))
}

/** One embedded Postgres under a NON-bypass app role (RLS really runs), the real `ApiRoutes` tree over it, and the
 *  Google Sheets repositories, for every HEL-492 spec. The app role is `helio_app_test` (owner policies apply to it; a
 *  superuser would skip them). */
trait GoogleSheetsGrantFixture extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres            = _
  protected var appDb: JdbcBackend.Database                   = _
  protected var privilegedDb: JdbcBackend.Database            = _
  private var superDb: JdbcBackend.Database                   = _
  protected var ctx: DbContext                                = _
  /** Both pools are the SUPERUSER datasource: RLS is bypassed, as in dev and CI. Proves SQL predicates RLS would mask. */
  protected var bypassCtx: DbContext                          = _
  protected var credentialRepo: ConnectorCredentialRepository = _
  protected var stateRepo: GoogleSheetsGrantStateRepository   = _
  protected var grantRepo: GoogleSheetsGrantRepository        = _
  protected var routes: Route                                 = _

  protected val userIdA                   = "00000000-0000-0000-0000-0000000000aa"
  protected val userIdB                   = "00000000-0000-0000-0000-0000000000bb"
  protected val sessionA                  = "valid-session-a"
  protected val sessionB                  = "valid-session-b"
  protected val stale                     = "stale-session"
  protected val broken                    = "broken-session"
  protected val RedirectUri               = "https://api.helio.test/api/google-sheets/oauth/callback"
  protected val AppOriginValue: AppOrigin = AppOrigin.parse("https://app.helio.test").toOption.get

  protected val clock         = new MutableClock(Instant.parse("2026-12-18T12:00:00Z"))
  protected lazy val stub     = new StubGoogleTokenClient(RedirectUri)

  protected val sessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      token match {
        case `sessionA` => Future.successful(Some(AuthenticatedUser(UserId(userIdA))))
        case `sessionB` => Future.successful(Some(AuthenticatedUser(UserId(userIdB))))
        case `broken`   => Future.failed(new RuntimeException("session store is down"))
        case _          => Future.successful(None)
      }
  }

  private val noFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  /** A real key, so encryption works; `noKeyBackend` has none, so every encrypt fails. */
  protected val keyedBackend: EncryptedSecretBackend = {
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel492-test-key"))
    )
  }
  protected val noKeyBackend: EncryptedSecretBackend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map.empty))

  /** The full route tree. `redirect` / `origin` are the two deploy-time settings the flow needs. */
  protected def buildRoutes(
      redirect: Option[String] = Some(RedirectUri),
      origin: Option[AppOrigin] = Some(AppOriginValue),
      backend: EncryptedSecretBackend = keyedBackend,
      realClientEndpoint: Option[String] = None,
      // HEL-2216 D2b: Sheets is off by default (as in production), so these specs pass an explicit Sheets-on resolver as set-up.
      flags: FeatureFlagResolver = FeatureFlagTestSupport.sheetsOn
  ): Route = buildApiRoutes(redirect, origin, backend, realClientEndpoint, flags).routes

  /** The same tree as an `ApiRoutes`, for a spec that reads through a real driver (`restDriver`, with the shared token provider, the Sheets
   *  base address and an egress rule that lets its local fake through) or needs the run service. */
  protected def buildApiRoutes(
      redirect: Option[String] = Some(RedirectUri),
      origin: Option[AppOrigin] = Some(AppOriginValue),
      backend: EncryptedSecretBackend = keyedBackend,
      realClientEndpoint: Option[String] = None,
      flags: FeatureFlagResolver = FeatureFlagTestSupport.sheetsOn,
      restDriver: Option[RestApiConnectorDriver] = None,
      apiBaseUrl: String = GoogleSheetsApi.BaseUrl,
      tokenProvider: Option[GoogleSheetsTokenProvider] = None,
      urlIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  ): ApiRoutes = {
    val ec             = typedSystem.executionContext
    val dataSourceRepo = new DataSourceRepository(ctx)(ec)
    new ApiRoutes(
      new DashboardRepository(ctx)(ec), new PanelRepository(ctx)(ec), dataSourceRepo,
      new ResourcePermissionRepository(ctx)(ec), noFileSystem,
      restDriver.getOrElse(new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests"))))),
      new UserRepository(appDb)(ec), sessionRepo, new UserPreferenceRepository(appDb)(ec),
      new PipelineRepository(ctx, dataSourceRepo)(ec), new PipelineStepRepository(ctx)(ec),
      new PipelineRunCache(),
      pipelineRunRepo = new PipelineRunRepository(ctx)(ec),
      pipelineScheduleRepo = new PipelineScheduleRepository(ctx)(ec),
      dataSourceUrlIsBlocked = urlIsBlocked,
      apiTokenRepo = new ApiTokenRepository(ctx)(ec),
      auditEventRepo = new AuditEventRepository(ctx)(ec),
      googleClientId = "test-client",
      googleClientSecret = "test-secret",
      googleRedirectUri = "http://localhost/api/auth/google/callback",
      dbContext = ctx,
      emailProvider = Some(EmailProvider(None, origin)),
      featureFlags = flags,
      // With `realClientEndpoint` the production token client is built (pointed at a local server); otherwise the stub.
      googleSheets = GoogleSheetsSettings(
        redirectUri = redirect,
        tokenClient = if (realClientEndpoint.isDefined) None else Some(stub),
        secretBackend = Some(backend),
        clock = clock,
        tokenEndpoint = realClientEndpoint,
        apiBaseUrl = apiBaseUrl,
        tokenProvider = tokenProvider
      )
    )
  }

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
    appCfg.setMaximumPoolSize(8)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(8))

    ctx = new DbContext(appDb, privilegedDb)(typedSystem.executionContext)
    val ec = typedSystem.executionContext
    superDb   = JdbcBackend.Database.forDataSource(superDs, Some(4))
    bypassCtx = new DbContext(superDb, superDb)(ec)
    credentialRepo = new ConnectorCredentialRepository(ctx, keyedBackend)(ec)
    stateRepo      = new GoogleSheetsGrantStateRepository(ctx)(ec)
    grantRepo      = new GoogleSheetsGrantRepository(ctx, credentialRepo)(ec)
    routes         = buildRoutes()

    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userIdA::uuid, 'a@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userIdB::uuid, 'b@helio.test', now())"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close()
    privilegedDb.close()
    superDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  /** Empties the HEL-492 tables and the credentials, and resets the stub and the clock. */
  protected def cleanDb(): Unit = {
    await(ctx.withSystemContext(sqlu"TRUNCATE TABLE google_sheets_grants, google_sheets_grant_states, connector_credentials CASCADE"))
    stub.reset()
    clock.set(Instant.parse("2026-12-18T12:00:00Z"))
  }

  protected def sessionCookie(token: String) = Cookie(SessionCookies.Name -> token)
  protected def csrfHeader                   = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
  protected def bearer(token: String)        = Authorization(OAuth2BearerToken(token))

  protected def count(q: DBIO[Int]): Int = await(ctx.withSystemContext(q))
  protected def statesCount(): Int       = count(sql"SELECT COUNT(*) FROM google_sheets_grant_states".as[Int].head)
  protected def grantsCount(): Int       = count(sql"SELECT COUNT(*) FROM google_sheets_grants".as[Int].head)
  protected def credentialsCount(): Int  = count(sql"SELECT COUNT(*) FROM connector_credentials".as[Int].head)
  /** HEL-2331: makes a stored grant older than the 10 minutes in which a refused token is not checked again. */
  protected def ageGrant(userId: String = userIdA): Unit =
    require(count(sqlu"UPDATE google_sheets_grants SET updated_at = now() - interval '11 minutes' WHERE user_id = $userId::uuid") == 1)
  protected def sheetsCredentialNames(userId: String): Seq[String] =
    await(ctx.withSystemContext(
      sql"SELECT name FROM connector_credentials WHERE user_id = $userId::uuid AND name LIKE 'google-sheets:%' ORDER BY name".as[String]
    ))

  private lazy val startSchema = JsonSchemaValidation.compile("auth/google-oauth-start-response.schema.json")

  /** Starts the flow as `session`; returns the consent URL's query parameters. */
  protected def startFlow(session: String = sessionA): Map[String, String] =
    Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      // HEL-514: the frontend's googleSheetsGrantService.test.ts validates its stubbed start body against this same schema.
      JsonSchemaValidation.validationErrors(startSchema, responseAs[String]) shouldBe empty
      val url = responseAs[String].parseJson.asJsObject.fields("authorizationUrl").convertTo[String]
      Uri(url).query().toMap
    }

  protected def callbackPath(state: String, code: String = "auth-code-1"): String =
    s"/api/google-sheets/oauth/callback?code=$code&state=$state"

  protected def json(body: String) = HttpEntity(ContentTypes.`application/json`, body)
}
