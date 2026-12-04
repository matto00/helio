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
import spray.json._
import java.nio.file.Files
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-265 CS4 — sharing-matrix ACL coverage for Dashboard + Panel endpoints.
 *
 *  Seeded scenario:
 *  - userA owns a dashboard with one panel
 *  - userB has no access by default
 *  - Specific tests grant userB an editor or viewer role on the dashboard
 *  - Anonymous callers hit PublicDashboardRoutes (no auth header)
 *
 *  403 vs 404 decision:
 *  - `GET /dashboards/:id/panels` uses AclDirective.authorizeResourceWithSharing:
 *    authenticated user with no grant → 404 (HEL-1002), same as anonymous with no public grant
 *  - Dashboard CRUD (delete/duplicate/update/export) goes through DashboardService:
 *    no-grant caller → 404 (no existence leak); grantee trying owner-only → 403
 *  - Viewer trying to mutate → 403 (resource visible, mutation blocked)
 *
 *  Holes closed:
 *  - /api/panels/:id/query: any authenticated user could query any panel (HEL-904 task 4.1: the
 *    route itself is now removed outright, so this returns 404 for everyone)
 *  - /api/dashboards/:id cross-user GET/PATCH/DELETE: leaks before service guard (now: 404)
 *  - POST /api/dashboards/:id/duplicate: cross-user 404
 */
class DashboardPanelAclSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DashboardPanelAclSupport {

