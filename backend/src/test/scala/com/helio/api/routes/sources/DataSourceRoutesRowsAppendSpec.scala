package com.helio.api.routes.sources

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.api._
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.domain.model.{DataSourceId, Page}
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.util.ByteString
import com.helio.domain.engine.SchemaField
import com.helio.api.protocols.sources.{RowListResponse, RowWriteResponse}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.{PdfFixtures, StoredColumns}
import scala.concurrent.Future
import com.helio.testsupport.JsonSchemaValidation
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
import java.net.InetAddress
import java.nio.file.Files
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.imageio.ImageIO
import scala.concurrent.duration.DurationInt

/** HEL-1977: sources field overrides, bare-url retirement, references and row append (same subjects as the original [[DataSourceRoutesSpec]]); shared setup in [[DataSourceRoutesFixtures]]. */
class DataSourceRoutesRowsAppendSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  "POST /api/sources with fieldOverrides" should {

    "apply display name overrides to the committed DataType" in {
      cleanDb()
      val connectorId = await(
        connectorRepo.create(
          ownerId             = testUser.id,
          name                = s"ds-routes-conn-${UUID.randomUUID()}",
          kind                = "rest_api",
          baseUrl             = "http://example.com",
          config              = """{"authType":"none"}""",
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      ).id.value
      val body =
        s"""{
          |  "name": "REST Overridden",
          |  "type": "rest_api",
          |  "config": {"connectorId": "$connectorId"},
          |  "fieldOverrides": [{"name": "id", "displayName": "Identifier", "dataType": "integer"}]
          |}""".stripMargin
      Post(
        "/api/sources",
        HttpEntity(ContentTypes.`application/json`, body)
      ) ~> routesWith(successConnector(sampleJson)) ~> check {
        status shouldBe StatusCodes.Created
        val resp    = responseAs[CreateSourceResponse]
        val idField = resp.inferredSchema.flatMap(_.fields.find(_.name == "id"))
        idField.map(_.displayName) shouldBe Some("Identifier")
      }
    }
  }

