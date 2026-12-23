package com.helio.api.routes.auth

import com.helio.api._
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{MfaRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.auth.{LoginThrottle, LoginThrottleConfig}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** HEL-499: real `ApiRoutes` wiring (production login throttle, audit store, MFA) over an embedded database, with a
 *  controllable throttle clock so cooldown expiry and `Retry-After` are deterministic. */
trait LoginLockoutRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var apiRoutes: Route                   = _
  protected var otherInstanceRoutes: Route         = _
  protected var userRepo: UserRepository           = _

  /** The throttle clock of every route tree built here; tests move it to expire a window or a cooldown. */
  @volatile protected var now: Instant = Instant.parse("2026-12-05T10:00:00Z")
  private val testClock: Clock = new Clock { def now(): Instant = LoginLockoutRoutesSupport.this.now }

  protected val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  /** One independently constructed `ApiRoutes` (its own throttle and repository) over the shared database. */
  protected def buildRoutes(cfg: LoginThrottleConfig = LoginThrottleConfig.Defaults, flags: FeatureFlagResolver = FeatureFlagResolver.default): Route = {
    val ctx = new DbContext(db, db)
    val dataSourceRepo = new DataSourceRepository(ctx)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)
    val fs: FileSystem = new FileSystem {
      def write(path: String, bytes: Array[Byte]): Future[Unit] = Future.successful(())
      def read(path: String): Future[Array[Byte]]               = Future.successful(Array.empty)
      def delete(path: String): Future[Unit]                    = Future.successful(())
      def exists(path: String): Future[Boolean]                 = Future.successful(false)
      def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
    }
    new ApiRoutes(
      new DashboardRepository(ctx), new PanelRepository(ctx), dataSourceRepo, new ResourcePermissionRepository(ctx), fs,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no real HTTP in tests")))), userRepo,
      new SlickUserSessionRepository(db), new UserPreferenceRepository(db), pipelineRepo, new PipelineStepRepository(ctx),
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo),
      mfaRepo = new MfaRepository(db), auditEventRepo = new AuditEventRepository(ctx), dbContext = ctx,
      loginThrottleConfig = cfg, loginThrottleClock = testClock, featureFlags = flags
    ).routes
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db        = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(20))
    userRepo  = new UserRepository(db)
    apiRoutes = buildRoutes()
    otherInstanceRoutes = buildRoutes()
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close() }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def cleanDb(): Unit = {
    now = Instant.parse("2026-12-05T10:00:00Z")
    await(db.run(sqlu"TRUNCATE TABLE login_attempts, mfa_login_challenges, mfa_backup_codes, user_mfa, user_sessions, users RESTART IDENTITY CASCADE"))
  }

  protected def sessionCookieValue(response: HttpResponse): String =
    response.headers.collectFirst { case `Set-Cookie`(c) if c.name == SessionCookies.Name => c.value }.getOrElse(fail("no session cookie"))

  protected def hasSessionCookie(response: HttpResponse): Boolean =
    response.headers.exists { case `Set-Cookie`(c) => c.name == SessionCookies.Name; case _ => false }

  protected def registerAndLogin(email: String, password: String = "password123"): String = {
    var token = ""
    Post("/api/auth/register", RegisterRequest(email, password, None)) ~> apiRoutes ~> check {
      status shouldBe StatusCodes.Created
      token = sessionCookieValue(response)
    }
    token
  }

  protected def authedRoutes(token: String): Route =
    mapRequest(req => req.withHeaders(req.headers ++ Seq(Cookie(SessionCookies.Name -> token), csrfHeader)))(apiRoutes)

  protected def totpCodeFor(secret: String): String = {
    import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator
    import org.apache.commons.codec.binary.Base32
    import javax.crypto.spec.SecretKeySpec
    val totp = new TimeBasedOneTimePasswordGenerator()
    totp.generateOneTimePasswordString(new SecretKeySpec(new Base32().decode(secret), totp.getAlgorithm), Instant.now())
  }

  /** Enrolls MFA for the session at `token`; returns the secret. */
  protected def enableMfa(token: String): String = {
    var secret = ""
    Post("/api/auth/mfa/enroll") ~> authedRoutes(token) ~> check { secret = responseAs[MfaEnrollResponse].secret }
    Post("/api/auth/mfa/enroll/confirm", MfaConfirmRequest(totpCodeFor(secret))) ~> authedRoutes(token) ~> check { status shouldBe StatusCodes.OK }
    await(db.run(sqlu"UPDATE user_mfa SET last_used_step = -1"))
    secret
  }

  protected def login(email: String, password: String, routes: Route = apiRoutes): (Int, Option[String], String, Boolean) = {
    var out: (Int, Option[String], String, Boolean) = null
    Post("/api/auth/login", LoginRequest(email, password)) ~> routes ~> check {
      out = (status.intValue, header("Retry-After").map(_.value), responseAs[String], hasSessionCookie(response))
    }
    out
  }

  protected def verify(challenge: String, code: String, routes: Route = apiRoutes): (Int, Option[String], String, Boolean) = {
    var out: (Int, Option[String], String, Boolean) = null
    Post("/api/auth/mfa/verify", MfaVerifyRequest(challenge, code)) ~> routes ~> check {
      out = (status.intValue, header("Retry-After").map(_.value), responseAs[String], hasSessionCookie(response))
    }
    out
  }

  protected def challengeFor(email: String, password: String = "password123"): String = {
    var token = ""
    Post("/api/auth/login", LoginRequest(email, password)) ~> apiRoutes ~> check { token = responseAs[MfaRequiredResponse].challengeToken }
    token
  }

  protected def attemptCount(email: String): Option[Int] = {
    val key = LoginThrottle.emailKey(email)
    await(db.run(sql"SELECT failure_count FROM login_attempts WHERE email_key = $key".as[Int].headOption))
  }

  protected def challengeCount(): Int = await(db.run(sql"SELECT count(*) FROM mfa_login_challenges".as[Int].head))

  protected def auditActions(): Vector[(String, String)] = {
    Thread.sleep(300)
    await(db.run(sql"SELECT action, metadata::text FROM audit_events ORDER BY created_at".as[(String, String)])).toVector
  }
}
