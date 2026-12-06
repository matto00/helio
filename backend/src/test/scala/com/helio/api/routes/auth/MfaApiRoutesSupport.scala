package com.helio.api.routes.auth

import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import com.helio.api._
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, MfaRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** HEL-1976: shared lifecycle, fixtures and helpers of [[MfaApiRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait MfaApiRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var userRepo: UserRepository           = _
  protected var mfaRepo: MfaRepository             = _
  protected var apiRoutes: Route                   = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))

    val ctx                = new DbContext(db, db)(typedSystem.executionContext)
    val dashboardRepo       = new DashboardRepository(ctx)(typedSystem.executionContext)
    val panelRepo           = new PanelRepository(ctx)(typedSystem.executionContext)
    val dataSourceRepo      = new DataSourceRepository(ctx)(typedSystem.executionContext)
    userRepo                = new UserRepository(db)(typedSystem.executionContext)
    val userPreferenceRepo  = new UserPreferenceRepository(db)(typedSystem.executionContext)
    val permissionRepo      = new ResourcePermissionRepository(ctx)(typedSystem.executionContext)
    val pipelineRepo        = new PipelineRepository(ctx, dataSourceRepo)(typedSystem.executionContext)
    val pipelineStepRepo    = new PipelineStepRepository(ctx)(typedSystem.executionContext)
    val userSessionRepo     = new SlickUserSessionRepository(db)(typedSystem.executionContext)
    mfaRepo                 = new MfaRepository(db)(typedSystem.executionContext)

    val stubFileSystem: FileSystem = new FileSystem {
      def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
      def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
      def delete(path: String): Future[Unit]                                                           = Future.successful(())
      def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
      def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
    }
    val connector = new RestApiConnectorDriver(Some(_ => Future.successful(Left("no real HTTP in tests"))))

    apiRoutes = new ApiRoutes(
      dashboardRepo,
      panelRepo,
      dataSourceRepo,
      permissionRepo,
      stubFileSystem,
      connector,
      userRepo,
      userSessionRepo,
      userPreferenceRepo,
      pipelineRepo,
      pipelineStepRepo,
      new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
      mfaRepo = mfaRepo,
      // HEL-1995: a real PAT repository and audit repository, so a spec can mint a PAT through the session route and
      // snapshot the audit rows (the other specs sharing this trait are unaffected: they never send a bearer token).
      apiTokenRepo = new ApiTokenRepository(ctx)(typedSystem.executionContext),
      auditEventRepo = new AuditEventRepository(ctx)(typedSystem.executionContext),
      dbContext = ctx
    ).routes
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE login_attempts, mfa_login_challenges, mfa_backup_codes, user_mfa, user_sessions, users RESTART IDENTITY CASCADE"))
  }

  protected val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  protected def sessionCookieValue(response: HttpResponse): String =
    response.headers.collectFirst { case `Set-Cookie`(cookie) if cookie.name == SessionCookies.Name => cookie.value }
      .getOrElse(fail(s"no Set-Cookie: ${SessionCookies.Name} header in response"))

  /** Registers a fresh user and returns its session cookie value. */
  protected def registerAndLogin(email: String): String = {
    var token = ""
    Post("/api/auth/register", RegisterRequest(email, "password123", None)) ~> apiRoutes ~> check {
      status shouldBe StatusCodes.Created
      token = sessionCookieValue(response)
    }
    token
  }

  /** `apiRoutes`, wrapped so every request carries the session cookie + CSRF
   *  header for `token` — mirrors `ApiRoutesSpec.withDefaultCredentials`. */
  protected def authedRoutes(token: String): Route =
    mapRequest { req =>
      req.withHeaders(req.headers ++ Seq(Cookie(SessionCookies.Name -> token), csrfHeader))
    } {
      apiRoutes
    }

  /** Computes the current valid TOTP code for `secret` directly via
   *  `java-otp` — independent of the service's own verification path.
   *  Local, single-use imports per CONTRIBUTING's documented exception. */
  protected def totpCodeFor(secret: String): String = {
    import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator
    import org.apache.commons.codec.binary.Base32
    import javax.crypto.spec.SecretKeySpec
    import java.time.Instant

    val totp = new TimeBasedOneTimePasswordGenerator()
    val key  = new SecretKeySpec(new Base32().decode(secret), totp.getAlgorithm)
    totp.generateOneTimePasswordString(key, Instant.now())
  }

  /** Enrolls + confirms MFA for the session at `token`, resetting the
   *  replay watermark afterward (same root cause as `MfaServiceSpec`:
   *  confirming enrollment consumes the current TOTP step, so an
   *  immediately-following independent verification in the same 30s window
   *  would otherwise be spuriously replay-rejected). Returns the secret and
   *  backup codes. */
  protected def enableMfa(token: String): (String, Vector[String]) = {
    var secret = ""
    Post("/api/auth/mfa/enroll") ~> authedRoutes(token) ~> check {
      status shouldBe StatusCodes.OK
      secret = responseAs[MfaEnrollResponse].secret
    }
    var codes: Vector[String] = Vector.empty
    Post("/api/auth/mfa/enroll/confirm", MfaConfirmRequest(totpCodeFor(secret))) ~> authedRoutes(token) ~> check {
      status shouldBe StatusCodes.OK
      codes = responseAs[MfaBackupCodesResponse].backupCodes
    }
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"UPDATE user_mfa SET last_used_step = -1"))
    (secret, codes)
  }
}
