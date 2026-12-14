package com.helio.api

import com.helio.api.http.TestHooksConfig
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.services.telemetry.ProductTelemetryConfig
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.Future

/** HEL-2093 (security): `POST /api/test-hooks/rate-limit/reset`, the e2e-only reset of the caller's own general `/api`
 *  rate-limit bucket. Every case drives the assembled `ApiRoutes(...).routes` and builds the gate through
 *  `TestHooksConfig.fromEnv` (never an injected boolean), so the production environment rule itself is under test:
 *  the route exists only for the exact flag `true` off Cloud Run, resets only the calling session user's bucket, is
 *  never refused by the limiter it resets, and a disabled backend still charges the request before its `404`. */
class TestHookRateLimitResetSpec extends AnyWordSpec with Matchers with JsonProtocols with ApiTokenAuthSupport {

  private val ResetPath = "/api/test-hooks/rate-limit/reset"
  private val Enabled   = Map("HELIO_E2E_TEST_HOOKS" -> "true")

  /** A fresh tree (so a fresh limiter) with a general budget of `limit` per 60 s. */
  private def routesFor(env: Map[String, String], limit: Int = 3, events: Option[Int] = None): Route = {
    val ec             = typedSystem.executionContext
    val dataSourceRepo = new DataSourceRepository(ctx)(ec)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(ec)
    new ApiRoutes(
      new DashboardRepository(ctx)(ec), new PanelRepository(ctx)(ec), dataSourceRepo, new ResourcePermissionRepository(ctx)(ec),
      stubFileSystem,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      new UserRepository(appDb)(ec), stubSessionRepo, new UserPreferenceRepository(appDb)(ec),
      pipelineRepo, new PipelineStepRepository(ctx)(ec),
      new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(ec),
      apiTokenRepo = apiTokenRepo,
      dbContext = ctx,
      rateLimitConfig = RateLimitConfig(requestsPerWindow = limit, windowSeconds = 60),
      productTelemetryConfig = events.fold(ProductTelemetryConfig.fromEnv())(n => ProductTelemetryConfig.fromEnv().copy(rateLimitPerWindow = n)),
      testHooksConfig = TestHooksConfig.fromEnv(env)
    ).routes
  }

  private def asSession(session: String, req: HttpRequest): HttpRequest =
    req.addHeader(sessionCookie(session)).addHeader(csrfHeader)

  private def statusOf(route: Route, req: HttpRequest): StatusCode = req ~> route ~> check(status)

  private def list(route: Route, session: String): StatusCode = statusOf(route, asSession(session, Get("/api/dashboards")))
  private def reset(route: Route, session: String): StatusCode = statusOf(route, asSession(session, Post(ResetPath)))

  /** Spends the whole budget (`limit` requests) and shows the next one refused. */
  private def exhaust(route: Route, session: String, limit: Int): Unit = {
    for (_ <- 1 to limit) list(route, session) shouldBe StatusCodes.OK
    list(route, session) shouldBe StatusCodes.TooManyRequests
  }

  "the hook, disabled" should {

    "be absent without the flag: a 404, and the request is still charged to the caller's bucket" in {
      val route = routesFor(Map.empty, limit = 3)
      reset(route, sessionA) shouldBe StatusCodes.NotFound // request 1 of 3 (charged before the 404)
      list(route, sessionA) shouldBe StatusCodes.OK       // 2
      list(route, sessionA) shouldBe StatusCodes.OK       // 3
      list(route, sessionA) shouldBe StatusCodes.TooManyRequests // 4: the reset call was counted
    }

    "not reset an exhausted bucket without the flag: the limiter answers 429 and the bucket stays exhausted" in {
      val route = routesFor(Map.empty, limit = 3)
      exhaust(route, sessionA, 3)
      reset(route, sessionA) shouldBe StatusCodes.TooManyRequests
      list(route, sessionA) shouldBe StatusCodes.TooManyRequests
    }

    "be absent on Cloud Run even when the flag leaks (K_SERVICE present)" in {
      val route = routesFor(Enabled + ("K_SERVICE" -> "helio-backend"), limit = 3)
      reset(route, sessionA) shouldBe StatusCodes.NotFound
      list(route, sessionA) shouldBe StatusCodes.OK
      list(route, sessionA) shouldBe StatusCodes.OK
      list(route, sessionA) shouldBe StatusCodes.TooManyRequests
    }

    "be absent for a flag value other than exactly true" in {
      for (v <- Seq("TRUE", "1")) {
        val route = routesFor(Map("HELIO_E2E_TEST_HOOKS" -> v), limit = 3)
        withClue(s"flag '$v': ") {
          reset(route, sessionA) shouldBe StatusCodes.NotFound
          list(route, sessionA) shouldBe StatusCodes.OK
          list(route, sessionA) shouldBe StatusCodes.OK
          list(route, sessionA) shouldBe StatusCodes.TooManyRequests
        }
      }
    }
  }

