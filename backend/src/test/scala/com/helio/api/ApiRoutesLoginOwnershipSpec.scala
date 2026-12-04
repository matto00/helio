package com.helio.api

import com.helio.api.http.SessionCookies
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, `Set-Cookie`}
import com.helio.domain.model.{AuthenticatedUser, PagedResult, PanelId, UserId, UserSession}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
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

/** HEL-1976: login, logout, session token hashing and ownership enforcement (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesLoginOwnershipSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  "POST /api/auth/login" should {

    "return 200 with token and user on successful login" in {
      cleanDb()
      Post("/api/auth/register", RegisterRequest("login@example.com", "password123", None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Post("/api/auth/login", LoginRequest("login@example.com", "password123")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AuthResponse]
        resp.user.email shouldBe "login@example.com"
        resp.user.tier shouldBe "free"
        sessionCookieValue(response) should not be empty
        val body = responseAs[String]
        body should not include "password_hash"
        body should not include "passwordHash"
        body should not include "\"token\""
      }
    }

    "return 401 with generic message on wrong password" in {
      cleanDb()
      Post("/api/auth/register", RegisterRequest("wrong@example.com", "correctpass", None)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Post("/api/auth/login", LoginRequest("wrong@example.com", "wrongpassword")) ~> routes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Invalid email or password"
      }
    }

    "return 401 with identical generic message on unknown email" in {
      cleanDb()
      Post("/api/auth/login", LoginRequest("nobody@example.com", "somepassword")) ~> routes() ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[ErrorResponse].message shouldBe "Invalid email or password"
      }
    }

    "return 400 when fields are empty" in {
      cleanDb()
      Post("/api/auth/login", LoginRequest("", "")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "POST /api/auth/logout" should {

    "return 204 and invalidate the token so a second logout returns 401" in {
      cleanDb()
      var token = ""
      // logout now resolves identity via authDirectives.authenticate, which
      // must look the cookie up in a real session store — the stub-backed
      // routes() harness only recognizes its two fixed test tokens, so this
      // round-trip needs realSessionRoutes() (see the "GET /api/auth/me"
      // tests below for the same requirement).
      Post("/api/auth/register", RegisterRequest("logout@example.com", "password123", None)) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Created
        token = sessionCookieValue(response)
      }
      Post("/api/auth/logout").withHeaders(Cookie(SessionCookies.Name -> token), csrfHeader) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.NoContent
        // Clears the cookie (Max-Age=0) so the browser drops it immediately.
        header[`Set-Cookie`].map(_.value) should contain("helio_session=; Max-Age=0; Path=/; HttpOnly; SameSite=Lax")
      }
      Post("/api/auth/logout").withHeaders(Cookie(SessionCookies.Name -> token), csrfHeader) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "return 401 when no session cookie is provided" in {
      cleanDb()
      Post("/api/auth/logout") ~> rawRoutes() ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "return 401 for an unrecognised session cookie" in {
      cleanDb()
      Post("/api/auth/logout").withHeaders(Cookie(SessionCookies.Name -> "deadbeefdeadbeef"), csrfHeader) ~> routes() ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }
  }

  // ── Session token hashing at rest (HEL-288) ─────────────────────────────────

  "user_sessions token hashing" should {

    "persist only the SHA-256 hex digest of the raw session token, never the raw value" in {
      cleanDb()
      var token = ""
      Post("/api/auth/register", RegisterRequest("hash-check@example.com", "password123", None)) ~> realSessionRoutes() ~> check {
        status shouldBe StatusCodes.Created
        token = sessionCookieValue(response)
      }

      import slick.jdbc.PostgresProfile.api._
      val expectedHash = TokenHashing.sha256Hex(token)
      val storedHash = await(
        db.run(sql"SELECT token_hash FROM user_sessions WHERE token_hash = $expectedHash".as[String].head)
      )
      storedHash shouldBe expectedHash
      storedHash should not be token

      // The raw token exists nowhere in the column.
      val rawHits = await(db.run(sql"SELECT COUNT(*) FROM user_sessions WHERE token_hash = $token".as[Int].head))
      rawHits shouldBe 0
    }

    "round-trip createSession / findSession / deleteSession / findValidSession by hashing the raw token at every lookup" in {
      cleanDb()
      val userId    = UserId(testUserId)
      val now       = Instant.now()
      val rawToken  = "repo-roundtrip-raw-token"
      val session   = UserSession(token = rawToken, userId = userId, createdAt = now, expiresAt = now.plusSeconds(3600))

      val created = await(userRepo.createSession(session))
      created.token shouldBe rawToken // createSession returns the original raw-token session unchanged

      // findValidSession (the hot auth path) hashes the incoming raw token to match the stored hash.
      await(realSessionRepo.findValidSession(rawToken)) shouldBe Some(AuthenticatedUser(userId))
      // The already-hashed value is not itself a valid raw token at lookup time.
      await(realSessionRepo.findValidSession(TokenHashing.sha256Hex(rawToken))) shouldBe None

      // findSession hashes the incoming raw token and returns the raw token back on the domain object.
      val found = await(userRepo.findSession(rawToken))
      found.map(_.token) shouldBe Some(rawToken)
      found.map(_.userId) shouldBe Some(userId)

      // deleteSession hashes the incoming raw token before deleting.
      await(userRepo.deleteSession(rawToken))
      await(userRepo.findSession(rawToken)) shouldBe None
      await(realSessionRepo.findValidSession(rawToken)) shouldBe None
    }
  }

  // ── Ownership enforcement ────────────────────────────────────────────────────

  "Ownership enforcement" should {

    "GET /api/dashboards returns only the calling user's dashboards" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      // Create a dashboard as testUser via the API
      Post("/api/dashboards", CreateDashboardRequest(Some("My Dashboard"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }

      // Insert a dashboard directly belonging to a different user
      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-1', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))

      Get("/api/dashboards") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[PagedResult[DashboardResponse]].items
        items should have size 1
        items.head.name shouldBe "My Dashboard"
      }
    }

    "PATCH /api/dashboards/:id returns 404 when caller has no grant on the dashboard (HEL-265 CS4)" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      // Insert a dashboard owned by another user (testUser has no grant)
      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-2', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))

      Patch("/api/dashboards/other-dash-2", UpdateDashboardRequest(name = Some("Hacked"), appearance = None, layout = None)) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "DELETE /api/dashboards/:id returns 404 when caller has no grant on the dashboard (HEL-265 CS4)" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-3', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))

      Delete("/api/dashboards/other-dash-3") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET /api/dashboards/:id/panels returns 404 (existence not leaked) when caller does not own the dashboard" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-4', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))

      Get("/api/dashboards/other-dash-4/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse].message shouldBe "Dashboard not found"
      }
    }

    "PATCH /api/panels/:id returns 404 (existence not leaked) when caller does not own the panel" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-5', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))
      await(db.run(sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id) VALUES ('other-panel-1', 'other-dash-5', 'Other Panel', 'other-user', now(), now(), '{"background":"transparent","color":"inherit","transparency":0.0}', 'text', '00000000-0000-0000-0000-000000000098')"""))

      Patch("/api/panels/other-panel-1", UpdatePanelRequest(title = Some("Hacked"), appearance = None, `type` = None, config = None)) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse].message shouldBe "Panel not found"
      }
    }

    "DELETE /api/panels/:id returns 404 (existence not leaked) when caller does not own the panel" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-6', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))
      await(db.run(sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id) VALUES ('other-panel-2', 'other-dash-6', 'Other Panel', 'other-user', now(), now(), '{"background":"transparent","color":"inherit","transparency":0.0}', 'text', '00000000-0000-0000-0000-000000000098')"""))

      Delete("/api/panels/other-panel-2") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse].message shouldBe "Panel not found"
      }
    }

    "POST /api/panels/:id/duplicate sets the calling user as owner of the new panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Operations"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post("/api/panels", CreatePanelRequest(Some(dashboardId), Some("CPU Usage"), None, None)) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      var dupId = ""
      Post(s"/api/panels/$panelId/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        dupId = responseAs[PanelResponse].id
      }

      val dupPanel = await(panelRepo.findByIdInternal(PanelId(dupId)))
      dupPanel.isDefined shouldBe true
      dupPanel.get.ownerId shouldBe UserId(testUserId)
    }

    "POST /api/panels/:id/duplicate returns 404 (existence not leaked) when caller does not own the source panel" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._

      await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id) VALUES ('other-dash-7', 'Other Dashboard', 'other-user', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '00000000-0000-0000-0000-000000000098')"""))
      await(db.run(sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id) VALUES ('other-panel-3', 'other-dash-7', 'Other Panel', 'other-user', now(), now(), '{"background":"transparent","color":"inherit","transparency":0.0}', 'text', '00000000-0000-0000-0000-000000000098')"""))

      Post("/api/panels/other-panel-3/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse].message shouldBe "Panel not found"
      }
    }
  }
  // ── DataSource ACL tests (Task 7.3) ─────────────────────────────────────────

  "DataSource ownership enforcement" should {

    "GET /api/data-sources returns only sources owned by the authenticated user" in {
      cleanDb()
      import com.helio.domain.model._
      import java.util.UUID

      // testUser creates a source via the API
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`,
        """{"name":"My Source","type":"static","columns":[{"name":"id","type":"integer"}],"rows":[]}"""
      )) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }

      // Insert a source owned by another user directly
      val otherId = UUID.randomUUID().toString
      val now = Instant.now()
      await(dataSourceRepo.insert(DatasetSource(
        id        = DataSourceId(otherId),
        name      = "Other Source",
        ownerId   = UserId(otherUserId),
        createdAt = now,
        updatedAt = now
      ), otherUser))

      Get("/api/data-sources") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[PagedResult[DataSourceResponse]].items
        items.map(_.name) should contain ("My Source")
        items.map(_.name) should not contain "Other Source"
      }
    }

    "DELETE /api/data-sources/:id returns 404 when caller does not own the source (HEL-265 CS3)" in {
      cleanDb()
      import com.helio.domain._
      import java.util.UUID

      var sourceId = ""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`,
        """{"name":"Protected Source","type":"static","columns":[{"name":"x","type":"string"}],"rows":[]}"""
      )) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      // otherUser tries to delete it — returns 404, not 403 (existence is not leaked)
      Delete(s"/api/data-sources/$sourceId") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET /api/data-sources/:id/preview returns 404 when caller does not own the source (HEL-265 CS3)" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`,
        """{"name":"Private Source","type":"static","columns":[{"name":"x","type":"string"}],"rows":[["hello"]]}"""
      )) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }
}
