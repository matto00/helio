package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.UserId
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.panels.ChartTypes
import com.helio.api.protocols.auth.RedeemInviteCodeRequest
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.StoredColumns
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

/** HEL-1976: data source listing, panel null-clears and the /api/sources routes (same subjects as the original [[ApiRoutesSpec]]); shared setup in [[ApiRoutesSupport]]. */
class ApiRoutesDataSourcesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  "ApiRoutes" should {

    // HEL-904 task 4.1: "bind a data type to a panel and return it in the
    // response" / "unbind a data type from a panel by setting typeId to
    // null" removed outright -- Text/Markdown's data-bound "Source mode"
    // no longer exists, so a panel can never carry a `dataTypeId` binding.

    // ── HEL-292: panel-level aggregation persistence (evaluation-1.md CR #1/#2) ──
    //
    // Cycle 1 computed `aggregation` correctly in memory (decode/patch/applyPatch)
    // but never wired it into PanelRowMapper/PanelRepository, so the very first
    // PATCH-then-reload silently dropped it. These tests PATCH the aggregation
    // spec and then re-read it via `GET /api/dashboards/:id/panels` — a fresh
    // `panelRepo.findAllByDashboardId` query, NOT the PATCH response — so a
    // regression that drops the DB round-trip (but keeps the in-memory patch
    // working) is actually caught.

    // HEL-904 task 3.10a: HEL-292 panel-level aggregation is retired outright
    // (design.md: "aggregation exists only as steps... an Output is
    // render-only") — the two persistence tests this comment used to guard
    // ("persist a metric panel's aggregation spec"/"persist a chart panel's
    // groupBy aggregation spec") are deleted: no surviving Panel kind's typed
    // config has an `aggregation` field to persist (a Divider's config
    // silently drops the unknown key on encode; "chart" is a retired
    // PanelType outright). The "clear ... via explicit null" test below only
    // asserts ABSENCE, so it's unaffected and stays.

