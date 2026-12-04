package com.helio.api

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.ContentSourceSupport
import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, RawHeader}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import com.helio.api.protocols.auth.{AuthResponse, LoginRequest, MfaRequiredResponse, MfaVerifyRequest, RegisterRequest}
import com.helio.api.protocols.dashboards.{CreateDashboardRequest, DashboardResponse, DashboardSnapshotPayload, DuplicateDashboardResponse, UpdateDashboardRequest}
import com.helio.api.protocols.panels.{CreatePanelBatchItem, CreatePanelRequest, CreatePanelsBatchRequest, CreatePanelsBatchResponse, PanelBatchItem, PanelResponse, UpdatePanelsBatchRequest}
import com.helio.api.protocols.proposals.{ProposalPanel, ReplaceDashboardContentsRequest}
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineStepRequest, PipelineStepResponse, PipelineSummaryResponse, ReorderPipelineStepsRequest}
import com.helio.api.protocols.sources.{DataSourceResponse, StaticColumnPayload, StaticDataSourceRequest}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{ApiTokenId, AuditSource, UserId}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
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
import scala.concurrent.duration.DurationInt

/** HEL-1976: MFA-gated login, batch and composite call sites, pipeline steps and PAT/session actor attribution (same subjects as the original [[AuditMutationInstrumentationSpec]]); shared setup in [[AuditMutationInstrumentationSupport]]. */
class AuditMutationInstrumentationBatchAndActorSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with AuditMutationInstrumentationSupport {

  "MFA-gated login (design.md Decision 6)" should {

    "write auth.login.challenged at the initial login, then auth.login (not a duplicate .challenged) on successful verify" in {
      cleanDb()
      var userId = ""
      var preMfaToken = ""
      Post("/api/auth/register", RegisterRequest("audit-mfa@example.com", "password123", None)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        userId       = responseAs[AuthResponse].user.id
        preMfaToken  = sessionCookieValue(response)
      }
      val secret = enableMfa(preMfaToken)

      var challengeToken = ""
      Post("/api/auth/login", LoginRequest("audit-mfa@example.com", "password123")) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[MfaRequiredResponse]
        resp.mfaRequired shouldBe true
        challengeToken = resp.challengeToken
      }
      val challengedRows = eventuallyAuditRows(r => r.action == "auth.login.challenged" && r.actorUserId.contains(UserId(userId)))
      challengedRows should have size 1
      // No auth.login row exists yet — a session has not been established.
      allAuditRows().count(r => r.action == "auth.login" && r.actorUserId.contains(UserId(userId))) shouldBe 0

      Post("/api/auth/mfa/verify", MfaVerifyRequest(challengeToken, totpCodeFor(secret))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
      }
      // The actual session-establishing event fires here, from MfaService.verifyLogin — not a
      // second auth.login.challenged.
      eventuallyAuditRows(r => r.action == "auth.login" && r.actorUserId.contains(UserId(userId))) should have size 1
      allAuditRows().count(r => r.action == "auth.login.challenged" && r.actorUserId.contains(UserId(userId))) shouldBe 1
    }