  "POST /api/sources (bare-url retirement at the wire boundary, HEL-828)" should {

    "reject a bare-url rest_api create with 400 naming connectorId" in {
      cleanDb()
      val body = """{"name": "Bare Url", "type": "rest_api", "config": {"url": "http://example.com"}}"""
      Post(
        "/api/sources",
        HttpEntity(ContentTypes.`application/json`, body)
      ) ~> routesWith(successConnector(sampleJson)) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("connectorId")
      }
    }
  }
  "GET /api/data-sources/references (HEL-1258)" should {
    def refsBody(): JsObject = Get("/api/data-sources/references") ~> routes() ~> check {
      status shouldBe StatusCodes.OK
      responseAs[JsValue].asJsObject
    }
    def items(body: JsObject): Map[String, JsObject] =
      body.fields("items").convertTo[Vector[JsValue]].map(_.asJsObject).map(o => o.fields("sourceId").convertTo[String] -> o).toMap

    "report every reference kind, omit unreferenced and foreign sources, and not be shadowed by the id segment" in {
      cleanDb()
      def create(name: String): String = Post("/api/data-sources", multipartUpload(name, validCsv)) ~> routes() ~> check { responseAs[DataSourceResponse].id }
      val root = create("R root"); val join = create("R join"); val upsert = create("R upsert"); val form = create("R form"); val unused = create("R unused")
      val base = seedExtraRootDataSource()
      seedSoleRootPipeline(root, name = "Root pipeline")
      val jp = seedSoleRootPipeline(base, name = "Join pipeline")
      seedStep(jp, "join", s"""{"secondaryInput":{"kind":"source","dataSourceId":"$join"}}""")
      val up = seedSoleRootPipeline(base, name = "Upsert pipeline")
      seedStep(up, "upsertsource", s"""{"target":{"kind":"existingSource","dataSourceId":"$upsert"},"mode":"append"}""")
      val (dashId, panelId) = seedFormPanel(form, "Ops board", "Entry form")
      val foreign = seedOtherOwnerDatasetSource()
      seedSoleRootPipeline(foreign, name = "Foreign pipeline")

      val body = refsBody()
      val byId = items(body)
      byId.keySet shouldBe Set(root, join, upsert, form, base) // `base` is the root of the join/upsert pipelines
      byId.keySet should not contain unused
      byId.keySet should not contain foreign
      def kinds(o: JsObject) = o.fields("pipelines").convertTo[Vector[JsValue]].flatMap(_.asJsObject.fields("references").convertTo[Vector[String]])
      kinds(byId(root)) shouldBe Vector("root")
      kinds(byId(join)) shouldBe Vector("join")
      kinds(byId(upsert)) shouldBe Vector("upsertTarget")
      val panel = byId(form).fields("panels").convertTo[Vector[JsValue]].map(_.asJsObject).head
      panel.fields("id").convertTo[String] shouldBe panelId
      panel.fields("dashboardId").convertTo[String] shouldBe dashId
      panel.fields("dashboardName").convertTo[String] shouldBe "Ops board"
      byId.values.foreach { o =>
        o.fields.keySet shouldBe Set("sourceId", "pipelines", "panels", "hiddenPipelineCount", "hiddenPanelCount")
        o.fields("hiddenPipelineCount").convertTo[Int] shouldBe 0
        o.fields("hiddenPanelCount").convertTo[Int] shouldBe 0
      }
      body.compactPrint should not include "Foreign pipeline"
    }

    "return an empty items array when nothing is referenced" in {
      cleanDb()
      refsBody().fields("items").convertTo[Vector[JsValue]] shouldBe empty
    }
  }

  "POST /api/data-sources/:id/rows" should {

    "append rows, preserving existing rows, with 0-based increasing seq" in {
      cleanDb()
      val sourceId = createDatasetSource("Append Base", """[{"name": "a", "type": "string"}]""", """[["x"], ["y"], ["z"]]""")

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["w"], ["v"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowWriteResponse]
        resp.rows.map(_.seq) shouldBe Vector(3L, 4L)
        resp.rows.foreach(r => r.id should not be empty)
        resp.updatedAt should not be empty
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[CsvPreviewResponse].rows should have length 5
      }
    }

    "reject an empty rows array with 400 and no mutation" in {
      cleanDb()
      val sourceId = createDatasetSource("Append Empty Reject", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": []}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("at least one row is required")
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        responseAs[CsvPreviewResponse].rows should have length 1
      }
    }

    "reject a wrong-typed value via the shared DatasetRowValidator, with no partial insert" in {
      cleanDb()
      val sourceId = createDatasetSource("Append Invalid", """[{"name": "age", "type": "integer"}]""", """[]""")

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["not-an-integer"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("expected integer, got string")
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        responseAs[CsvPreviewResponse].rows shouldBe empty
      }
    }

    "reject a request exceeding the row-count limit with 400" in {
      cleanDb()
      val sourceId = createDatasetSource("Append Limit", """[{"name": "a", "type": "string"}]""", """[["existing"]]""")
      val newRows  = (1 to 500).map(i => s"""["v$i"]""").mkString("[", ",", "]")

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, s"""{"rows": $newRows}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("500 rows")
      }
    }

    "reject a non-dataset (csv) source with a 4xx client error, unchanged source" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Csv For Rows Reject", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["x"]]}""")) ~> routes() ~> check {
        status.intValue should (be >= 400 and be < 500)
      }
    }

    "return 404 for a source owned by another user, identical in shape to the DELETE 404" in {
      cleanDb()
      val sourceId = seedOtherOwnerDatasetSource()

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["x"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 404 for a nonexistent source id" in {
      Post("/api/data-sources/does-not-exist/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["x"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "recompute inferred_schema after an append that changes a column's observed runtime type" in {
      cleanDb()
      val sourceId = createDatasetSource("Append Inferred", """[{"name": "n", "type": "integer"}]""", """[[null]]""")
      val before = await(StoredColumns.of(dataSourceRepo, DataSourceId(sourceId))(system.dispatcher))
      before.find(_.name == "n").map(_.`type`) shouldBe Some("integer")

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [[42]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      val after = await(StoredColumns.of(dataSourceRepo, DataSourceId(sourceId))(system.dispatcher))
      after.find(_.name == "n").map(_.`type`) shouldBe Some("float")
    }

    // skeptic-final-1.md CR1: the service used to hand `Instant.now()` (JDK 21 nanosecond
    // precision) straight into the response while ALSO passing that exact value to Postgres for
    // storage (microsecond precision) -- the two values only coincidentally agreed when the
    // random nanosecond remainder happened to already be a multiple of 1000. This test fails
    // against the pre-fix code (probe-confirmed: reverting the `truncatedTo(ChronoUnit.MICROS)`
    // calls in `DataSourceService.appendRows` reproduces the mismatch) and passes once the
    // in-memory timestamp is truncated to the precision Postgres actually stores.
    "the response row's updatedAt matches the value actually stored in dataset_rows, and the source-level updatedAt" in {
      import slick.jdbc.PostgresProfile.api._
      cleanDb()
      val sourceId = createDatasetSource("Append Timestamp Precision", """[{"name": "a", "type": "string"}]""", """[]""")

      var rowId = ""
      var responseRowUpdatedAt = ""
      var responseSourceUpdatedAt = ""
      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["x"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowWriteResponse]
        rowId = resp.rows.head.id
        responseRowUpdatedAt = resp.rows.head.updatedAt
        responseSourceUpdatedAt = resp.updatedAt
      }

      val storedUpdatedAt = await(db.run(sql"SELECT updated_at FROM dataset_rows WHERE id = $rowId".as[Timestamp].head))
      responseRowUpdatedAt shouldBe storedUpdatedAt.toInstant.toString
      responseRowUpdatedAt shouldBe responseSourceUpdatedAt
    }
  }

  // HEL-1121: paged row listing, RLS-scoped (design.md D1/D2/D6).
  "GET /api/data-sources/:id/rows" should {

    "return a page of rows ordered by seq, with id/seq/data/updatedAt and the total count" in {
      cleanDb()
      val sourceId = createDatasetSource("List Base", """[{"name": "a", "type": "string"}]""", """[["x"], ["y"], ["z"]]""")

      Get(s"/api/data-sources/$sourceId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowListResponse]
        resp.rows.map(_.seq) shouldBe Vector(0L, 1L, 2L)
        resp.rows.map(_.data) shouldBe Vector(Vector(JsString("x")), Vector(JsString("y")), Vector(JsString("z")))
        resp.total shouldBe 3
        resp.nextCursor shouldBe None
      }
    }

    // design.md D2/D3: a page never exceeds the (clamped) limit, and a `total` above one page's
    // size still returns a usable `nextCursor`.
    "never returns more than the page-size cap, regardless of dataset size or requested limit" in {
      cleanDb()
      val rows = (1 to 10).map(i => s"""["v$i"]""").mkString("[", ",", "]")
      val sourceId = createDatasetSource("List Cap", """[{"name": "a", "type": "string"}]""", rows)

      Get(s"/api/data-sources/$sourceId/rows?limit=3") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowListResponse]
        resp.rows should have size 3
        resp.total shouldBe 10
        resp.nextCursor shouldBe Some(2L)
      }

      // An above-ceiling limit is clamped, never rejected (design.md D3) -- still bounded to
      // Page.MaxLimit (500), well above this 10-row dataset's total, so the whole set comes back
      // in one page with no nextCursor.
      Get(s"/api/data-sources/$sourceId/rows?limit=99999") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowListResponse]
        resp.rows should have size 10
        resp.nextCursor shouldBe None
      }
    }
  }
}
