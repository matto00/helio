package com.helio.api.routes.auth

import com.helio.api._
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.model.AuditEvent.NewAuditEvent
import com.helio.domain.model.AuditEventId
import com.helio.infrastructure.email.{AppOrigin, EmailProvider}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, MfaRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.auth.InFlightJobs
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.pattern.{after => pekkoAfter}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader, `Set-Cookie`}
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import scala.concurrent.duration.{DurationInt, DurationLong, FiniteDuration}
import scala.concurrent.{Await, Future}

/** HEL-1715: the real `ApiRoutes` tree over an embedded database with a RECORDING email sender (no spec ever sends a real
 *  email) and a configured app origin. `deadlineMillis` shortens the send deadline so a never-answering sender is testable. */
trait EmailVerificationRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected val AppOriginValue = "https://app.helio.test"
  protected val sender         = new RecordingEmailSender()
  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var userRepo: UserRepository           = _
  protected var apiRoutes: Route                   = _
  protected val csrfHeader                         = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  protected def deadlineMillis: Long = 1500L

  /** A spec that asserts on audit rows overrides this to hold every audit write back, so a test that reads the table before the
   *  background write lands is red on every run, not on one run in thirteen (HEL-1716 evaluation 3). */
  protected def auditAppendDelayMillis: Long = 0L

  private def auditRepo(ctx: DbContext): AuditEventRepository =
    if (auditAppendDelayMillis <= 0L) new AuditEventRepository(ctx)
    else new AuditEventRepository(ctx) {
      override def append(event: NewAuditEvent): Future[AuditEventId] =
        // A timer, not a sleeping thread: a blocked pool thread would slow the request under test and hide the very race.
        pekkoAfter(auditAppendDelayMillis.millis)(Future.unit)(typedSystem)
          .flatMap(_ => super.append(event))(typedSystem.executionContext)
    }

  /** A spec of a flagged surface turns its flag on here; the default is the shipped resolver. */
  protected def featureFlagsFor: FeatureFlagResolver = FeatureFlagResolver.default

  protected def buildRoutes(provider: EmailProvider, ipEnv: Map[String, String] = sys.env): Route = {
    val ctx            = new DbContext(db, db)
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
      apiTokenRepo = new ApiTokenRepository(ctx)(typedSystem.executionContext),
      mfaRepo = new MfaRepository(db), auditEventRepo = auditRepo(ctx), dbContext = ctx,
      emailProvider = Some(provider), emailSendDeadlineMillis = deadlineMillis,
      clientIpEnv = ipEnv,
      featureFlags = featureFlagsFor
    ).routes
  }

  protected def configured: EmailProvider = EmailProvider(Some(sender), AppOrigin.parse(AppOriginValue).toOption)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db        = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(20))
    userRepo  = new UserRepository(db)
    apiRoutes = buildRoutes(configured)
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close() }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def cleanDb(): Unit = {
    settle() // no job of the previous test may still be writing when the tables are truncated
    sender.reset()
    await(db.run(sqlu"TRUNCATE TABLE email_link_tokens, user_sessions, users RESTART IDENTITY CASCADE"))
  }

  protected def sessionCookieValue(response: HttpResponse): String =
    response.headers.collectFirst { case `Set-Cookie`(c) if c.name == SessionCookies.Name => c.value }.getOrElse(fail("no session cookie"))

  protected def register(email: String, routes: Route = apiRoutes): String = {
    var token = ""
    Post("/api/auth/register", RegisterRequest(email, "password123", None)) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      token = sessionCookieValue(response)
    }
    token
  }

  protected def authed(token: String, routes: Route = apiRoutes): Route =
    mapRequest(req => req.withHeaders(req.headers ++ Seq(Cookie(SessionCookies.Name -> token), csrfHeader)))(routes)

  protected def me(token: String, routes: Route = apiRoutes): UserResponse = {
    var out: UserResponse = null
    Get("/api/auth/me") ~> authed(token, routes) ~> check { out = responseAs[UserResponse] }
    out
  }

  protected def userIdOf(email: String): String =
    await(db.run(sql"SELECT id::text FROM users WHERE lower(email) = lower($email)".as[String].head))

  protected def verifiedAt(email: String): Option[Timestamp] =
    await(db.run(sql"SELECT email_verified_at FROM users WHERE lower(email) = lower($email)".as[Option[Timestamp]].head))

  protected def markVerified(email: String): Unit =
    await(db.run(sqlu"UPDATE users SET email_verified_at = now() WHERE lower(email) = lower($email)"))

  /** The stored (hashed) rows of a user, newest first: (purpose, hasConsumed, hasSuperseded). */
  protected def tokenRows(email: String): Vector[(String, Boolean, Boolean)] =
    await(db.run(sql"""SELECT purpose, consumed_at IS NOT NULL, superseded_at IS NOT NULL FROM email_link_tokens
                       WHERE user_id::text = ${userIdOf(email)} ORDER BY created_at DESC""".as[(String, Boolean, Boolean)])).toVector

  protected def confirmStatus(token: String): (Int, String) = {
    var out: (Int, String) = null
    Post("/api/auth/email-verification/confirm", HttpEntity(ContentTypes.`application/json`,s"""{"token":"$token"}""")) ~> apiRoutes ~> check {
      out = (status.intValue, responseAs[String])
    }
    out
  }

  /** Waits (bounded) for every fire-and-forget email job to finish before asserting on the recorder or cleaning the database, so a
   *  job cannot outlive its test and race the next one's cleanup (HEL-1716 skeptic round 1). Fails loudly if one is still running. */
  protected def settle(): Unit =
    require(awaitIdle(15.seconds), "a background email job was still running after 15 s")

  /** True once no tracked email job is running (polling `InFlightJobs.count`), false if one still is at the deadline. */
  protected def awaitIdle(timeout: FiniteDuration): Boolean = {
    val deadline = System.nanoTime() + timeout.toNanos
    while (InFlightJobs.count > 0 && System.nanoTime() < deadline) Thread.sleep(10)
    InFlightJobs.count == 0
  }

  /** `AuditService.record` writes its row in a background future nobody awaits, so a count read right after a request can be one
   *  short. Polls (bounded) until `query` returns at least `atLeast`, then returns the final value, which the caller asserts exactly. */
  protected def awaitAuditCount(query: DBIO[Int], atLeast: Int, timeout: FiniteDuration = 5.seconds): Int = {
    val deadline = System.nanoTime() + timeout.toNanos
    var n        = await(db.run(query))
    while (n < atLeast && System.nanoTime() < deadline) { Thread.sleep(20); n = await(db.run(query)) }
    n
  }
}