    "write auth.login.failed on an incorrect TOTP code at verify time" in {
      cleanDb()
      var userId = ""
      Post("/api/auth/register", RegisterRequest("audit-mfa-badcode@example.com", "password123", None)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        userId = responseAs[AuthResponse].user.id
      }
      var token = ""
      Post("/api/auth/login", LoginRequest("audit-mfa-badcode@example.com", "password123")) ~> routesFor() ~> check {
        token = sessionCookieValue(response)
      }
      enableMfa(token)

      var challengeToken = ""
      Post("/api/auth/login", LoginRequest("audit-mfa-badcode@example.com", "password123")) ~> routesFor() ~> check {
        challengeToken = responseAs[MfaRequiredResponse].challengeToken
      }

      Post("/api/auth/mfa/verify", MfaVerifyRequest(challengeToken, "000000")) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
      eventuallyAuditRows(r => r.action == "auth.login.failed" && r.metadata.compactPrint.contains(userId)) should have size 1
    }
  }

  "batch and composite call sites (design.md Decision 9)" should {

    "write exactly one panel.batch_create audit row per call, with the correct count in metadata" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("BatchCreateHost"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      val items = Vector(
        CreatePanelBatchItem(Some("A"), Some("markdown"), Some(JsObject("content" -> JsString("a"))), None),
        CreatePanelBatchItem(Some("B"), Some("markdown"), Some(JsObject("content" -> JsString("b"))), None),
        CreatePanelBatchItem(Some("C"), Some("markdown"), Some(JsObject("content" -> JsString("c"))), None)
      )
      Post("/api/panels/batch", CreatePanelsBatchRequest(Some(dashboardId), items)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val createdIds = responseAs[CreatePanelsBatchResponse].panels.map(_.id).toSet
        val rows       = eventuallyAuditRows(r => r.action == "panel.batch_create" && r.resourceId.contains(dashboardId))
        rows should have size 1
        rows.head.metadata.asJsObject.fields("count") shouldBe JsNumber(3)
        // No individual panel.create rows for the batch's own items.
        allAuditRows().count(r => r.action == "panel.create" && r.resourceId.exists(createdIds.contains)) shouldBe 0
      }
    }

    "write exactly one panel.batch_update audit row per call, with the correct count in metadata" in {
      cleanDb()
      var dashboardId = ""
      var panelId1     = ""
      var panelId2     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("BatchUpdateHost"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("P1"), Some("markdown"), Some(JsObject("content" -> JsString("x"))))
      ) ~> routesFor() ~> check { panelId1 = responseAs[PanelResponse].id }
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("P2"), Some("markdown"), Some(JsObject("content" -> JsString("y"))))
      ) ~> routesFor() ~> check { panelId2 = responseAs[PanelResponse].id }

      val items = Vector(
        PanelBatchItem(panelId1, Some("P1-updated"), None, None, None),
        PanelBatchItem(panelId2, Some("P2-updated"), None, None, None)
      )
      Post("/api/panels/updateBatch", UpdatePanelsBatchRequest(Vector("title"), items)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val rows = eventuallyAuditRows(r => r.action == "panel.batch_update" && r.resourceId.contains(dashboardId))
        rows should have size 1
        rows.head.metadata.asJsObject.fields("count") shouldBe JsNumber(2)
        // No individual panel.update rows for the batch's own items.
        allAuditRows().count(r => r.action == "panel.update") shouldBe 0
      }
    }

    "write exactly one dashboard.import audit row on POST /api/dashboards/import" in {
      cleanDb()
      val payload =
        s"""{"version":${DashboardSnapshotPayload.CurrentVersion},"dashboard":{"name":"Imported","appearance":{"background":"transparent","gridBackground":"transparent"},"layout":{"lg":[],"md":[],"sm":[],"xs":[]}},"panels":[]}"""
      Post(
        "/api/dashboards/import",
        HttpEntity(ContentTypes.`application/json`, payload)
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val dashboardId = responseAs[DuplicateDashboardResponse].dashboard.id
        eventuallyAuditRows(r => r.action == "dashboard.import" && r.resourceId.contains(dashboardId)) should have size 1
        allAuditRows().count(r => r.action == "dashboard.create" && r.resourceId.contains(dashboardId)) shouldBe 0
      }
    }

    "write exactly one dashboard.contents.replace audit row on PUT /api/dashboards/:id/contents" in {
      cleanDb()
      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("ReplaceHost"))) ~> routesFor() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      val panels = Vector(
        ProposalPanel("Note", "markdown", None, None, None, Some("hello"), None, None, None, None, None, None, None, None, None, None, None)
      )
      Put(s"/api/dashboards/$dashboardId/contents", ReplaceDashboardContentsRequest(panels)) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val rows = eventuallyAuditRows(r => r.action == "dashboard.contents.replace" && r.resourceId.contains(dashboardId))
        rows should have size 1
        rows.head.metadata.asJsObject.fields("panelCount") shouldBe JsNumber(1)
      }
    }
  }

  "pipeline step reorder and duplicate (skeptic-final-1 round 1)" should {

    "write exactly one pipeline.step.duplicate audit row on POST /api/pipeline-steps/:id/duplicate" in {
      cleanDb()
      var dataSourceId = ""
      Post(
        "/api/data-sources",
        StaticDataSourceRequest("DupStepSource", "static", Vector(StaticColumnPayload("n", "number")), Vector(Vector(JsNumber(1))))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        dataSourceId = responseAs[DataSourceResponse].id
      }
      var pipelineId = ""
      Post("/api/pipelines", CreatePipelineRequest("DupStepPipeline", Vector(CreatePipelineRootRequest(Some(dataSourceId))))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        pipelineId = responseAs[PipelineSummaryResponse].id
      }
      var stepId = ""
      Post(s"/api/pipelines/$pipelineId/steps", CreatePipelineStepRequest("limit", JsObject("count" -> JsNumber(10)))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      Post(s"/api/pipeline-steps/$stepId/duplicate") ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        val newStepId = responseAs[PipelineStepResponse].id
        val rows = eventuallyAuditRows(r => r.action == "pipeline.step.duplicate" && r.resourceId.contains(newStepId))
        rows should have size 1
        rows.head.resourceType shouldBe "pipeline_step"
        rows.head.metadata.asJsObject.fields("sourceStepId") shouldBe JsString(stepId)
      }
    }

    "write exactly one pipeline.step.reorder audit row (not one per step) on PUT /api/pipelines/:id/steps/order" in {
      cleanDb()
      var dataSourceId = ""
      Post(
        "/api/data-sources",
        StaticDataSourceRequest("ReorderStepSource", "static", Vector(StaticColumnPayload("n", "number")), Vector(Vector(JsNumber(1))))
      ) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        dataSourceId = responseAs[DataSourceResponse].id
      }
      var pipelineId = ""
      Post("/api/pipelines", CreatePipelineRequest("ReorderStepPipeline", Vector(CreatePipelineRootRequest(Some(dataSourceId))))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        pipelineId = responseAs[PipelineSummaryResponse].id
      }
      // HEL-908 (design.md decision 15, cycle 9): `PUT .../steps/order`'s
      // request-shape contract is now TRUNK-ONLY (exactly the pipeline's
      // current trunk ids). Two real `POST .../steps` calls with no
      // explicit `position` each extend the trunk (splices as the current
      // trunk-last step's sole child -- HEL-904 cycle-9), producing a
      // genuine 2-step trunk that IS a valid reorder request -- unlike the
      // pre-cycle-9 fixture, which seeded two flat ROOT siblings (only the
      // position-0 one is trunk; the other is a root-level tail, which the
      // new contract correctly 422s rather than reordering).
      var stepId1 = ""
      var stepId2 = ""
      Post(s"/api/pipelines/$pipelineId/steps", CreatePipelineStepRequest("limit", JsObject("count" -> JsNumber(10)))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        stepId1 = responseAs[PipelineStepResponse].id
      }
      Post(s"/api/pipelines/$pipelineId/steps", CreatePipelineStepRequest("limit", JsObject("count" -> JsNumber(20)))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.Created
        stepId2 = responseAs[PipelineStepResponse].id
      }

      Put(s"/api/pipelines/$pipelineId/steps/order", ReorderPipelineStepsRequest(Seq(stepId2, stepId1))) ~> routesFor() ~> check {
        status shouldBe StatusCodes.OK
        val rows = eventuallyAuditRows(r => r.action == "pipeline.step.reorder" && r.resourceId.contains(pipelineId))
        rows should have size 1
        rows.head.resourceType shouldBe "pipeline"
        rows.head.metadata.asJsObject.fields("stepIds") shouldBe JsArray(JsString(stepId2), JsString(stepId1))
      }
    }
  }

  "proposal-apply rollback (design.md Decision 10)" should {

    // HEL-904 task 3.9: `validateMetricBinding` is deleted outright — metrics
    // no longer exist — so this test's whole trigger mechanism (a panel
    // whose flat binding passes pre-validation but is rejected at ACTUAL
    // creation time via a metric's dataTypeId flipped to a companion type
    // AFTER the metric was created) has no surviving code path to exercise.
    // An "output"-kind panel's binding is now checked once, up front,
    // against a real Output (`ProposalPanelSupport.validateDataTypeBinding`'s
    // `OutputRepository` branch) — there is no equivalent
    // pre-validation-passes-but-actual-creation-rejects asymmetry for
    // Outputs today. Deleted rather than retargeted; the underlying
    // dashboard.create-without-dashboard.delete rollback behavior this test
    // guarded is still exercised by other rollback-shaped specs (e.g.
    // `DashboardApplyProposalSpec`'s own rollback-on-partial-failure
    // coverage) even though this specific audit-row assertion is gone.
  }

  "PAT/session actor attribution (HEL-483)" should {

    /** Mints a PAT for `testUser` through the real route, authenticated by
     *  `testToken`'s session cookie — returns (tokenId, rawToken). */
    def createPat(name: String): (String, String) = {
      val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
      Post("/api/tokens", HttpEntity(ContentTypes.`application/json`, s"""{"name":"$name"}"""))
        .withHeaders(Cookie(SessionCookies.Name -> testToken), csrfHeader) ~> rawRoutesFor() ~> check {
        status shouldBe StatusCodes.Created
        val fields = responseAs[String].parseJson.asJsObject.fields
        (fields("id").convertTo[String], fields("token").convertTo[String])
      }
    }

    def createDashboardViaSession(name: String): String = {
      val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
      Post("/api/dashboards", CreateDashboardRequest(Some(name)))
        .withHeaders(Cookie(SessionCookies.Name -> testToken), csrfHeader) ~> rawRoutesFor() ~> check {
        status shouldBe StatusCodes.Created
        responseAs[DashboardResponse].id
      }
    }

    "record a session-cookie dashboard update with source=ui and null actor_token_id" in {
      cleanDb()
      val dashboardId = createDashboardViaSession("SessionOwned")
      val csrfHeader   = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
      Patch(s"/api/dashboards/$dashboardId", UpdateDashboardRequest(Some("Renamed"), None, None))
        .withHeaders(Cookie(SessionCookies.Name -> testToken), csrfHeader) ~> rawRoutesFor() ~> check {
        status shouldBe StatusCodes.OK
        val rows = eventuallyAuditRows(r => r.action == "dashboard.update" && r.resourceId.contains(dashboardId))
        rows should have size 1
        AuditSource.asString(rows.head.source) shouldBe "ui"
        rows.head.actorTokenId shouldBe None
      }
    }

    "record the same dashboard update via a PAT bearer with source=pat and the resolving token's id" in {
      cleanDb()
      val dashboardId  = createDashboardViaSession("PatOwned")
      val (tokenId, raw) = createPat("pat-attribution-test")
      Patch(s"/api/dashboards/$dashboardId", UpdateDashboardRequest(Some("RenamedByPat"), None, None))
        .withHeaders(Authorization(OAuth2BearerToken(raw))) ~> rawRoutesFor() ~> check {
        status shouldBe StatusCodes.OK
        val rows = eventuallyAuditRows(r => r.action == "dashboard.update" && r.resourceId.contains(dashboardId))
        rows should have size 1
        AuditSource.asString(rows.head.source) shouldBe "pat"
        rows.head.actorTokenId shouldBe Some(ApiTokenId(tokenId))
      }
    }

    "leave a previously-recorded audit row's actor_token_id intact after the token is revoked" in {
      cleanDb()
      val dashboardId    = createDashboardViaSession("RevokeTarget")
      val (tokenId, raw) = createPat("revoke-me")
      Patch(s"/api/dashboards/$dashboardId", UpdateDashboardRequest(Some("RenamedBeforeRevoke"), None, None))
        .withHeaders(Authorization(OAuth2BearerToken(raw))) ~> rawRoutesFor() ~> check {
        status shouldBe StatusCodes.OK
      }
      val rowsBefore = eventuallyAuditRows(r => r.action == "dashboard.update" && r.resourceId.contains(dashboardId))
      rowsBefore should have size 1
      rowsBefore.head.actorTokenId shouldBe Some(ApiTokenId(tokenId))

      val csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
      Delete(s"/api/tokens/$tokenId")
        .withHeaders(Cookie(SessionCookies.Name -> testToken), csrfHeader) ~> rawRoutesFor() ~> check {
        status shouldBe StatusCodes.NoContent
      }

      val rowsAfter = allAuditRows().filter(r => r.action == "dashboard.update" && r.resourceId.contains(dashboardId))
      rowsAfter should have size 1
      rowsAfter.head.actorTokenId shouldBe Some(ApiTokenId(tokenId))
    }
  }
}
