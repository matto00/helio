package com.helio.api

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.ContentSourceSupport
import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api.protocols.auth.{AuthResponse, LoginRequest, RegisterRequest}
import com.helio.api.protocols.dashboards.{CreateDashboardRequest, DashboardResponse, DuplicateDashboardResponse}
import com.helio.api.protocols.panels.{CreatePanelRequest, PanelResponse}
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest}
import com.helio.api.protocols.sources.{DataSourceResponse, StaticColumnPayload, StaticDataSourceRequest}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuditEvent, AuditEventId, AuditSource, DataSource, UserId}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.api.protocols.workspace.{TeardownRequest, TeardownResponse}
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.PdfFixtures
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import javax.imageio.ImageIO
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt

/** HEL-477 tasks.md 7.2-7.4/7.6 — integration coverage for audit
 *  instrumentation, exercised through the real route -> service -> audit
 *  repository chain (an embedded Postgres `AuditEventRepository`, not a
 *  stub), per the ticket's acceptance criteria ("integration tests using the
 *  route testkit + a real/embedded audit repo"). */
class AuditMutationInstrumentationSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with AuditMutationInstrumentationSupport {

  // HEL-904 task 4.1: `seedPipelineOutputDataType`/`seedMetric` removed
  // outright — both were already dead (no remaining caller after the
  // "proposal-apply rollback" test they fed was deleted), and DataTypes/
  // metrics no longer exist.

