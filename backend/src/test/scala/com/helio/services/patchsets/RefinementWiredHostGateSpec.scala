package com.helio.services.patchsets

import com.helio.api.ApiRoutes
import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.ai.{ClaudeApiContentBlock, ClaudeApiRequest, ClaudeApiResponse, ClaudeApiUsage, ClaudeConfig, ClaudeStreamEvent, ClaudeTransport}
import com.helio.infrastructure.persistence.auth.{UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.AskApiHarness
import org.apache.pekko.NotUsed
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Source
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future}

/** HEL-2007 design D3 (round 2): the gate's saved-host lookup must be the one the PRODUCTION wiring passes. The service-level
 *  specs inject their own lookup, so they stay green when `ApiRoutesServiceWiring` hands the refinement service an empty or
 *  not-yet-initialised one. This drives `POST /api/refinements` through the real `ApiRoutes`, admitting the fixture host
 *  through `ApiRoutes`' own positional connector driver and SQL seams (so the control is not stopped by the production egress guard). */
class RefinementWiredHostGateSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll with AskApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext
  override protected def apiSystem: ActorSystem[Nothing] = typedSystem

  private val fx = new RefinementEgressFixture()
  private var refineApi: Route = _

  private final class Canned(texts: Vector[String]) extends ClaudeTransport {
    private val n = new AtomicInteger(0)
    override def send(request: ClaudeApiRequest): Future[ClaudeApiResponse] = {
      val text = texts(math.min(n.getAndIncrement(), texts.size - 1))
      Future.successful(ClaudeApiResponse("msg_test", Seq(ClaudeApiContentBlock("text", Some(text))), Some("end_turn"), ClaudeApiUsage(10, 10)))
    }
    override def stream(request: ClaudeApiRequest): Source[ClaudeStreamEvent, NotUsed] = throw new UnsupportedOperationException
  }

  override def beforeAll(): Unit = {
    super.beforeAll(); startHarness()
    val sessions = new UserSessionRepository {
      override def findValidSession(t: String): Future[Option[AuthenticatedUser]] =
        Future.successful(askApiTokens.get(t).map(uid => AuthenticatedUser(UserId(uid))))
    }
    implicit val ec: ExecutionContext = harnessEc
    refineApi = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, new LocalFileSystem(Paths.get("/")),
      new RestApiConnectorDriver(resolveHost = fx.resolveHost, isBlocked = fx.isBlocked),
      new UserRepository(db)(harnessEc), sessions, new UserPreferenceRepository(db)(harnessEc), pipelineRepo, stepRepo,
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(harnessEc),
      dbContext = ctx,
      dataSourceUrlResolveHost = fx.resolveHost,
      dataSourceUrlIsBlocked = fx.isBlocked,
      sqlUrlResolveHost = fx.resolveHost,
      sqlUrlIsBlocked = fx.isBlocked,
      claudeConfigProvider = () => Right(ClaudeConfig("sk-ant-test-unused", "claude-test", 1.0, 4096, 100000)),
      claudeTransportFactory = Some(_ => switch)
    ).routes
  }

  override def afterAll(): Unit = { fx.stop(); stopHarness(); super.afterAll() }

  private def create: String =
    s"""{"summary":"Add","edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"P","roots":[{"type":"rest_api","name":"R","clientId":"r0","restConfig":{"url":"${fx.restUrl()}","method":"GET"}}]}}]}"""

  // HEL-2090: distinctive values, the same constants the unit and service specs use.
  private val SqlDatabase = "hel2090dbqxv"
  private val SqlUser     = "hel2090userkzw"
  private val SqlPassword = "hel2090pwjrn"

  private def sqlCreate(tlsMode: Option[String]): String = {
    val tls = tlsMode.map(m => s""","tlsMode":"$m"""").getOrElse("")
    s"""{"summary":"Add","edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"P","roots":[{"type":"sql","name":"S","clientId":"s0","sqlConfig":{"dialect":"postgresql","host":"${fx.sqlHost}","port":${fx.sqlPort},"database":"$SqlDatabase","user":"$SqlUser","password":"$SqlPassword","query":"SELECT 1"$tls}}]}}]}"""
  }

  private def assertNoSqlValues(body: String): Unit = {
    val lower = body.toLowerCase
    Seq(SqlDatabase, SqlUser, SqlPassword).foreach(v => lower should not include v.toLowerCase)
  }

  private def refine(userId: String, board: String, patchSet: String = create, message: String = "Add a pipeline that pulls my orders data"): (Int, String) = {
    switch.current = new Canned(Vector(patchSet))
    val body = s"""{"target":{"kind":"dashboard","id":"$board"},"message":"$message"}"""
    val req  = HttpRequest(HttpMethods.POST, "/api/refinements", entity = HttpEntity(ContentTypes.`application/json`, body))
    val token = s"refine-token-$userId"
    askApiTokens = askApiTokens + (token -> userId)
    var out = (0, "")
    req.addHeader(Cookie(SessionCookies.Name -> token)).addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)) ~> refineApi ~> check {
      out = (status.intValue, responseAs[String])
    }
    out
  }

  "POST /api/refinements through the wired ApiRoutes" should {

    "admit an inline rest root whose host is one of the caller's saved sources, and refuse it for a caller with none" in {
      val saver = seedUser("owner"); val other = seedUser("owner")
      val srcId = UUID.randomUUID().toString
      val cfg   = s"""{"url":"${fx.restUrl()}","method":"GET"}"""
      awaitDb(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                            VALUES ($srcId, 'saved rest', 'rest_api', $cfg, ${saver}::uuid, now(), now())"""))

      fx.reset()
      val (refusedStatus, refusedBody) = refine(other, seedBoard(other))
      info(s"other: $refusedStatus $refusedBody")
      refusedStatus shouldBe 422
      fx.httpRequests shouldBe 0

      val (okStatus, okBody) = refine(saver, seedBoard(saver))
      info(s"saver: $okStatus $okBody")
      okStatus shouldBe 200
      fx.httpRequests should be >= 1
    }

    // The zero-accept assertions below have no admitted control in this spec; they rely on RefinementHostGateSpec's sql cases,
    // whose typed-host and consent controls show at least one accept against the same fixture.
    "refuse an inline sql root whose host was not typed with a 422 body that omits its database, user and password" in {
      val user = seedUser("owner")
      fx.reset()
      val (st, body) = refine(user, seedBoard(user), sqlCreate(None))
      info(s"sql host refusal: $st $body")
      st shouldBe 422
      fx.sqlAccepts shouldBe 0
      RefusalUserTexts.messageOf(body) shouldBe RefusalUserTexts.sqlHost
      body should not include s"${fx.sqlHost}:${fx.sqlPort}"
      assertNoSqlValues(body)
    }

    "refuse an inline sql root with tlsMode insecure and no consent with a 422 body that omits its values and host" in {
      val user = seedUser("owner")
      fx.reset()
      val (st, body) = refine(user, seedBoard(user), sqlCreate(Some("insecure")), s"Add a pipeline from ${fx.sqlUrl}")
      info(s"sql tls refusal: $st $body")
      st shouldBe 422
      fx.sqlAccepts shouldBe 0
      RefusalUserTexts.messageOf(body) shouldBe RefusalUserTexts.sqlTls
      assertNoSqlValues(body)
      body should not include fx.sqlHost
      body should not include fx.sqlPort.toString
    }
  }
}
