package com.helio.api

import com.helio.api.http.AuthDirectives
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, `Set-Cookie`}
import com.helio.domain.model.User
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.api.protocols.agents.{CreateAgentMemoryRequest, PutAgentPreferencesRequest, PutMemoryEnabledRequest}
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.JdbcBackend
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-1976: protected-route 401s, the catalog reads and POST /api/auth/register (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesProtectedAndRegisterSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  // ── Session middleware — 401 tests ───────────────────────────────────────────

  "Protected routes" should {

    "return 401 for GET /api/dashboards without Authorization" in {
      Get("/api/dashboards") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for POST /api/dashboards without Authorization" in {
      Post("/api/dashboards", CreateDashboardRequest(Some("Test"))) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 404 for GET /api/dashboards/:id/panels without Authorization (non-public resource)" in {
      Get("/api/dashboards/some-id/panels") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 401 for POST /api/panels without Authorization" in {
      Post("/api/panels", CreatePanelRequest(Some("some-id"), Some("Test"), None, None)) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for an expired or unknown token" in {
      import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
      Get("/api/dashboards").withHeaders(Authorization(OAuth2BearerToken("unknown-bad-token"))) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for GET /api/connector-types without Authorization (HEL-484)" in {
      Get("/api/connector-types") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for GET /api/connector-brands without Authorization (HEL-2181)" in {
      Get("/api/connector-brands") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    // HEL-391: composed-route-tree coverage for GET /api/pipeline-shapes. This is the test that
    // would have caught the round-1 design-gate routing collision (design.md Risks;
    // skeptic-design-1.md change request 2) — it drives the request through the fully composed
    // `ApiRoutes` tree (not the isolated `PipelineShapeRoutes` route object covered by
    // `PipelineShapeRoutesSpec`), so a future mounting mistake that let `PipelineRoutes`'s
    // `path(PipelineIdSegment)` catch-all swallow `/api/pipeline-shapes` would fail here.
    "return 401 for GET /api/pipeline-shapes without Authorization (HEL-391)" in {
      Get("/api/pipeline-shapes") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 200 with the real shape catalog for GET /api/pipeline-shapes when authenticated (HEL-391)" in {
      Get("/api/pipeline-shapes") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val entries = responseAs[Vector[PipelineShapeCatalogEntryResponse]]
        entries.map(_.id) should contain("passthrough")
      }
    }

    // HEL-402: composed-route-tree coverage for POST /api/pipeline-shapes/:id/expand — the same
    // routing-collision guard as the GET catalog test above, but for the new expand endpoint.
    "return 401 for POST /api/pipeline-shapes/single-row/expand without Authorization (HEL-402)" in {
      Post("/api/pipeline-shapes/single-row/expand", ExpandPipelineShapeRequest(JsObject.empty)) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 200 and expand a real shape via POST /api/pipeline-shapes/:id/expand when authenticated (HEL-402)" in {
      val params = JsObject(
        "mode"     -> JsString("aggregate"),
        "measures" -> JsArray(
          JsObject("fn" -> JsString("sum"), "field" -> JsString("amount"), "alias" -> JsString("total"))
        )
      )
      // HEL-906 cycle 7 (task 3.8, BREAKING): {steps, outputs} envelope, not a bare array.
      Post("/api/pipeline-shapes/single-row/expand", ExpandPipelineShapeRequest(params)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[ExpandPipelineShapeResponse]
        resp.steps.map(_.kind) shouldBe Vector("aggregate")
      }
    }

    // HEL-1136: composed-route-tree coverage for GET /api/pipeline-step-catalog — the same
    // routing-collision guard as the pipeline-shapes tests above (design.md Decision 2), driven
    // through the fully composed `ApiRoutes` tree so a future mounting mistake that let
    // `PipelineRoutes`'s `path(PipelineIdSegment)` catch-all swallow `/api/pipeline-step-catalog`
    // would fail here, not just in the isolated `PipelineStepCatalogRoutesSpec`.
    "return 401 for GET /api/pipeline-step-catalog without Authorization (HEL-1136)" in {
      Get("/api/pipeline-step-catalog") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 200 with the real step catalog for GET /api/pipeline-step-catalog when authenticated (HEL-1136)" in {
      Get("/api/pipeline-step-catalog") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineStepCatalogResponse]
        resp.steps.map(_.kind) should contain("select")
        resp.groups.map(_.id) should contain("filter-shape")
      }
    }

    // HEL-472 (420-A): composed-route-tree coverage for /api/preferences — proves the request
    // is rejected by the AuthDirectives layer itself (before ever reaching
    // agentPreferencesServiceOpt.fold(reject)), so this holds even though `rawRoutes()` doesn't
    // wire an AgentPreferencesRepository. Full GET/PUT round-trip coverage (default object,
    // full-replace semantics) lives in the isolated `AgentPreferencesRoutesSpec`.
    "return 401 for GET /api/preferences without Authorization (HEL-472)" in {
      Get("/api/preferences") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for PUT /api/preferences without Authorization (HEL-472)" in {
      val body = PutAgentPreferencesRequest(None, None, None, None)
      Put("/api/preferences", body) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    // HEL-531 (420-E): same composed-route-tree 401 coverage as the two /api/preferences tests
    // above — the dedicated memory-enabled endpoint sits behind the SAME AuthDirectives layer, so
    // this holds even though `rawRoutes()` doesn't wire an AgentPreferencesRepository either. Full
    // opt-out/opt-in round-trip coverage lives in the isolated `AgentPreferencesRoutesSpec`.
    "return 401 for PUT /api/preferences/memory-enabled without Authorization (HEL-531)" in {
      val body = PutMemoryEnabledRequest(memoryEnabled = false)
      Put("/api/preferences/memory-enabled", body) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    // HEL-478 (420-B): composed-route-tree coverage for /api/agent/memory — proves the request
    // is rejected by the AuthDirectives layer itself (before ever reaching
    // agentMemoryServiceOpt.fold(reject)), so this holds even though `rawRoutes()` doesn't wire
    // an AgentMemoryRepository. Full CRUD coverage (create-then-list, invalid-kind 400,
    // delete-then-404, clear-then-empty) lives in the isolated `AgentMemoryRoutesSpec`.
    "return 401 for GET /api/agent/memory without Authorization (HEL-478)" in {
      Get("/api/agent/memory") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for POST /api/agent/memory without Authorization (HEL-478)" in {
      Post("/api/agent/memory", CreateAgentMemoryRequest("fact", "something")) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for DELETE /api/agent/memory/:id without Authorization (HEL-478)" in {
      import java.util.UUID
      Delete(s"/api/agent/memory/${UUID.randomUUID()}") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for DELETE /api/agent/memory (clear all) without Authorization (HEL-478)" in {
      Delete("/api/agent/memory") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for GET /api/audit-events without Authorization (HEL-488)" in {
      Get("/api/audit-events") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    // HEL-704: composed-route-tree coverage for /api/beta-access — proves the request is
    // rejected by the AuthDirectives layer itself (before ever reaching
    // betaAccessServiceOpt.fold(reject)), so this holds even though `rawRoutes()` doesn't wire a
    // DbContext either. Full status-code coverage (204/409/503/502/429 for request, 200/400/409
    // for redeem) lives in the isolated `BetaAccessRoutesSpec`.
    "return 401 for POST /api/beta-access/request without Authorization (HEL-704)" in {
      Post("/api/beta-access/request") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "return 401 for POST /api/beta-access/redeem without Authorization (HEL-704)" in {
      Post("/api/beta-access/redeem", RedeemInviteCodeRequest("some-code")) ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Unauthorized"
      }
    }

    "POST /api/dashboards with valid token sets createdBy to the authenticated user ID" in {
      cleanDb()
      Post("/api/dashboards", CreateDashboardRequest(Some("Auth Dashboard"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[DashboardResponse]
        response.meta.createdBy shouldBe Some(testUserId)
      }
    }

    "POST /api/panels with valid token sets createdBy to the authenticated user ID" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Operations"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Auth Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[PanelResponse]
        response.meta.createdBy shouldBe Some(testUserId)
      }
    }
  }

  // ── Auth ─────────────────────────────────────────────────────────────────────

  "POST /api/auth/register" should {

    "return 201 with token and user on successful registration" in {
      cleanDb()
      val req = RegisterRequest("test@example.com", "password123", Some("Test User"))
      Post("/api/auth/register", req) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[AuthResponse]
        resp.expiresAt should not be empty
        resp.user.email shouldBe "test@example.com"
        resp.user.displayName shouldBe Some("Test User")
        resp.user.id should not be empty
        // HEL-703: a non-allowlisted email (the test harness's default, empty allowlist) defaults
        // to `free`.
        resp.user.tier shouldBe "free"
        // HEL-287 CodeQL #8: the session token is delivered via `Set-Cookie`
        // only — never in the JSON body.
        sessionCookieValue(response) should not be empty
        val body = responseAs[String]
        body should not include "password_hash"
        body should not include "passwordHash"
        body should not include "\"token\""
      }
    }

    "sets Set-Cookie with HttpOnly, Path=/, Max-Age=2592000 (30 days), and dev SameSite=Lax (design.md D1)" in {
      cleanDb()
      val req = RegisterRequest("cookie-attrs@example.com", "password123", None)
      Post("/api/auth/register", req) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val cookieHeaderValue = header[`Set-Cookie`].map(_.value).getOrElse(fail("no Set-Cookie header"))
        cookieHeaderValue should include("HttpOnly")
        cookieHeaderValue should include("Path=/")
        cookieHeaderValue should include("Max-Age=2592000")
        cookieHeaderValue should include("SameSite=Lax")
        // Test fixtures use the default (dev-shaped) CookieConfig(secure=false);
        // Secure only appears when COOKIE_SECURE=true (prod), see CookieConfig.
        cookieHeaderValue should not include "Secure"
      }
    }

    "return 409 on duplicate email" in {
      cleanDb()
      val req = RegisterRequest("dup@example.com", "password123", None)
      Post("/api/auth/register", req) ~> routes() ~> check { status shouldBe StatusCodes.Created }
      Post("/api/auth/register", req) ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[ErrorResponse].message should include("email")
      }
    }

    "return 400 on invalid email format" in {
      cleanDb()
      val req = RegisterRequest("not-an-email", "password123", None)
      Post("/api/auth/register", req) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("email")
      }
    }

    "return 400 when password is too short" in {
      cleanDb()
      val req = RegisterRequest("short@example.com", "abc", None)
      Post("/api/auth/register", req) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("password")
      }
    }

    "return 400 when required fields are absent from JSON payload" in {
      cleanDb()
      Post(
        "/api/auth/register",
        HttpEntity(ContentTypes.`application/json`, """{"displayName":"NoEmailOrPassword"}""")
      ) ~> Route.seal(routes()) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }
}