  "dashboard mutations" should {

    "write exactly one dashboard.create audit row on POST /api/dashboards" in {
      cleanDb()
      Post("/api/dashboards", CreateDashboardRequest(Some("Ops"))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val dashboardId = responseAs[DashboardResponse].id
        val rows        = eventuallyAuditRows(r => r.action == "dashboard.create" && r.resourceId.contains(dashboardId))
        rows should have size 1
        rows.head.actorUserId shouldBe Some(UserId(testUserId))
        rows.head.resourceType shouldBe "dashboard"
      }
    }

    "write exactly one dashboard.delete audit row, not one per cascaded panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId1     = ""
      var panelId2     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("ToDelete"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("P1"), Some("markdown"), Some(JsObject("content" -> JsString("x"))))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        panelId1 = responseAs[PanelResponse].id
      }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("P2"), Some("markdown"), Some(JsObject("content" -> JsString("y"))))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        panelId2 = responseAs[PanelResponse].id
      }

      Delete(s"/api/dashboards/$dashboardId") ~> routesFor() ~> check {
        status shouldBe StatusCodes.NoContent
        // HEL-471: audit_events is append-only and not truncated between
        // tests — scope every assertion to THIS test's own resource ids
        // rather than a global row count.
        eventuallyAuditRows(r => r.action == "dashboard.delete" && r.resourceId.contains(dashboardId)) should have size 1
        // The two panels' own panel.create rows exist (one each), but no
        // panel.delete row exists for either — the DB-level cascade is not
        // separately audited (design.md Decision 7).
        val allRows = allAuditRows()
        allRows.count(r => r.action == "panel.create" && (r.resourceId.contains(panelId1) || r.resourceId.contains(panelId2))) shouldBe 2
        allRows.count(r => r.action == "panel.delete" && (r.resourceId.contains(panelId1) || r.resourceId.contains(panelId2))) shouldBe 0
      }
    }

    "write exactly one dashboard.duplicate audit row, not one per copied panel" in {
      cleanDb()
      var dashboardId = ""
      var panelId      = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("ToDup"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("P1"), Some("markdown"), Some(JsObject("content" -> JsString("x"))))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }

      Post(s"/api/dashboards/$dashboardId/duplicate") ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val newDashboardId = responseAs[DuplicateDashboardResponse].dashboard.id
        eventuallyAuditRows(r => r.action == "dashboard.duplicate" && r.resourceId.contains(newDashboardId)) should have size 1
        // Only the one originally-created panel.create row exists for the
        // source panel — the duplicate's copied panel does NOT also emit
        // its own panel.create.
        allAuditRows().count(r => r.action == "panel.create" && r.resourceId.contains(panelId)) shouldBe 1
      }
    }
  }

  "panel mutations" should {

    "write exactly one panel.create audit row on POST /api/panels" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("PanelHost"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Notes"), Some("markdown"), Some(JsObject("content" -> JsString("# Hello"))))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val panelId = responseAs[PanelResponse].id
        val rows    = eventuallyAuditRows(r => r.action == "panel.create" && r.resourceId.contains(panelId))
        rows should have size 1
        rows.head.resourceType shouldBe "panel"
      }
    }

    "write exactly one panel.delete audit row on DELETE /api/panels/:id" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("PanelHost2"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Notes"), Some("markdown"), Some(JsObject("content" -> JsString("# Hello"))))
      ) ~> routesFor() ~> check {
        panelId = responseAs[PanelResponse].id
      }
      Delete(s"/api/panels/$panelId") ~> routesFor() ~> check {
        status shouldBe StatusCodes.NoContent
        val rows = eventuallyAuditRows(r => r.action == "panel.delete" && r.resourceId.contains(panelId))
        rows should have size 1
      }
    }
  }

  "auth events" should {

    "write exactly one auth.register row on successful registration" in {
      cleanDb()
      Post("/api/auth/register", RegisterRequest("audit-reg@example.com", "password123", None)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val userId = responseAs[AuthResponse].user.id
        val rows   = eventuallyAuditRows(r => r.action == "auth.register" && r.actorUserId.contains(UserId(userId)))
        rows should have size 1
      }
    }

    "write exactly one auth.login row on successful login" in {
      cleanDb()
      var userId = ""
      Post("/api/auth/register", RegisterRequest("audit-login@example.com", "password123", None)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        userId = responseAs[AuthResponse].user.id
      }
      Post("/api/auth/login", LoginRequest("audit-login@example.com", "password123")) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        eventuallyAuditRows(r => r.action == "auth.login" && r.actorUserId.contains(UserId(userId))) should have size 1
      }
    }

    "write an auth.login.failed row with no plaintext password/secret in metadata, and no actor" in {
      cleanDb()
      val identifier = "audit-badpw@example.com"
      var userId = ""
      Post("/api/auth/register", RegisterRequest(identifier, "correctpass123", None)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        userId = responseAs[AuthResponse].user.id
      }
      Post("/api/auth/login", LoginRequest(identifier, "wrongpassword")) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Unauthorized
        // HEL-562 D17: the row is found by the account's id; it never holds the typed address.
        val rows = eventuallyAuditRows(r => r.action == "auth.login.failed" && r.metadata.compactPrint.contains(userId))
        rows should have size 1
        rows.head.actorUserId shouldBe None
        val metadataText = rows.head.metadata.compactPrint
        metadataText should not include identifier
        metadataText should not include "audit-badpw"
        metadataText should not include "wrongpassword"
        metadataText should not include "correctpass123"
      }
    }
  }

  "audit write failure isolation" should {

    "never fail the underlying mutation when the audit repository's append fails" in {
      cleanDb()
      // A failing/stubbed audit repo, wired the same way — proves the swallow
      // holds at the actual call site, not just inside AuditService's own spec.
      val failingAuditRepo = new AuditEventRepository(null)(typedSystem.executionContext) {
        override def append(event: AuditEvent.NewAuditEvent): Future[AuditEventId] =
          Future.failed(new RuntimeException("HEL-477 test: simulated audit append failure"))
      }
      val raw = new ApiRoutes(
        dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFileSystem, stubConnector,
        userRepo, stubSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(),
        auditEventRepo = failingAuditRepo,
        dbContext = dbContext
      ).routes
      val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
      val withAuth: Route = Directives.mapRequest { (req: HttpRequest) =>
        val withCookie = req.withHeaders(req.headers :+ Cookie(SessionCookies.Name -> testToken))
        withCookie.withHeaders(withCookie.headers :+ csrfHeader)
      } {
        raw
      }

      Post("/api/dashboards", CreateDashboardRequest(Some("StillWorks"))) ~> withAuth ~> check {
        status shouldBe StatusCodes.Created
        responseAs[DashboardResponse].name shouldBe "StillWorks"
      }
    }
  }

  "WorkspaceTeardownService audit instrumentation (HEL-838)" should {

    /** Creates a tagged static DataSource via the real route — the tag
     *  scopes what `POST /api/workspace/teardown` sees as its batch. */
    def createTaggedSource(name: String, tag: String): String = {
      var dataSourceId = ""
      Post(
        "/api/data-sources",
        StaticDataSourceRequest(name, "static", Vector(StaticColumnPayload("n", "number")), Vector(Vector(JsNumber(1))), Some(tag))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        dataSourceId = responseAs[DataSourceResponse].id
      }
      dataSourceId
    }

    "write exactly one workspace.teardown audit row on a committed teardown, with correct " +
      "resourceId, actor id, tokenId, source and deletion-count metadata (task 2.1, AC 1/2)" in {
      cleanDb()
      val tag           = s"teardown-committed-${UUID.randomUUID()}"
      val dataSourceId  = createTaggedSource("TeardownCommittedSource", tag)

      Post("/api/workspace/teardown", TeardownRequest(Some(tag), Some(false))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[TeardownResponse]
        resp.committed shouldBe true
        resp.blocked shouldBe false
        resp.sourcesDeleted shouldBe 1

        val rows = eventuallyAuditRows(r => r.action == "workspace.teardown" && r.resourceId.contains(tag))
        rows should have size 1
        val row = rows.head
        row.resourceType shouldBe "workspace"
        row.actorUserId shouldBe Some(testUser.id)
        row.actorTokenId shouldBe None
        AuditSource.asString(row.source) shouldBe "ui"
        row.metadata.asJsObject.fields("sourcesDeleted") shouldBe JsNumber(1)
        row.metadata.asJsObject.fields("pipelinesDeleted") shouldBe JsNumber(0)
      }
      // `dataSourceId` created above is deleted by the teardown itself — no
      // further use needed, referenced only to document the fixture's shape.
      dataSourceId should not be empty
    }

    "write exactly one workspace.teardown audit row for a committed teardown of a tag matching " +
      "zero resources, with all-zero deletion counts (task 2.1, spec scenario)" in {
      cleanDb()
      val tag = s"teardown-empty-${UUID.randomUUID()}"

      Post("/api/workspace/teardown", TeardownRequest(Some(tag), Some(false))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[TeardownResponse]
        resp.committed shouldBe true
        resp.sourcesDeleted shouldBe 0

        val rows = eventuallyAuditRows(r => r.action == "workspace.teardown" && r.resourceId.contains(tag))
        rows should have size 1
        val metadata = rows.head.metadata.asJsObject.fields
        metadata("sourcesDeleted") shouldBe JsNumber(0)
        metadata("pipelinesDeleted") shouldBe JsNumber(0)
      }
    }

    "write no workspace.teardown audit row for a dryRun teardown (task 2.2, negative-assertion " +
      "barrier per design.md Test plan)" in {
      cleanDb()
      val dryRunTag = s"teardown-dryrun-${UUID.randomUUID()}"
      createTaggedSource("TeardownDryRunSource", dryRunTag)

      Post("/api/workspace/teardown", TeardownRequest(Some(dryRunTag), Some(true))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[TeardownResponse].committed shouldBe false
      }

      // Barrier: issue a second, real committed teardown (an empty-match
      // tag) and wait for ITS row first — this proves the fire-and-forget
      // audit write path has drained before asserting the dry-run tag wrote
      // nothing (design.md "Test plan" — otherwise "no row yet" is
      // unfalsifiable).
      val barrierTag = s"teardown-barrier-${UUID.randomUUID()}"
      Post("/api/workspace/teardown", TeardownRequest(Some(barrierTag), Some(false))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[TeardownResponse].committed shouldBe true
      }
      eventuallyAuditRows(r => r.action == "workspace.teardown" && r.resourceId.contains(barrierTag)) should have size 1

      allAuditRows().count(r => r.action == "workspace.teardown" && r.resourceId.contains(dryRunTag)) shouldBe 0
    }

    "write no workspace.teardown audit row for a blocked teardown (task 2.3, negative-assertion " +
      "barrier per design.md Test plan)" in {
      cleanDb()
      val blockedTag  = s"teardown-blocked-${UUID.randomUUID()}"
      val srcId       = createTaggedSource("TeardownBlockedSource", blockedTag)
      // An untagged dependent pipeline over the tagged source blocks the
      // whole call (mirrors WorkspaceTeardownServiceSpec 6.4).
      Post("/api/pipelines", CreatePipelineRequest("TeardownBlockedPipeline", Vector(CreatePipelineRootRequest(Some(srcId))))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
      }

      Post("/api/workspace/teardown", TeardownRequest(Some(blockedTag), Some(false))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[TeardownResponse]
        resp.blocked shouldBe true
        resp.committed shouldBe false
      }

      val barrierTag = s"teardown-barrier-${UUID.randomUUID()}"
      Post("/api/workspace/teardown", TeardownRequest(Some(barrierTag), Some(false))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[TeardownResponse].committed shouldBe true
      }
      eventuallyAuditRows(r => r.action == "workspace.teardown" && r.resourceId.contains(barrierTag)) should have size 1

      allAuditRows().count(r => r.action == "workspace.teardown" && r.resourceId.contains(blockedTag)) shouldBe 0
    }
  }
}
