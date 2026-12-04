package com.helio.api.routes.dashboards

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.panels.PanelRepository
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.nio.file.Files
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-1976: editor, viewer and public-viewer grants and the grantee-path query plans (same subjects as the original [[DashboardPanelAclSpec]]); shared setup in [[DashboardPanelAclSupport]]. */
class DashboardPanelAclGrantsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DashboardPanelAclSupport {

  "Editor grant on dashboard" should {
    "allow GET /api/dashboards/:id/panels" in {
      val dashId = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      grantRole(dashId, userBId, "editor")
      Get(s"/api/dashboards/$dashId/panels") ~> routesB() ~> check {
        status shouldBe StatusCodes.OK
      }
      removeGrant(dashId, userBId)
    }

    "allow PATCH /api/dashboards/:id (update layout)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "editor")
      val body = JsObject("name" -> JsString("Editor renamed"))
      Patch(s"/api/dashboards/$dashId", body) ~> routesB() ~> check {
        status shouldBe StatusCodes.OK
      }
      removeGrant(dashId, userBId)
    }

    "return 403 when editor (non-owner) attempts to delete (owner-only operation)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "editor")
      // Editor can SEE the resource (grantee), but cannot delete (owner-only) → 403
      Delete(s"/api/dashboards/$dashId") ~> routesB() ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      removeGrant(dashId, userBId)
    }

    "return 403 when editor (non-owner) attempts to duplicate (owner-only operation)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "editor")
      Post(s"/api/dashboards/$dashId/duplicate") ~> routesB() ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      removeGrant(dashId, userBId)
    }
  }

  // ── Viewer grant — can read, NOT mutate (403 not 404) ─────────────────────

  "Viewer grant on dashboard" should {
    "allow GET /api/dashboards/:id/panels (200 not 404/403)" in {
      val dashId = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      grantRole(dashId, userBId, "viewer")
      Get(s"/api/dashboards/$dashId/panels") ~> routesB() ~> check {
        status shouldBe StatusCodes.OK
      }
      removeGrant(dashId, userBId)
    }

    "return 403 on DELETE (viewer is a grantee — existence visible, mutation blocked)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "viewer")
      // findById(sharing-aware) returns Some (viewer can see) → not owner → 403
      Delete(s"/api/dashboards/$dashId") ~> routesB() ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      removeGrant(dashId, userBId)
    }

    "return 403 on PATCH (viewer can see but not mutate)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "viewer")
      val body = JsObject("name" -> JsString("viewer hijack"))
      Patch(s"/api/dashboards/$dashId", body) ~> routesB() ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      removeGrant(dashId, userBId)
    }
  }


  "Public-viewer grant" should {
    "allow anonymous GET /api/dashboards/:id/panels" in {
      val dashId = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      grantPublicViewer(dashId)
      Get(s"/api/dashboards/$dashId/panels") ~> anonRoutes() ~> check {
        status shouldBe StatusCodes.OK
      }
      removePublicGrant(dashId)
    }

    "return 404 when no public grant (anonymous user, private dashboard)" in {
      val dashId = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      Get(s"/api/dashboards/$dashId/panels") ~> anonRoutes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  // Asserts that the grantee-path SQL produced by the rewritten single-JOIN
  // queries uses an index scan on resource_permissions, not a sequential scan.
  // A "Seq Scan on resource_permissions" here would indicate a missing index
  // and should fail CI so the regression is caught immediately.

  "findAllByDashboardId grantee-path query plan" should {
    "use an index scan on resource_permissions (no seq scan)" in {
      import PostgresProfile.api._
      val dashId = seedDashboard(userAId)
      seedPanel(dashId, userAId) // panel must exist for a meaningful query plan
      grantRole(dashId, userBId, "editor")

      // The grantee-path subquery that the single-JOIN implementation generates.
      // We run EXPLAIN ANALYZE on the equivalent raw SQL so the planner can
      // evaluate it against actual statistics.
      val callerUuid = userBId
      val explainSql = sql"""
        EXPLAIN ANALYZE
        SELECT p.*
        FROM panels p
        WHERE p.dashboard_id = $dashId
          AND (
            EXISTS (
              SELECT 1 FROM dashboards d
              WHERE d.id = p.dashboard_id AND d.owner_id = $callerUuid::uuid
            )
            OR EXISTS (
              SELECT 1 FROM resource_permissions rp
              WHERE rp.resource_type = 'dashboard'
                AND rp.resource_id   = p.dashboard_id
                AND rp.grantee_id    = $callerUuid::uuid
            )
            OR EXISTS (
              SELECT 1 FROM resource_permissions rp2
              WHERE rp2.resource_type = 'dashboard'
                AND rp2.resource_id   = p.dashboard_id
                AND rp2.grantee_id    IS NULL
                AND rp2.role          = 'viewer'
            )
          )
        ORDER BY p.last_updated DESC
      """.as[String]

      val planLines = await(db.run(explainSql))
      val plan = planLines.mkString("\n")

      withClue(s"Query plan:\n$plan\n") {
        plan should (include("Index Scan") or include("Index Only Scan"))
        plan should not include "Seq Scan on resource_permissions"
      }

      removeGrant(dashId, userBId)
    }
  }

  "findById grantee-path query plan" should {
    "use an index scan on resource_permissions (no seq scan)" in {
      import PostgresProfile.api._
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      grantRole(dashId, userBId, "viewer")

      val callerUuid = userBId
      val explainSql = sql"""
        EXPLAIN ANALYZE
        SELECT p.*
        FROM panels p
        WHERE p.id = $panelId
          AND (
            EXISTS (
              SELECT 1 FROM dashboards d
              WHERE d.id = p.dashboard_id AND d.owner_id = $callerUuid::uuid
            )
            OR EXISTS (
              SELECT 1 FROM resource_permissions rp
              WHERE rp.resource_type = 'dashboard'
                AND rp.resource_id   = p.dashboard_id
                AND rp.grantee_id    = $callerUuid::uuid
            )
            OR EXISTS (
              SELECT 1 FROM resource_permissions rp2
              WHERE rp2.resource_type = 'dashboard'
                AND rp2.resource_id   = p.dashboard_id
                AND rp2.grantee_id    IS NULL
                AND rp2.role          = 'viewer'
            )
          )
      """.as[String]

      val planLines = await(db.run(explainSql))
      val plan = planLines.mkString("\n")

      withClue(s"Query plan:\n$plan\n") {
        plan should (include("Index Scan") or include("Index Only Scan"))
        plan should not include "Seq Scan on resource_permissions"
      }

      removeGrant(dashId, userBId)
    }
  }
}
