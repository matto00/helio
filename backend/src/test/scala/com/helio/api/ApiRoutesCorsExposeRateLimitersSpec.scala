package com.helio.api

import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.services.telemetry.ProductTelemetryConfig
import com.helio.testsupport.CorsExposeApiBase
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{`Access-Control-Request-Method`, HttpOrigin, Origin}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.exceptions.TestFailedException

import java.util.UUID

/** HEL-1990: the in-memory rate limiters (general `/api`, source fetch, product events, insight refresh) answer a `429` a browser on
 *  another origin can read `Retry-After` from. Each test drives the ASSEMBLED `ApiRoutes(...).routes` tree with an allowed `Origin`
 *  (never a route wrapped in its own `cors(...)`), on its own instance so its small budget is reachable by no other test. Rows 1, 2
 *  and 5 share the body `Rate limit exceeded`, so each also pins WHICH limiter answered by the request count: the 429 arrives at
 *  exactly its own budget + 1 while every other budget on that instance is larger. */
class ApiRoutesCorsExposeRateLimitersSpec extends CorsExposeApiBase {

  private val generous = PipelineRunGuardConfig.fromEnv().copy(sourceFetchRateLimitPerWindow = 1000)

  /** Sends `next()` until a `429` arrives (at most `max` requests); returns how many were sent, the response and its body. */
  private def untilRefused(route: Route, max: Int)(next: () => HttpRequest): (Int, HttpResponse, String) = {
    var sent = 0
    while (sent < max) {
      sent += 1
      val (refused, resp, body) = next() ~> route ~> check { (status == StatusCodes.TooManyRequests, response, responseAs[String]) }
      if (refused) return (sent, resp, body)
    }
    fail(s"no 429 within $max requests")
  }

  "the general /api limiter (row 1)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read, at exactly request budget + 1" in {
      val route                 = newRoutes(rateLimitConfig = RateLimitConfig(requestsPerWindow = 3, windowSeconds = 60), guardConfig = generous)
      val (sent, resp, body) = untilRefused(route, 10)(() => asUser(userA, HttpMethods.GET, "/api/dashboards"))
      sent shouldBe 4
      assertReadableRefusal(resp, StatusCodes.TooManyRequests, body, Some("Rate limit exceeded"))
    }
  }

  "the source-fetch limiter (row 2)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read, at exactly its own budget + 1 (general budget 120)" in {
      val route                 = newRoutes(guardConfig = generous.copy(sourceFetchRateLimitPerWindow = 2))
      val dsId                  = seedDataset(userA)
      val (sent, resp, body) = untilRefused(route, 10)(() => asUser(userA, HttpMethods.GET, s"/api/data-sources/$dsId/preview"))
      sent shouldBe 3
      assertReadableRefusal(resp, StatusCodes.TooManyRequests, body, Some("Rate limit exceeded"))
    }
  }

  "the product-events limiter (row 5)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read, at exactly its own budget + 1 (general budget 120)" in {
      val route                 = newRoutes(guardConfig = generous, telemetryConfig = ProductTelemetryConfig.fromEnv().copy(rateLimitPerWindow = 2))
      val event                 = """{"events":[{"event":"first_dashboard_rendered"}]}"""
      val (sent, resp, body) = untilRefused(route, 10)(() => asUser(userA, HttpMethods.POST, "/api/events", Some(event)))
      sent shouldBe 3
      assertReadableRefusal(resp, StatusCodes.TooManyRequests, body, Some("Rate limit exceeded"))
    }
  }

  "the insight-refresh limiter (row 6)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read, within a bound well above its budget" in {
      // No constructor seam (the budget is read from INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW, default 6): the limiter runs before the
      // service, so any output id reaches it. The value is never assumed, only bounded.
      val route = newRoutes(guardConfig = generous)
      val id    = UUID.randomUUID().toString
      val (sent, resp, body) =
        try untilRefused(route, 50)(() => asUser(userA, HttpMethods.POST, s"/api/outputs/$id/insight/refresh"))
        catch { case e: TestFailedException => fail(s"${e.getMessage}; is INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW above 50?") }
      info(s"429 at request $sent")
      assertReadableRefusal(resp, StatusCodes.TooManyRequests, body, Some("Insight refresh rate limit exceeded"))
    }
  }

  // Guard, not a red test: green before and after the change; failable by mutating the allowed methods list.
  "the CORS origins and methods (invariants guard)" should {
    val route = newRoutes()
    "still answer a preflight from the allowed origin with the same methods and credentials" in {
      val preflight = HttpRequest(HttpMethods.OPTIONS, "/api/dashboards")
        .addHeader(originHeader).addHeader(`Access-Control-Request-Method`(HttpMethods.POST))
      preflight ~> route ~> check {
        val methods = response.headers.find(_.is("access-control-allow-methods")).map(_.value.split(",").map(_.trim).toSet)
        methods shouldBe Some(Set("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"))
        response.headers.find(_.is("access-control-allow-credentials")).map(_.value) shouldBe Some("true")
        response.headers.find(_.is("access-control-allow-origin")).map(_.value) shouldBe Some(AllowedOrigin)
      }
    }
    "still refuse a disallowed origin with a 403 and neither allow-origin nor expose-headers" in {
      HttpRequest(HttpMethods.GET, "/health").addHeader(Origin(HttpOrigin("http://evil.example.com"))) ~> route ~> check {
        status shouldBe StatusCodes.Forbidden
        response.headers.find(_.is("access-control-allow-origin")) shouldBe None
        response.headers.find(_.is("access-control-expose-headers")) shouldBe None
      }
    }
  }
}