    "clear a metric panel's aggregation spec via explicit null and have the clear survive a real repository re-read (HEL-292)" in {
      cleanDb()

      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Clear Aggregation Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      var panelId = ""
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Avg Metric"), Some("divider"), None)
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, None, None, config = Some(JsObject(
          "aggregation" -> JsObject("value" -> JsString("profit"), "agg" -> JsString("sum"))
        )))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, None, None, config = Some(JsObject("aggregation" -> JsNull)))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Get(s"/api/dashboards/$dashboardId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panels = responseAs[PanelsResponse].items
        val panel  = panels.find(_.id == panelId).get
        panel.config.asJsObject.fields.contains("aggregation") shouldBe false
      }
    }

    // HEL-904 task 3.6/4.1: `table`/`chart` are retired PanelType values (5-
    // value collapse) — the three HEL-255 table-display-config tests this
    // comment used to guard (density+columnOrder persistence, invalid-
    // density rejection, display-only-PATCH-leaves-binding-untouched) are
    // deleted outright, not rewritten: there is no Panel-level equivalent
    // (table density/columnOrder are now Output-owned display concerns).

    // HEL-904 task 3.6/4.1: `chart` is a retired PanelType value (5-value
    // collapse) — the four HEL-248 chartOptions persistence tests this
    // comment used to guard are deleted outright, not rewritten: chart
    // display options are now an Output-owned concern, not a Panel one.


    // ── HEL-293: metric literal label/unit persistence (Decision 5 whitelist
    // gotcha — guards against a repeat of the HEL-292 `aggregation` regression
    // where `PanelRepository.replace`'s explicit column tuple silently dropped
    // a config field on write). PATCH-then-reload via a fresh
    // `panelRepo.findAllByDashboardId` query, NOT the PATCH response. ──

    // HEL-904 task 3.10a: HEL-293 metric literal label/unit is retired along
    // with the Metric panel kind — "persist a metric panel's literal
    // label/unit" is deleted outright (no Panel kind's typed config has
    // `label`/`unit` fields to persist; a Divider's config silently drops
    // them on encode). The "clear ... via explicit null" test below only
    // asserts ABSENCE, so it's unaffected and stays.

    "clear a metric panel's literal label/unit via explicit null and have the clear survive a real repository re-read (HEL-293)" in {
      cleanDb()

      var dashboardId = ""
      Post("/api/dashboards", CreateDashboardRequest(Some("Clear Metric Literal Test"))) ~> routes() ~> check {
        dashboardId = responseAs[DashboardResponse].id
      }

      var panelId = ""
      Post(
        "/api/panels",
        CreatePanelRequest(Some(dashboardId), Some("Total"), Some("divider"), None)
      ) ~> routes() ~> check {
        panelId = responseAs[PanelResponse].id
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, None, None, config = Some(JsObject(
          "label" -> JsString("Total Revenue"),
          "unit"  -> JsString("USD")
        )))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Patch(
        s"/api/panels/$panelId",
        UpdatePanelRequest(None, None, None, config = Some(JsObject("label" -> JsNull, "unit" -> JsNull)))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Get(s"/api/dashboards/$dashboardId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val panels = responseAs[PanelsResponse].items
        val panel  = panels.find(_.id == panelId).get
        panel.config.asJsObject.fields.contains("label") shouldBe false
        panel.config.asJsObject.fields.contains("unit") shouldBe false
      }
    }

    // ── REST connector routes ──────────────────────────────────────────────────

    "POST /api/sources creates DataSource with inferredSchema on successful fetch" in {
      cleanDb()
      import spray.json._

      val connectorId = await(
        connectorRepo.create(
          ownerId             = testUser.id,
          name                = s"api-routes-conn-${UUID.randomUUID()}",
          kind                = "rest_api",
          baseUrl             = "http://example.com",
          config              = """{"authType":"none"}""",
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      ).id.value
      val responseJson = """[{"col1":"a","col2":1},{"col1":"b","col2":2}]""".parseJson
      Post(
        "/api/sources",
        CreateSourceRequest(
          name           = "My API",
          `type`         = "rest_api",
          config         = RestApiConfigPayload(connectorId = Some(connectorId), method = None),
          fieldOverrides = None
        )
      ) ~> routes(stubConnector(Right(responseJson))) ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[CreateSourceResponse]
        response.source.name shouldBe "My API"
        response.inferredSchema shouldBe defined
        response.inferredSchema.get.fields should have size 2
        response.fetchError shouldBe None
      }
    }

    "POST /api/sources creates DataSource with fetchError when fetch fails" in {
      cleanDb()
      val connectorId = await(
        connectorRepo.create(
          ownerId             = testUser.id,
          name                = s"api-routes-conn-${UUID.randomUUID()}",
          kind                = "rest_api",
          baseUrl             = "http://example.com",
          config              = """{"authType":"none"}""",
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      ).id.value
      Post(
        "/api/sources",
        CreateSourceRequest(
          name           = "Bad API",
          `type`         = "rest_api",
          config         = RestApiConfigPayload(connectorId = Some(connectorId), method = None),
          fieldOverrides = None
        )
      ) ~> routes(stubConnector(Left("HTTP 500: Internal Server Error"))) ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[CreateSourceResponse]
        response.inferredSchema shouldBe None
        response.fetchError shouldBe Some("HTTP 500: Internal Server Error")
      }
    }

    "POST /api/sources rejects a bare-url rest_api config with 400 naming connectorId" in {
      cleanDb()
      import spray.json._

      val responseJson = """[{"col1":"a","col2":1}]""".parseJson
      Post(
        "/api/sources",
        CreateSourceRequest(
          name           = "Bare Url API",
          `type`         = "rest_api",
          config         = RestApiConfigPayload(url = Some("http://example.com"), method = None, auth = None, headers = None),
          fieldOverrides = None
        )
      ) ~> routes(stubConnector(Right(responseJson))) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("connectorId")
      }
    }

    "POST /api/sources/:id/refresh updates the source's inferredSchema" in {
      cleanDb()
      import com.helio.domain.model._
      import java.util.UUID
      import spray.json._

      val now = Instant.now()
      val source = RestSource(
        id        = DataSourceId(UUID.randomUUID().toString),
        name      = "Refresh Source",
        ownerId   = UserId(testUserId),
        createdAt = now,
        updatedAt = now,
        config    = RestApiConfig(connectorId = "conn-1", endpoint = "http://example.com", method = "GET")
      )
      await(dataSourceRepo.insert(source, testUser))

      // HEL-904: `SourceService.refresh` re-writes `inferredSchema` directly on the source —
      // no companion DataType, no version to increment.
      val newJson = """[{"new_col":"x"}]""".parseJson
      Post(s"/api/sources/${source.id.value}/refresh") ~> routes(stubConnector(Right(newJson))) ~> check {
        status shouldBe StatusCodes.OK
        val response = responseAs[DataSourceResponse]
        response.id shouldBe source.id.value
      }
      await(StoredColumns.of(dataSourceRepo, source.id)(system.dispatcher)).map(_.name) shouldBe Vector("new_col")
    }

    "POST /api/sources/:id/refresh returns 404 for unknown source" in {
      Post("/api/sources/does-not-exist/refresh") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("DataSource not found")
      }
    }

    "GET /api/sources/:id/preview returns up to 10 rows" in {
      cleanDb()
      import com.helio.domain.model._
      import java.util.UUID
      import spray.json._

      val now = Instant.now()
      val source = RestSource(
        id        = DataSourceId(UUID.randomUUID().toString),
        name      = "Preview Source",
        ownerId   = UserId(testUserId),
        createdAt = now,
        updatedAt = now,
        config    = RestApiConfig(connectorId = "conn-1", endpoint = "http://example.com", method = "GET")
      )
      await(dataSourceRepo.insert(source, testUser))

      val bigArray = JsArray((1 to 15).map(i => JsObject("n" -> JsNumber(i))).toVector)
      Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(Right(bigArray))) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PreviewSourceResponse].rows should have size 10
      }
    }

    "GET /api/sources/:id/preview returns 404 for unknown source" in {
      Get("/api/sources/does-not-exist/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse] shouldBe ErrorResponse("DataSource not found")
      }
    }
  }
}