  "DashboardRepository.findById(id, callerOpt)" should {
    "return Some for the owner" in {
      val dashId = seedDashboard(userAId)
      await(dashboardRepo.findById(DashboardId(dashId), Some(userA))) shouldBe defined
    }
    "return None for cross-user caller with no grant" in {
      val dashId = seedDashboard(userAId)
      await(dashboardRepo.findById(DashboardId(dashId), Some(userB))) shouldBe None
    }
    "return Some for a grantee (editor)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "editor")
      await(dashboardRepo.findById(DashboardId(dashId), Some(userB))) shouldBe defined
      removeGrant(dashId, userBId)
    }
    "return Some for a grantee (viewer)" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "viewer")
      await(dashboardRepo.findById(DashboardId(dashId), Some(userB))) shouldBe defined
      removeGrant(dashId, userBId)
    }
    "return Some for anonymous caller when public-viewer grant exists" in {
      val dashId = seedDashboard(userAId)
      grantPublicViewer(dashId)
      await(dashboardRepo.findById(DashboardId(dashId), None)) shouldBe defined
      removePublicGrant(dashId)
    }
    "return None for anonymous caller without public-viewer grant" in {
      val dashId = seedDashboard(userAId)
      await(dashboardRepo.findById(DashboardId(dashId), None)) shouldBe None
    }
  }

  "DashboardRepository.findByIdOwned" should {
    "return Some for the owner" in {
      val dashId = seedDashboard(userAId)
      await(dashboardRepo.findByIdOwned(DashboardId(dashId), userA)) shouldBe defined
    }
    "return None for cross-user caller even with a grant" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "editor")
      await(dashboardRepo.findByIdOwned(DashboardId(dashId), userB)) shouldBe None
      removeGrant(dashId, userBId)
    }
  }

  "DashboardRepository.findAllVisiblePaged" should {
    val big = Page(offset = 0, limit = 500)
    "include owned dashboards, marked owner" in {
      val dashId = seedDashboard(userAId)
      val visible = await(dashboardRepo.findAllVisiblePaged(userA.id, big)).items
      visible.map { case (d, role) => d.id.value -> role } should contain(dashId -> "owner")
    }
    "include granted dashboards for grantee, with the grant's role" in {
      val dashId = seedDashboard(userAId)
      grantRole(dashId, userBId, "viewer")
      val visible = await(dashboardRepo.findAllVisiblePaged(userB.id, big)).items
      visible.map { case (d, role) => d.id.value -> role } should contain(dashId -> "viewer")
      removeGrant(dashId, userBId)
    }
    "not include ungranted dashboards for non-owner" in {
      val dashId = seedDashboard(userAId)
      val visible = await(dashboardRepo.findAllVisiblePaged(userB.id, big)).items
      visible.map(_._1.id.value) should not contain dashId
    }
  }

  "PanelRepository.findById(id, callerOpt)" should {
    "return Some for the dashboard owner" in {
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      await(panelRepo.findById(PanelId(panelId), Some(userA))) shouldBe defined
    }
    "return None for cross-user caller with no grant" in {
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      await(panelRepo.findById(PanelId(panelId), Some(userB))) shouldBe None
    }
    "return Some for a grantee" in {
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      grantRole(dashId, userBId, "viewer")
      await(panelRepo.findById(PanelId(panelId), Some(userB))) shouldBe defined
      removeGrant(dashId, userBId)
    }
    "return Some for anonymous caller when public-viewer grant exists" in {
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      grantPublicViewer(dashId)
      await(panelRepo.findById(PanelId(panelId), None)) shouldBe defined
      removePublicGrant(dashId)
    }
    "return None for anonymous caller without public-viewer grant" in {
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      await(panelRepo.findById(PanelId(panelId), None)) shouldBe None
    }
  }

  "PanelRepository.findAllByDashboardId" should {
    "return panels for the owner" in {
      val dashId  = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      await(panelRepo.findAllByDashboardId(DashboardId(dashId), Some(userA), Page.Default)).items should not be empty
    }
    "return empty for cross-user caller with no grant" in {
      val dashId  = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      await(panelRepo.findAllByDashboardId(DashboardId(dashId), Some(userB), Page.Default)).items shouldBe empty
    }
    "return panels for a grantee" in {
      val dashId  = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      grantRole(dashId, userBId, "viewer")
      await(panelRepo.findAllByDashboardId(DashboardId(dashId), Some(userB), Page.Default)).items should not be empty
      removeGrant(dashId, userBId)
    }
    "return panels for anonymous caller when public grant exists" in {
      val dashId  = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      grantPublicViewer(dashId)
      await(panelRepo.findAllByDashboardId(DashboardId(dashId), None, Page.Default)).items should not be empty
      removePublicGrant(dashId)
    }
  }


  "GET /api/dashboards/:id/panels (owner)" should {
    "return 200 for the dashboard owner" in {
      val dashId = seedDashboard(userAId)
      seedPanel(dashId, userAId)
      Get(s"/api/dashboards/$dashId/panels") ~> routesA() ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  "DELETE /api/dashboards/:id (owner)" should {
    "return 204 for the owner" in {
      val dashId = seedDashboard(userAId)
      Delete(s"/api/dashboards/$dashId") ~> routesA() ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }
  }

  "PATCH /api/dashboards/:id (owner)" should {
    "return 200 for the owner" in {
      val dashId = seedDashboard(userAId)
      val body   = JsObject("name" -> JsString("Renamed by owner"))
      Patch(s"/api/dashboards/$dashId", body) ~> routesA() ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  "POST /api/dashboards/:id/duplicate (owner)" should {
    "return 201 for the owner" in {
      val dashId = seedDashboard(userAId)
      Post(s"/api/dashboards/$dashId/duplicate") ~> routesA() ~> check {
        status shouldBe StatusCodes.Created
      }
    }
  }

  // Note (HEL-1002): GET /dashboards/:id/panels goes through AclDirective.authorizeResourceWithSharing,
  // which now returns the same 404 as an absent dashboard for authenticated no-grant callers. The
  // dashboard CRUD paths (delete/duplicate/update/export) use DashboardService.findById(sharing-aware)
  // and also return 404 for no-grant callers.

  "GET /api/dashboards/:id/panels (cross-user, no grant)" should {
    "return 404 (HEL-1002: the directive no longer distinguishes a foreign dashboard from an absent one)" in {
      val dashId = seedDashboard(userAId)
      Get(s"/api/dashboards/$dashId/panels") ~> routesB() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "DELETE /api/dashboards/:id (cross-user, no grant)" should {
    "return 404 — no existence leak (was: leaks via findById then service-layer guard)" in {
      val dashId = seedDashboard(userAId)
      Delete(s"/api/dashboards/$dashId") ~> routesB() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "PATCH /api/dashboards/:id (cross-user, no grant)" should {
    "return 404 — no existence leak" in {
      val dashId = seedDashboard(userAId)
      val body   = JsObject("name" -> JsString("hijack"))
      Patch(s"/api/dashboards/$dashId", body) ~> routesB() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "POST /api/dashboards/:id/duplicate (cross-user, no grant)" should {
    "return 404 — no existence leak" in {
      val dashId = seedDashboard(userAId)
      Post(s"/api/dashboards/$dashId/duplicate") ~> routesB() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /api/dashboards/:id/export (cross-user, no grant)" should {
    "return 404 — no existence leak" in {
      val dashId = seedDashboard(userAId)
      Get(s"/api/dashboards/$dashId/export") ~> routesB() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /api/panels/:id/query" should {
    "return 404 -- the route itself was removed outright (HEL-904 task 4.1), not merely ACL-gated" in {
      val dashId  = seedDashboard(userAId)
      val panelId = seedPanel(dashId, userAId)
      Get(s"/api/panels/$panelId/query") ~> routesB() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }
}