  "the hook, enabled off Cloud Run" should {

    "be admitted while the caller's own general bucket is exhausted, and empty it" in {
      val route = routesFor(Enabled, limit = 3)
      exhaust(route, sessionA, 3)
      reset(route, sessionA) shouldBe StatusCodes.NoContent
      list(route, sessionA) shouldBe StatusCodes.OK
    }

    "reset only the caller: another user's exhausted bucket still answers 429" in {
      val route = routesFor(Enabled, limit = 3)
      exhaust(route, sessionA, 3)
      exhaust(route, sessionB, 3)
      reset(route, sessionA) shouldBe StatusCodes.NoContent
      list(route, sessionA) shouldBe StatusCodes.OK
      list(route, sessionB) shouldBe StatusCodes.TooManyRequests
    }

    "leave every other limiter untouched (the product-events limiter stays exhausted)" in {
      val route = routesFor(Enabled, limit = 50, events = Some(2))
      val event = """{"events":[{"event":"first_dashboard_rendered"}]}"""
      def post() = statusOf(route, asSession(sessionA, Post("/api/events", jsonEntity(event))))
      post() shouldBe StatusCodes.Accepted
      post() shouldBe StatusCodes.Accepted
      post() shouldBe StatusCodes.TooManyRequests
      reset(route, sessionA) shouldBe StatusCodes.NoContent
      post() shouldBe StatusCodes.TooManyRequests
    }

    "refuse a Personal Access Token with 403 and reset nothing (the session user's bucket stays exhausted)" in {
      cleanDb()
      val (_, pat) = createPat(sessionA, "hook-probe")
      val route    = routesFor(Enabled, limit = 3)
      exhaust(route, sessionA, 3)
      statusOf(route, Post(ResetPath).addHeader(bearer(pat))) shouldBe StatusCodes.Forbidden
      list(route, sessionA) shouldBe StatusCodes.TooManyRequests
    }

    "refuse a caller with no credential and reset nothing" in {
      val route = routesFor(Enabled, limit = 3)
      exhaust(route, sessionA, 3)
      val refused = statusOf(route, Post(ResetPath).addHeader(csrfHeader))
      refused shouldBe StatusCodes.Unauthorized
      list(route, sessionA) shouldBe StatusCodes.TooManyRequests
    }

    "refuse a session request without the CSRF header, like every /api POST" in {
      val route = routesFor(Enabled, limit = 3)
      exhaust(route, sessionA, 3)
      statusOf(route, Post(ResetPath).addHeader(sessionCookie(sessionA))) shouldBe StatusCodes.Forbidden
      list(route, sessionA) shouldBe StatusCodes.TooManyRequests
    }

    "answer only POST on the exact path" in {
      val route = routesFor(Enabled, limit = 20)
      statusOf(route, asSession(sessionA, HttpRequest(HttpMethods.GET, ResetPath))) should not be StatusCodes.NoContent
      statusOf(route, asSession(sessionA, Post(ResetPath + "/extra"))) shouldBe StatusCodes.NotFound
    }
  }
}
