package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.PagedResult
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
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

/** HEL-1976: permission routes, public and editor/viewer access, preferences and markdown panel create (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesPermissionsAndPublicSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  // ── 8.2 PermissionRoutes integration tests ────────────────────────────────

  "PermissionRoutes" should {

    "grant permission and return 201 with the grant details" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Shared"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      val body = s"""{"granteeId":"$otherUserId","role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PermissionResponse]
        resp.granteeId shouldBe Some(otherUserId)
        resp.role shouldBe "viewer"
        resp.createdAt should not be empty
      }
    }

    "return 409 Conflict when the same grant is created twice" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Dup Perm"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      val body = s"""{"granteeId":"$otherUserId","role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
      }
    }

    "revoke permission and return 204" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Revoke Test"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      val body = s"""{"granteeId":"$otherUserId","role":"editor"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Delete(s"/api/dashboards/$dashboardId/permissions/$otherUserId") ~> routes() ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }

    // HEL-910 final-gate CR1: a public (grantee_id IS NULL) grant could never be
    // revoked via the UUID-keyed DELETE .../permissions/:userId route, because
    // ResourcePermissionRepository.delete filters granteeId === UUID.fromString(...),
    // which never matches NULL. DELETE .../permissions/public is the dedicated fix.
    // Full lifecycle proven against the live behavior: grant public access, verify
    // it's anonymously readable, revoke it via the new route, verify it's no longer
    // readable — not just that the DELETE call itself returns 204.
    "revoke public access via DELETE .../permissions/public, and verify it actually un-shares" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Public Revoke"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Public Revoke Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      // Grant public viewer access (no granteeId) — same shape as the pre-existing
      // "return 200 for unauthenticated request on a public dashboard" test above.
      val body = """{"role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      // Confirm it's actually anonymously readable before revoking.
      Get(s"/api/dashboards/$dashboardId/panels") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PagedResult[PanelResponse]]
        resp.items should have size 1
        resp.items.head.id shouldBe panelId
      }
      // Revoke via the dedicated public-grant route — must be 204, not the prior
      // unhandled-UUID.fromString 500.
      Delete(s"/api/dashboards/$dashboardId/permissions/public") ~> routes() ~> check {
        status shouldBe StatusCodes.NoContent
      }
      // Confirm the grant is actually gone: anonymous access is hidden again.
      Get(s"/api/dashboards/$dashboardId/panels") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
      // A second revoke finds nothing left to delete.
      Delete(s"/api/dashboards/$dashboardId/permissions/public") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "list all grants for a dashboard (owner only)" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("List Perms"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      val body = s"""{"granteeId":"$otherUserId","role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Get(s"/api/dashboards/$dashboardId/permissions") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PermissionsResponse]
        resp.items should have size 1
        resp.items.head.granteeId shouldBe Some(otherUserId)
        resp.items.head.role shouldBe "viewer"
      }
    }

    "return 404 when a non-owner with no grant tries to manage permissions" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Protected"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      val body = s"""{"granteeId":"$testUserId","role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Dashboard not found")
      }
      Get(s"/api/dashboards/$dashboardId/permissions") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Dashboard not found")
      }
    }
  }

  // ── 8.3 Public panel read integration tests ───────────────────────────────

  "Public panel access" should {

    "return 200 for unauthenticated request on a public dashboard" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Public"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Public Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      // Grant public viewer access (no granteeId)
      val body = """{"role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Get(s"/api/dashboards/$dashboardId/panels") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PagedResult[PanelResponse]]
        resp.items should have size 1
        resp.items.head.id shouldBe panelId
      }
    }

    "return 404 for unauthenticated request on a non-public dashboard" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Private"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      // No public grant — unauthenticated access should be hidden
      Get(s"/api/dashboards/$dashboardId/panels") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  // ── 8.4 Editor / viewer access integration tests ─────────────────────────

  "Editor and viewer access" should {

    "allow an editor to PATCH a panel on the shared dashboard" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Edit Test"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Editable"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      val grantBody = s"""{"granteeId":"$otherUserId","role":"editor"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, grantBody)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      // otherUser patches the panel — should succeed
      val patchBody = """{"title":"Updated by Editor"}"""
      Patch(s"/api/panels/$panelId", HttpEntity(ContentTypes.`application/json`, patchBody)) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PanelResponse].title shouldBe "Updated by Editor"
      }
    }

    "prevent an editor from deleting the dashboard" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("No Delete"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      val grantBody = s"""{"granteeId":"$otherUserId","role":"editor"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, grantBody)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      // otherUser tries to delete the dashboard — should be forbidden
      Delete(s"/api/dashboards/$dashboardId") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[ErrorResponse] shouldBe ErrorResponse("Only the dashboard's owner can delete it")
      }
    }

    "prevent a viewer from patching a panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("View Only"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Read Only Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      val grantBody = s"""{"granteeId":"$otherUserId","role":"viewer"}"""
      Post(s"/api/dashboards/$dashboardId/permissions", HttpEntity(ContentTypes.`application/json`, grantBody)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      // otherUser tries to patch the panel — should be forbidden
      val patchBody = """{"title":"Viewer Attempt"}"""
      Patch(s"/api/panels/$panelId", HttpEntity(ContentTypes.`application/json`, patchBody)) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[ErrorResponse] shouldBe ErrorResponse("You have view-only access to this dashboard")
      }
    }
  }

  "PATCH /api/users/me/update" should {
    "return 200 with updated preferences when updating accent color" in {
      cleanDb()
      val body = """{"fields":["accentColor"],"user":{"accentColor":"#3b82f6"}}"""
      Patch("/api/users/me/update", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val prefs = responseAs[UserPreferences]
        prefs.accentColor shouldBe Some("#3b82f6")
        prefs.zoomLevels shouldBe Map.empty
      }
    }

    "return 200 with updated preferences when updating zoom level" in {
      cleanDb()
      Post("/api/dashboards", CreateDashboardRequest(Some("Test"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val dashboard = responseAs[DashboardResponse]

        // Now update zoom level for that dashboard
        val body = s"""{"fields":["zoomLevel"],"user":{"zoomLevel":1.5,"dashboardId":"${dashboard.id}"}}"""
        Patch("/api/users/me/update", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
          status shouldBe StatusCodes.OK
          val prefs = responseAs[UserPreferences]
          prefs.zoomLevels should contain key dashboard.id
          prefs.zoomLevels(dashboard.id) shouldBe 1.5
        }
      }
    }
  }

  "GET /api/auth/me" should {
    "return user with preferences field" in {
      cleanDb()
      val saveBody = """{"fields":["accentColor"],"user":{"accentColor":"#f97316"}}"""
      Patch("/api/users/me/update", HttpEntity(ContentTypes.`application/json`, saveBody)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      // Now fetch /api/auth/me and verify preferences are included
      Get("/api/auth/me") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val user = responseAs[UserResponse]
        user.id shouldBe testUserId
        user.preferences should not be None
        user.preferences.get.accentColor shouldBe Some("#f97316")
      }
    }
  }

  "POST /api/panels with type: markdown" should {
    "return 201 with content field present" in {
      cleanDb()
      var dashboardId = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("MD Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Notes"), Some("markdown"), Some(JsObject("content" -> JsString("# Hello"))))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[PanelResponse]
        response.`type`                            shouldBe "markdown"
        response.config.asJsObject.fields("content") shouldBe JsString("# Hello")
      }
    }

    "return empty content when no content is provided" in {
      cleanDb()
      var dashboardId = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("MD Test 2"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Empty"), Some("markdown"), None)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[PanelResponse]
        response.`type`                            shouldBe "markdown"
        response.config.asJsObject.fields("content") shouldBe JsString("")
      }
    }
  }
}
