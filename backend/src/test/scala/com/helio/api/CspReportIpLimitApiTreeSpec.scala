package com.helio.api

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.auth.{MfaRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testsupport.JsonLogCapture
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Future

/** HEL-1859 task 4.4: the per-address budget of `POST /api/csp-reports` (policy `csp_report`, `CSP_REPORT_IP_LIMIT`, default
 *  20 a 60 s window) on the assembled `ApiRoutes` tree, behind HEL-837's address resolution. It is counted inside the matched
 *  path and method and BEFORE the body is looked at, shares nothing with the other four budgets, and the route stays outside
 *  cors, CSRF and the general `/api` limiter. Only an over-limit sender sees a `429`; every other answer stays `204`. */
class CspReportIpLimitApiTreeSpec extends AnyWordSpec with Matchers with JsonProtocols with ApiTokenAuthSupport {

  private val Forwarded = Map("RATE_LIMIT_TRUSTED_PROXY_HOPS" -> "1")
  private val Small     = Map(
    "CSP_REPORT_IP_LIMIT" -> "3", "ANON_IP_RATE_LIMIT_PER_WINDOW" -> "3", "AUTH_REGISTER_IP_LIMIT" -> "2",
    "AUTH_SIGN_IN_IP_LIMIT" -> "2", "AUTH_GOOGLE_START_IP_LIMIT" -> "2"
  )
  private val CspType = ContentType(MediaType.customWithFixedCharset("application", "csp-report", HttpCharsets.`UTF-8`))

  private def treeFor(env: Map[String, String]): Route = {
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
      mfaRepo = new MfaRepository(appDb)(ec),
      apiTokenRepo = apiTokenRepo,
      dbContext = ctx,
      rateLimitConfig = RateLimitConfig(requestsPerWindow = 100000, windowSeconds = 60),
      clientIpEnv = env
    ).routes
  }

  private def from(address: String, req: HttpRequest): HttpRequest = req.addHeader(RawHeader("X-Forwarded-For", s"9.9.9.9, $address"))
  private def statusOf(route: Route, req: HttpRequest): StatusCode = req ~> route ~> check(status)

  private def reportBody(marker: String): String =
    JsObject(
      "csp-report" -> JsObject(
        "effective-directive" -> JsString("img-src"),
        "blocked-uri"         -> JsString(s"https://$marker.example.com/p"),
        "document-uri"        -> JsString("https://helioapp.dev/home"),
        "disposition"         -> JsString("report")
      )
    ).compactPrint

  private def report(address: String, marker: String): HttpRequest =
    from(address, Post("/api/csp-reports", HttpEntity(CspType, ByteString(reportBody(marker)))))

  private def violationLines(out: String, marker: String) =
    out.split("\n").toSeq.filter(l => l.contains("\"csp_violation\"") && l.contains(marker))

  "the report budget" should {
    "refuse the 21st report of one address with 429 and Retry-After, log nothing for it, and leave a second address alone (default 20)" in
      JsonLogCapture.withCapture("ROOT") { out =>
        val route = treeFor(Forwarded)
        val first = (1 to 20).map(i => statusOf(route, report("198.51.100.1", s"a$i")))
        first.distinct shouldBe Seq(StatusCodes.NoContent)
        report("198.51.100.1", "a21") ~> route ~> check {
          status shouldBe StatusCodes.TooManyRequests
          header("Retry-After").map(_.value.toLong).get should be >= 1L
          responseAs[ErrorResponse].message should include("security reports")
        }
        (1 to 20).foreach(i => violationLines(out(), s"a$i.example.com") should have size 1)
        violationLines(out(), "a21.example.com") shouldBe empty
        statusOf(route, report("198.51.100.2", "b1")) shouldBe StatusCodes.NoContent
        violationLines(out(), "b1.example.com") should have size 1
      }

    "be its own budget: exhausting it leaves the anonymous, register and sign-in budgets of that address untouched" in {
      val route = treeFor(Forwarded ++ Small)
      (1 to 3).map(i => statusOf(route, report("198.51.100.3", s"c$i"))).distinct shouldBe Seq(StatusCodes.NoContent)
      statusOf(route, report("198.51.100.3", "c4")) shouldBe StatusCodes.TooManyRequests
      // The anonymous budget (3) is exactly intact: three credential-less requests pass, the fourth is refused.
      (1 to 3).foreach(_ => statusOf(route, from("198.51.100.3", Get("/api/auth/me"))) should not be StatusCodes.TooManyRequests)
      statusOf(route, from("198.51.100.3", Get("/api/auth/me"))) shouldBe StatusCodes.TooManyRequests
      // Register and sign-in (2 each, the anonymous budget out of the way) are exactly intact too.
      val wide = treeFor(Forwarded ++ Small + ("ANON_IP_RATE_LIMIT_PER_WINDOW" -> "1000"))
      (1 to 3).foreach(i => statusOf(wide, report("198.51.100.8", s"c8$i")))
      statusOf(wide, report("198.51.100.8", "c84")) shouldBe StatusCodes.TooManyRequests
      (1 to 2).foreach(_ => statusOf(wide, from("198.51.100.8", Post("/api/auth/register"))) should not be StatusCodes.TooManyRequests)
      statusOf(wide, from("198.51.100.8", Post("/api/auth/register"))) shouldBe StatusCodes.TooManyRequests
      (1 to 2).foreach(_ => statusOf(wide, from("198.51.100.8", Post("/api/auth/login"))) should not be StatusCodes.TooManyRequests)
      statusOf(wide, from("198.51.100.8", Post("/api/auth/login"))) shouldBe StatusCodes.TooManyRequests
      // The Google start budget (2) too.
      (1 to 2).foreach(_ => statusOf(wide, from("198.51.100.8", Post("/api/auth/google/start"))) should not be StatusCodes.TooManyRequests)
      statusOf(wide, from("198.51.100.8", Post("/api/auth/google/start"))) shouldBe StatusCodes.TooManyRequests
    }

    "not be spent by the other budgets: exhausting the anonymous budget leaves reports working" in {
      val route = treeFor(Forwarded ++ Small)
      (1 to 5).map(_ => statusOf(route, from("198.51.100.4", Get("/api/auth/me")))).last shouldBe StatusCodes.TooManyRequests
      (1 to 3).map(i => statusOf(route, report("198.51.100.4", s"d$i"))).distinct shouldBe Seq(StatusCodes.NoContent)
    }

    "count nothing for a wrong method or a wrong path" in {
      val route = treeFor(Forwarded ++ Small + ("ANON_IP_RATE_LIMIT_PER_WINDOW" -> "1000"))
      for (_ <- 1 to 6) {
        statusOf(route, from("198.51.100.5", Get("/api/csp-reports")))
        statusOf(route, from("198.51.100.5", Put("/api/csp-reports", HttpEntity(CspType, ByteString("{}")))))
        statusOf(route, from("198.51.100.5", Post("/api/csp-reports/extra", HttpEntity(CspType, ByteString("{}")))))
        statusOf(route, from("198.51.100.5", Post("/api/csp-report", HttpEntity(CspType, ByteString("{}")))))
        statusOf(route, from("198.51.100.5", Post("/api/csp-reports/", HttpEntity(CspType, ByteString("{}")))))
      }
      (1 to 3).map(i => statusOf(route, report("198.51.100.5", s"e$i"))).distinct shouldBe Seq(StatusCodes.NoContent)
      statusOf(route, report("198.51.100.5", "e4")) shouldBe StatusCodes.TooManyRequests
    }

    "count an oversized or wrong-type body: the check is before the body is looked at" in {
      val route = treeFor(Forwarded ++ Small)
      val oversized = from("198.51.100.6", Post("/api/csp-reports", HttpEntity(CspType, ByteString("x" * (17 * 1024)))))
      val wrongType = from("198.51.100.6", Post("/api/csp-reports", HttpEntity(ContentTypes.`text/plain(UTF-8)`, ByteString("hello"))))
      val empty     = from("198.51.100.6", Post("/api/csp-reports"))
      Seq(oversized, wrongType, empty).map(statusOf(route, _)).distinct shouldBe Seq(StatusCodes.NoContent)
      statusOf(route, report("198.51.100.6", "f1")) shouldBe StatusCodes.TooManyRequests
    }

    "keep answering 204, not an error, to a request whose address cannot be known" in {
      val route = treeFor(Small)
      (1 to 8).map(i => statusOf(route, report("198.51.100.7", s"g$i"))).distinct shouldBe Seq(StatusCodes.NoContent)
    }
  }
}
