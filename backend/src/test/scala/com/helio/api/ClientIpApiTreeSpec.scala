package com.helio.api

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.auth.{MfaRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ratelimit.{RateLimitConfig, TopologyLog}
import com.helio.testsupport.CapturingLog
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{`Access-Control-Request-Method`, HttpOrigin, Origin, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.Future

/** HEL-837 on the assembled tree: the four per-address policies, a credential that resolves, a lookup that fails, the 429
 *  shape, preflights, and the default of no limiting where the address is unknowable. */
class ClientIpApiTreeSpec extends AnyWordSpec with Matchers with JsonProtocols with ApiTokenAuthSupport {

  private val Forwarded = Map("RATE_LIMIT_TRUSTED_PROXY_HOPS" -> "1")
  private val Small = Map(
    "ANON_IP_RATE_LIMIT_PER_WINDOW" -> "3", "AUTH_REGISTER_IP_LIMIT" -> "2", "AUTH_SIGN_IN_IP_LIMIT" -> "2", "AUTH_GOOGLE_START_IP_LIMIT" -> "2"
  )

  /** The auth budgets small, the anonymous one out of the way (every credential-less request also spends it). */
  private val AuthOnly = Small + ("ANON_IP_RATE_LIMIT_PER_WINDOW" -> "1000")

  private def treeFor(
      env: Map[String, String],
      sessions: UserSessionRepository = stubSessionRepo,
      topologyLog: Option[TopologyLog] = None
  ): Route = {
    val ec             = typedSystem.executionContext
    val dataSourceRepo = new DataSourceRepository(ctx)(ec)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(ec)
    new ApiRoutes(
      new DashboardRepository(ctx)(ec), new PanelRepository(ctx)(ec), dataSourceRepo, new ResourcePermissionRepository(ctx)(ec),
      stubFileSystem,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      new UserRepository(appDb)(ec), sessions, new UserPreferenceRepository(appDb)(ec),
      pipelineRepo, new PipelineStepRepository(ctx)(ec),
      new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(ec),
      mfaRepo = new MfaRepository(appDb)(ec),
      apiTokenRepo = apiTokenRepo,
      dbContext = ctx,
      rateLimitConfig = RateLimitConfig(requestsPerWindow = 100000, windowSeconds = 60),
      clientIpEnv = env,
      clientIpTopologyLog = topologyLog
    ).routes
  }

  private def from(address: String, req: HttpRequest): HttpRequest = req.addHeader(RawHeader("X-Forwarded-For", s"9.9.9.9, $address"))
  private def statusOf(route: Route, req: HttpRequest): StatusCode = req ~> route ~> check(status)
  private def post(path: String) = Post(path, jsonEntity("{}"))

  "the anonymous budget" should {
    "refuse a credential-less request over budget with 429, Retry-After and a message, per address" in {
      val route = treeFor(Forwarded ++ Small)
      val reqs  = Seq.fill(3)(from("198.51.100.1", Get("/api/auth/me")))
      reqs.map(statusOf(route, _)).distinct should not contain StatusCodes.TooManyRequests
      from("198.51.100.1", Get("/api/auth/me")) ~> route ~> check {
        status shouldBe StatusCodes.TooManyRequests
        header("Retry-After").map(_.value.toLong).get should be >= 1L
        responseAs[ErrorResponse].message should include("Too many requests from your network.")
      }
      statusOf(route, from("198.51.100.2", Get("/api/auth/me"))) should not be StatusCodes.TooManyRequests
    }
    "count the public email-verification confirm route in the anonymous budget (HEL-1715, no policy of its own)" in {
      val route = treeFor(Forwarded ++ Small)
      val confirm = () => from("198.51.100.3", post("/api/auth/email-verification/confirm"))
      Seq.fill(3)(statusOf(route, confirm())) should not contain StatusCodes.TooManyRequests
      statusOf(route, confirm()) shouldBe StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.4", post("/api/auth/email-verification/confirm"))) should not be StatusCodes.TooManyRequests
    }
    "T10 serve a valid session and a valid PAT from an exhausted address" in {
      cleanDb()
      val (_, pat) = createPat(sessionA, "ip-probe")
      val route    = treeFor(Forwarded ++ Small)
      Seq.fill(5)(statusOf(route, from("198.51.100.3", Get("/api/auth/me")))).last shouldBe StatusCodes.TooManyRequests
      for (_ <- 1 to 6) {
        statusOf(route, from("198.51.100.3", Get("/api/dashboards").addHeader(sessionCookie(sessionA)))) shouldBe StatusCodes.OK
        statusOf(route, from("198.51.100.3", Get("/api/dashboards").addHeader(bearer(pat)))) shouldBe StatusCodes.OK
      }
    }
    "T10 answer 503, not 429, when the credential lookup fails" in {
      val failing = new UserSessionRepository {
        override def findValidSession(token: String): Future[Option[AuthenticatedUser]] = Future.failed(new RuntimeException("db down"))
      }
      val route = treeFor(Forwarded ++ Small, failing)
      Seq.fill(5)(statusOf(route, from("198.51.100.4", Get("/api/auth/me")))).last shouldBe StatusCodes.TooManyRequests
      for (_ <- 1 to 4) {
        statusOf(route, from("198.51.100.4", Get("/api/dashboards").addHeader(sessionCookie("any")))) shouldBe StatusCodes.ServiceUnavailable
      }
    }
    "not count a CORS preflight" in {
      val route = treeFor(Forwarded ++ Small)
      val preflight = from("198.51.100.5",
        HttpRequest(HttpMethods.OPTIONS, "/api/auth/register")
          .addHeader(Origin(HttpOrigin("http://localhost:5173")))
          .addHeader(`Access-Control-Request-Method`(HttpMethods.POST)))
      for (_ <- 1 to 12) statusOf(route, preflight) should not be StatusCodes.TooManyRequests
      val reqs = Seq.fill(3)(statusOf(route, from("198.51.100.5", post("/api/auth/register"))))
      reqs.take(2) should not contain StatusCodes.TooManyRequests
      reqs(2) shouldBe StatusCodes.TooManyRequests
    }
    "expose Retry-After to a cross-origin page on the 429" in {
      val route = treeFor(Forwarded ++ Small)
      val req   = () => from("198.51.100.6", post("/api/auth/register")).addHeader(Origin(HttpOrigin("http://localhost:5173")))
      Seq.fill(2)(statusOf(route, req()))
      req() ~> route ~> check {
        status shouldBe StatusCodes.TooManyRequests
        header("Access-Control-Expose-Headers").map(_.value.toLowerCase).getOrElse("") should include("retry-after")
      }
    }
  }

  "the auth budgets" should {
    "limit sign-up before the body is read, with a message that states the wait" in {
      val route = treeFor(Forwarded ++ AuthOnly)
      val first = Seq.fill(2)(statusOf(route, from("198.51.100.10", Post("/api/auth/register"))))
      first should not contain StatusCodes.TooManyRequests
      from("198.51.100.10", Post("/api/auth/register")) ~> route ~> check {
        status shouldBe StatusCodes.TooManyRequests
        responseAs[ErrorResponse].message should (include("sign-up") and include("minutes"))
      }
    }
    "share one sign-in budget between password sign-in and the MFA code step" in {
      val route = treeFor(Forwarded ++ AuthOnly)
      statusOf(route, from("198.51.100.11", post("/api/auth/login"))) should not be StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.11", post("/api/auth/mfa/verify"))) should not be StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.11", post("/api/auth/login"))) shouldBe StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.11", post("/api/auth/mfa/verify"))) shouldBe StatusCodes.TooManyRequests
    }
    "apply the sign-in budget whether or not the request carries a valid session" in {
      val route = treeFor(Forwarded ++ AuthOnly)
      val signedIn = () => from("198.51.100.12", post("/api/auth/login").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader))
      Seq.fill(2)(statusOf(route, signedIn()))
      statusOf(route, signedIn()) shouldBe StatusCodes.TooManyRequests
    }
    "give both Google start routes one budget" in {
      val route = treeFor(Forwarded ++ AuthOnly)
      statusOf(route, from("198.51.100.13", Post("/api/auth/google/start"))) should not be StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.13", Get("/api/auth/google"))) should not be StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.13", Post("/api/auth/google/start"))) shouldBe StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.13", Get("/api/auth/google"))) shouldBe StatusCodes.TooManyRequests
    }
    "keep budgets of different policies and addresses apart" in {
      val route = treeFor(Forwarded ++ AuthOnly)
      Seq.fill(3)(statusOf(route, from("198.51.100.14", post("/api/auth/register")))).last shouldBe StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.14", post("/api/auth/login"))) should not be StatusCodes.TooManyRequests
      statusOf(route, from("198.51.100.15", post("/api/auth/register"))) should not be StatusCodes.TooManyRequests
    }
  }

  "the topology monitor and the refusal log on the real tree" should {
    "report the confirmed line for a chain of exactly N entries, signed in or not" in {
      cleanDb()
      val exact = (req: HttpRequest) => req.addHeader(RawHeader("X-Forwarded-For", "198.51.100.40"))
      val signedIn = new CapturingLog
      statusOf(treeFor(Forwarded ++ Small, topologyLog = Some(signedIn)), exact(Get("/api/dashboards").addHeader(sessionCookie(sessionA))))
      signedIn.at("INFO").exists(_.contains("Client address topology confirmed")) shouldBe true
      signedIn.at("ERROR") shouldBe empty
      val anonymous = new CapturingLog
      statusOf(treeFor(Forwarded ++ Small, topologyLog = Some(anonymous)), exact(Get("/api/auth/me")))
      anonymous.at("INFO").exists(_.contains("Client address topology confirmed")) shouldBe true
      anonymous.at("ERROR") shouldBe empty
    }
    "report an ERROR for a chain shorter than N, for an anonymous and for a signed-in request" in {
      cleanDb()
      val anonymous = new CapturingLog
      statusOf(treeFor(Forwarded ++ Small, topologyLog = Some(anonymous)), Get("/api/auth/me"))
      anonymous.at("ERROR").exists(_.contains("shorter than")) shouldBe true
      val signedIn = new CapturingLog
      statusOf(treeFor(Forwarded ++ Small, topologyLog = Some(signedIn)), Get("/api/dashboards").addHeader(sessionCookie(sessionA)))
      signedIn.at("ERROR").exists(_.contains("shorter than")) shouldBe true
    }
    "warn once per window when a policy refuses, without an address" in {
      val log   = new CapturingLog
      val route = treeFor(Forwarded ++ Small, topologyLog = Some(log))
      Seq.fill(8)(statusOf(route, from("198.51.100.41", Get("/api/auth/me")))).last shouldBe StatusCodes.TooManyRequests
      val warns = log.at("WARN").filter(_.contains("Address limit 'anonymous'"))
      warns should have size 1
      log.lines.map(_.text).exists(_.contains("198.51.100.41")) shouldBe false
    }
  }

  "an address that cannot be known" should {
    "never be limited without a hop count and without a TCP peer (route specs, local development)" in {
      val route = treeFor(Small)
      for (_ <- 1 to 12) {
        statusOf(route, from("198.51.100.20", post("/api/auth/register"))) should not be StatusCodes.TooManyRequests
        statusOf(route, from("198.51.100.20", Get("/api/auth/me"))) should not be StatusCodes.TooManyRequests
      }
    }
    "never be limited on Cloud Run without a hop count" in {
      val route = treeFor(Small + ("K_SERVICE" -> "helio-backend"))
      for (_ <- 1 to 12) statusOf(route, from("198.51.100.21", post("/api/auth/register"))) should not be StatusCodes.TooManyRequests
    }
    "never be limited when the count is off" in {
      val route = treeFor(Small + ("RATE_LIMIT_TRUSTED_PROXY_HOPS" -> "off"))
      for (_ <- 1 to 12) statusOf(route, from("198.51.100.22", post("/api/auth/register"))) should not be StatusCodes.TooManyRequests
    }
    "never be limited when the chain is shorter than the count" in {
      val route = treeFor(Small + ("RATE_LIMIT_TRUSTED_PROXY_HOPS" -> "2"))
      for (_ <- 1 to 12) statusOf(route, Post("/api/auth/register").addHeader(RawHeader("X-Forwarded-For", "198.51.100.23"))) should not be StatusCodes.TooManyRequests
    }
  }
}
