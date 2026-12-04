package com.helio.api

import com.helio.api.http.SessionCookies
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.model.headers.Cookie
import com.helio.domain.model.{User, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.UserRepository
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
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt

/** HEL-1976: GET /api/auth/me and the dashboard and panel ACL enforcement (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesAclAndMeSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  // HEL-904 task 4.5: "DataType ownership enforcement" ACL test block removed outright -- /api/types no longer exists.


  // HEL-904 task 4.1: the "Cross-user panel type binding" test (Task 7.5) is
  // removed outright -- Text/Markdown's data-bound "Source mode" no longer
  // exists, so a panel can no longer carry a `type_id` binding to leak
  // cross-user in the first place.

  "GET /api/auth/me" should {

    "return 200 with user info for a valid token" in {
      cleanDb()
      var token = ""
      // Register via realSessionRoutes to get a real DB session token
      Post("/api/auth/register", RegisterRequest("me@example.com", "password123", Some("Me User"))) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Created
        token = sessionCookieValue(response)
      }
      Get("/api/auth/me").withHeaders(Cookie(SessionCookies.Name -> token)) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.OK
        val user = responseAs[UserResponse]
        user.email shouldBe "me@example.com"
        user.displayName shouldBe Some("Me User")
        user.id should not be empty
        user.tier shouldBe "free"
      }
    }

    "return 401 for an expired or unknown token" in {
      cleanDb()
      Get("/api/auth/me").withHeaders(Cookie(SessionCookies.Name -> "deadbeef00000000")) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "return 401 when no session cookie is provided" in {
      cleanDb()
      Get("/api/auth/me") ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }
  }

  "GET /api/auth/me unexpected internal failure" should {

    // HEL-311: if the user-lookup future fails unexpectedly, the route must
    // return a generic 500 that does NOT leak the exception message
    // (previously it returned `ex.getMessage` in the body), and must log the
    // full exception + stack trace server-side.
    "return a generic 500 without leaking the exception message, and log the detail" in {
      cleanDb()
      var token = ""
      Post("/api/auth/register", RegisterRequest("me-fail@example.com", "password123", None)) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Created
        token = sessionCookieValue(response)
      }

      val secret = "leaky-internal-detail-should-not-surface-hel311"
      val failingUserRepo = new UserRepository(db)(typedSystem.executionContext) {
        override def findById(userId: UserId): Future[Option[User]] =
          Future.failed(new RuntimeException(secret))
      }
      val failingRoutes: Route = new ApiRoutes(
        dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem,
        stubConnector(Left("no real HTTP in tests")), failingUserRepo, realSessionRepo, userPreferenceRepo,
        pipelineRepo, pipelineStepRepo, new PipelineRunCache(),
        new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
        dbContext = ctx
      ).routes

      val logbackLogger = LoggerFactory.getLogger(classOf[ApiRoutes]).asInstanceOf[LogbackLogger]
      val appender       = new ListAppender[ILoggingEvent]()
      appender.start()
      logbackLogger.addAppender(appender)

      try {
        Get("/api/auth/me").withHeaders(Cookie(SessionCookies.Name -> token)) ~> failingRoutes ~> check {
          status shouldBe StatusCodes.InternalServerError
          val body = responseAs[String]
          body should not include secret
          body should include("Internal server error")
        }

        import scala.jdk.CollectionConverters._
        val events = appender.list.asScala.toSeq
        val logged = events.find(e => Option(e.getThrowableProxy).exists(_.getMessage == secret))
        logged shouldBe defined
      } finally {
        logbackLogger.detachAppender(appender)
      }
    }
  }

  "ACL enforcement on DashboardRoutes" should {

    "allow owner to PATCH their own dashboard" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Owner Dash"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Patch(s"/api/dashboards/$dashboardId", UpdateDashboardRequest(Some("Renamed"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[DashboardResponse].name shouldBe "Renamed"
      }
    }

    "return 404 when non-owner (no grant) attempts PATCH on dashboard (HEL-265 CS4)" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Owner Dash"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      // otherUser has no grant → 404 (no existence leak)
      Patch(s"/api/dashboards/$dashboardId", UpdateDashboardRequest(Some("Hacked"), None, None)) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "allow owner to DELETE their own dashboard" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("To Delete"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Delete(s"/api/dashboards/$dashboardId") ~> routes() ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }

    "return 404 when non-owner (no grant) attempts DELETE on dashboard (HEL-265 CS4)" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Protected Dash"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      // otherUser has no grant → 404 (no existence leak)
      Delete(s"/api/dashboards/$dashboardId") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 404 when non-owner attempts GET on dashboard panels" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Panels Dash"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      Get(s"/api/dashboards/$dashboardId/panels") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Dashboard not found")
      }
    }

    "return 404 when non-owner (no grant) attempts duplicate on dashboard (HEL-265 CS4)" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Dup Dash"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      // otherUser has no grant → 404 (no existence leak)
      Post(s"/api/dashboards/$dashboardId/duplicate") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 404 when non-owner (no grant) attempts export on dashboard (HEL-265 CS4)" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Export Dash"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dashboardId = responseAs[DashboardResponse].id
      }
      // otherUser has no grant → 404 (no existence leak)
      Get(s"/api/dashboards/$dashboardId/export") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "ACL enforcement on PanelRoutes" should {

    "allow owner to PATCH their own panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("D"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("My Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      Patch(s"/api/panels/$panelId", UpdatePanelRequest(Some("Renamed Panel"), None, None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PanelResponse].title shouldBe "Renamed Panel"
      }
    }

    "return 404 when non-owner attempts PATCH on panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("D"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("My Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      Patch(s"/api/panels/$panelId", UpdatePanelRequest(Some("Hacked"), None, None, None)) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Panel not found")
      }
    }

    "allow owner to DELETE their own panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("D"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("To Delete"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      Delete(s"/api/panels/$panelId") ~> routes() ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }

    "return 404 when non-owner attempts DELETE on panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("D"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Protected Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      Delete(s"/api/panels/$panelId") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Panel not found")
      }
    }

    "return 404 when non-owner attempts duplicate on panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("D"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("Dup Panel"), None, None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }
      Post(s"/api/panels/$panelId/duplicate") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("Panel not found")
      }
    }
  }
}
