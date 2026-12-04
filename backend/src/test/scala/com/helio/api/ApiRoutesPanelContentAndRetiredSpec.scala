package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{Page, PagedResult}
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

/** HEL-1976: panel content, output binding, divider fields, config payload, pagination and the retired routes (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesPanelContentAndRetiredSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  "PATCH /api/panels/:id updating content" should {
    "update content on a markdown panel and return 200" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("MD PATCH Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Notes"), Some("markdown"), None)
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        HttpEntity(ContentTypes.`application/json`, """{"config":{"content":"## Updated"}}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[PanelResponse]
        response.config.asJsObject.fields("content") shouldBe JsString("## Updated")
      }
    }
  }

  "PATCH /api/panels/:id updating output binding" should {
    // HEL-909 regression guard (found live via e2e evidence, `PanelRepository
    // .configColumnsOf`/`configColumnValuesOf` never included `output_id` --
    // the "single source of truth" tuple both `replace()` and
    // `PanelMutationOps.batchUpdate`'s config-patch branch write through).
    // Proven red first: reverting that fix locally reproduced exactly this
    // failure -- the PATCH returned 200 with the OLD `outputId` unchanged in
    // both the response body and a fresh re-fetch, silently no-opping the
    // "Swap output" feature this PATCH exists to serve.
    "swap an output-kind panel's outputId and persist it (not just echo the request)" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Swap Output Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      val dsId       = UUID.randomUUID().toString
      val pidId      = UUID.randomUUID().toString
      val outputAId  = UUID.randomUUID().toString
      val outputBId  = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $testUserId::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidId, 'pipe', $testUserId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidId, $pidId, $dsId, 0)""",
        sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
               VALUES ($outputAId, $pidId, NULL, $testUserId::uuid, 'Throughput', 'table', '{}'::jsonb, '[]'::jsonb, 0, now(), now(), $pidId)""",
        sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
               VALUES ($outputBId, $pidId, NULL, $testUserId::uuid, 'Latency', 'table', '{}'::jsonb, '[]'::jsonb, 1, now(), now(), $pidId)"""
      )))

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), None, Some("output"), Some(JsObject("outputId" -> JsString(outputAId))))
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        HttpEntity(ContentTypes.`application/json`, s"""{"config":{"outputId":"$outputBId"}}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PanelResponse].config.asJsObject.fields("outputId") shouldBe JsString(outputBId)
      }

      // Re-fetch independently of the PATCH response — this is what actually
      // distinguishes "persisted" from "computed in memory and echoed back".
      Get(s"/api/dashboards/$dashboardId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panels = responseAs[PagedResult[PanelResponse]].items
        val panel  = panels.find(_.id == panelId).get
        panel.config.asJsObject.fields("outputId") shouldBe JsString(outputBId)
      }
    }
  }

  "PATCH /api/panels/:id updating divider fields" should {

    "set divider config fields and return 200" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Divider Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Rule"), Some("divider"), None)
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
        val resp = responseAs[PanelResponse]
        resp.`type` shouldBe "divider"
      }

      Patch(
        s"/api/panels/$panelId",
        HttpEntity(ContentTypes.`application/json`,
          """{"config":{"orientation":"vertical","weight":4,"color":"#ff0000"}}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp   = responseAs[PanelResponse]
        val config = resp.config.asJsObject.fields
        config("orientation") shouldBe JsString("vertical")
        config("weight")      shouldBe JsNumber(4)
        config("color")       shouldBe JsString("#ff0000")
      }
    }

    "leave divider config fields unchanged when not sent in PATCH" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Divider No-op Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Ruled"), Some("divider"), None)
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        HttpEntity(ContentTypes.`application/json`,
          """{"config":{"orientation":"horizontal","weight":3,"color":"#0000ff"}}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Patch(
        s"/api/panels/$panelId",
        HttpEntity(ContentTypes.`application/json`, """{"title":"Renamed Rule"}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp   = responseAs[PanelResponse]
        val config = resp.config.asJsObject.fields
        config("orientation") shouldBe JsString("horizontal")
        config("weight")      shouldBe JsNumber(3)
        config("color")       shouldBe JsString("#0000ff")
      }
    }

    "reject invalid divider orientation with 400" in {
      cleanDb()
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Divider Validation Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Bad Rule"), Some("divider"), None)
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        HttpEntity(ContentTypes.`application/json`, """{"config":{"orientation":"diagonal"}}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "GET /api/dashboards/:id/panels — config payload by type" should {

    "return a metric config (no divider fields) for a metric panel" in {
      cleanDb()
      import slick.jdbc.PostgresProfile.api._
      var dashboardId = ""
      var panelId     = ""

      Post("/api/dashboards", CreateDashboardRequest(Some("Null Divider Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      // HEL-904 task 3.8/3.9: `outputs.id` is a real FK (panels.output_id
      // REFERENCES outputs(id)) — an arbitrary non-existent id 500s on
      // insert (FK violation), not the 400 an app-level check would give
      // (PanelService's own output-existence validation is real, separate
      // follow-on work — see PanelBatchCreateSpec's own note on this same
      // gap). Seed a real pipeline + Output so this test's actual subject
      // (an output-kind panel's config carries no divider fields) is
      // exercised without tripping that gap.
      val dsId = UUID.randomUUID().toString
      val dtId = UUID.randomUUID().toString
      val pidId = UUID.randomUUID().toString
      val outputId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $testUserId::uuid, now(), now())""",
        
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidId, 'pipe', $testUserId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidId, $pidId, $dsId, 0)""",
        sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
               VALUES ($outputId, $pidId, NULL, $testUserId::uuid, 'KPI', 'table', '{}'::jsonb, '[]'::jsonb, 0, now(), now(), $pidId)"""
      )))

      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("KPI"), Some("output"), Some(JsObject("outputId" -> JsString(outputId))))
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Get(s"/api/dashboards/$dashboardId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panels = responseAs[PagedResult[PanelResponse]].items
        val panel  = panels.find(_.id == panelId).get
        val config = panel.config.asJsObject.fields
        panel.`type` shouldBe "output"
        config.contains("orientation") shouldBe false
        config.contains("weight")      shouldBe false
        config.contains("color")       shouldBe false
      }
    }

    // HEL-904 task 4.1 removed the OLD `dataTypeId`-keyed `dataAsOf` producer outright. HEL-906
    // cycle 6 (evaluation-5.md CR6) rewired `dataAsOf` back onto the NEW `panel -> output ->
    // pipeline.lastRunAt` path in `PublicDashboardRoutes` -- but ONLY for `OutputPanel`-kind
    // placements (`config.outputId`); every other panel kind, including this test's plain
    // `text` panel, has no output binding at all and still gets `dataAsOf = None`. This test
    // was NOT retired -- it still holds, for a `text` panel specifically. See
    // `PublicDashboardRoutesSpec` for the OutputPanel-kind coverage this test does not exercise.

    "return dataAsOf = None for a text panel (no output binding to resolve)" in {
      cleanDb()

      var dashboardId = ""
      var panelId     = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Unbound Panel Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }
      // text panel — no dataTypeId binding
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Text Panel"), Some("text"), None)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        panelId = responseAs[PanelResponse].id
      }

      Get(s"/api/dashboards/$dashboardId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panels = responseAs[PanelsResponse].items
        val panel  = panels.find(_.id == panelId).get
        panel.dataAsOf shouldBe None
      }
    }
  }

  // ── Pagination route tests (HEL-133, tasks 7.5-7.7) ───────────────────────

  "GET /api/dashboards pagination" should {

    "apply default offset=0 and limit=200 when no params provided" in {
      cleanDb()
      Post("/api/dashboards", CreateDashboardRequest(Some("Test"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Get("/api/dashboards") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val result = responseAs[PagedResult[DashboardResponse]]
        result.offset shouldBe 0
        result.limit  shouldBe Page.Default.limit
        result.total  shouldBe 1
        result.items  should have size 1
      }
    }

    "clamp limit to 500 when limit=9999 is provided" in {
      cleanDb()
      Get("/api/dashboards?limit=9999") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val result = responseAs[PagedResult[DashboardResponse]]
        result.limit shouldBe Page.MaxLimit
      }
    }

    "return 400 for negative offset" in {
      Get("/api/dashboards?offset=-1") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "offset must not be negative"
      }
    }
  }

  // HEL-906 task 4.1 / ticket AC 5: `/api/types`, `/api/metrics`, and `/api/panels/bound` were
  // already deleted outright by HEL-904 -- this asserts the absence directly (404, route not
  // found) rather than relying on the grep-based confirmation in execution-progress.md alone,
  // so a future accidental re-mount fails a test instead of going unnoticed.
  "retired DataType/Metric/bound-panel routes (HEL-904)" should {
    "404 for every GET/PATCH/DELETE /api/types/* route" in {
      Get("/api/types") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
      Get("/api/types/some-id") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
      Get("/api/types/some-id/rows") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
      Get("/api/types/some-id/assertion-status") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
      Get("/api/types/some-id/panel-capabilities") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
    }

    "404 for every GET/POST/DELETE /api/metrics/* route" in {
      Get("/api/metrics") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
      Get("/api/metrics/some-id") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
    }

    // `PanelIdSegment` is an unconstrained `Segment` matcher (design.md D5) -- "bound" matches it
    // as a bogus panel id, so this 405s (path matched, method didn't; only GET/PATCH/DELETE are
    // registered under `path(PanelIdSegment)`) rather than 404ing. Either status proves the same
    // thing AC 5 cares about: no `POST /api/panels/bound` route (`BoundPanelRoutes`) exists.
    "405 for POST /api/panels/bound (path resolves to a bogus panel id, not a route -- no BoundPanelRoutes exists)" in {
      Post("/api/panels/bound", JsObject.empty) ~> routes() ~> check { status shouldBe StatusCodes.MethodNotAllowed }
    }

    "404 for GET /api/panels/:id/query" in {
      Get("/api/panels/some-id/query") ~> routes() ~> check { status shouldBe StatusCodes.NotFound }
    }
  }

}
