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
import com.helio.domain.model.DataSourceId
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.util.ByteString
import com.helio.domain.engine.SchemaField
import com.helio.api.protocols.sources.{DatasetSchemaResponse, DatasetSchemaUpdateResponse, RowResponse, RowWriteResponse, SchemaUpdateConflictResponse}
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

/** HEL-1977: schema PATCH, row replacement and the first row PATCH tests (same subjects as the original [[DataSourceRoutesSpec]]); shared setup in [[DataSourceRoutesFixtures]]. */
class DataSourceRoutesSchemaPatchSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  // HEL-1124: full-replacement declared-schema write route (design.md Decision 1/6). The
  // exhaustive per-edit-kind algorithm coverage lives in `DatasetSchemaMigrationSpec`
  // (DB-free) and `DataSourceRepositoryListRowsAndSchemaSpec` (persisted); these tests are the HTTP-wiring
  // smoke tests -- status codes, response shapes, and the ACL/kind checks this route composes.
  "PATCH /api/data-sources/:id/schema" should {

    "rename a field on a non-empty dataset, returning 200 with rowsMigrated: 0" in {
      cleanDb()
      val sourceId = createDatasetSource("Schema Update Rename", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Patch(
        s"/api/data-sources/$sourceId/schema",
        HttpEntity(ContentTypes.`application/json`, """{"fields": [{"name": "renamed", "previousName": "a", "type": "string"}]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[DatasetSchemaUpdateResponse]
        resp.fields.map(_.name) shouldBe Vector("renamed")
        resp.rowsMigrated shouldBe 0
      }

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        responseAs[DatasetSchemaResponse].fields.map(_.name) shouldBe Vector("renamed")
      }
    }

    "reject dropping a field with data, without confirmDrop, as a structured 409" in {
      cleanDb()
      val sourceId = createDatasetSource(
        "Schema Update Drop Reject",
        """[{"name": "a", "type": "string"}, {"name": "b", "type": "string"}]""",
        """[["x", "y"]]"""
      )

      Patch(
        s"/api/data-sources/$sourceId/schema",
        HttpEntity(ContentTypes.`application/json`, """{"fields": [{"name": "a", "type": "string"}]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
        val resp = responseAs[SchemaUpdateConflictResponse]
        resp.rejectedFields.map(_.name) should contain("b")
      }
    }

    "succeed dropping a field with data when confirmDrop: true is set" in {
      cleanDb()
      val sourceId = createDatasetSource(
        "Schema Update Drop Confirmed",
        """[{"name": "a", "type": "string"}, {"name": "b", "type": "string"}]""",
        """[["x", "y"]]"""
      )

      Patch(
        s"/api/data-sources/$sourceId/schema",
        HttpEntity(ContentTypes.`application/json`, """{"fields": [{"name": "a", "type": "string"}], "confirmDrop": true}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        responseAs[CsvPreviewResponse].rows shouldBe Vector(Vector("x"))
      }
    }

    "reject a malformed previousName with 400" in {
      cleanDb()
      val sourceId = createDatasetSource("Schema Update Bad Rename", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Patch(
        s"/api/data-sources/$sourceId/schema",
        HttpEntity(ContentTypes.`application/json`, """{"fields": [{"name": "b", "previousName": "does-not-exist", "type": "string"}]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "reject a non-dataset (csv) source with 400, not 500" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Csv For Schema Update Reject", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Patch(
        s"/api/data-sources/$sourceId/schema",
        HttpEntity(ContentTypes.`application/json`, """{"fields": [{"name": "a", "type": "string"}]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "return 404 for a source owned by another user" in {
      cleanDb()
      val sourceId = seedOtherOwnerDatasetSource()

      Patch(
        s"/api/data-sources/$sourceId/schema",
        HttpEntity(ContentTypes.`application/json`, """{"fields": [{"name": "a", "type": "string"}]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "does not modify the shipped GET response shape (regression)" in {
      cleanDb()
      val sourceId = createDatasetSource("Schema Update No GET Regression", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue].asJsObject.fields.keySet shouldBe Set("fields")
      }
    }
  }

  "PUT /api/data-sources/:id/rows" should {

    "swap the full row set atomically" in {
      cleanDb()
      val sourceId = createDatasetSource("Replace Base", """[{"name": "a", "type": "string"}]""", """[["1"], ["2"], ["3"], ["4"], ["5"]]""")

      Put(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["new1"], ["new2"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowWriteResponse]
        resp.rows.map(_.seq) shouldBe Vector(0L, 1L)
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        val preview = responseAs[CsvPreviewResponse]
        preview.rows should have length 2
        preview.rows shouldBe Vector(Vector("new1"), Vector("new2"))
      }
    }

    // skeptic-final-1.md CR1: same precision fix, PUT side -- see the identical POST test above.
    "the response row's updatedAt matches the value actually stored in dataset_rows, and the source-level updatedAt" in {
      import slick.jdbc.PostgresProfile.api._
      cleanDb()
      val sourceId = createDatasetSource("Replace Timestamp Precision", """[{"name": "a", "type": "string"}]""", """[["old"]]""")

      var rowId = ""
      var responseRowUpdatedAt = ""
      var responseSourceUpdatedAt = ""
      Put(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["new"]]}""")) ~> routes() ~> check {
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

    "accept an empty rows array and clear the source" in {
      cleanDb()
      val sourceId = createDatasetSource("Replace Empty", """[{"name": "a", "type": "string"}]""", """[["x"], ["y"]]""")

      Put(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": []}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[RowWriteResponse].rows shouldBe empty
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        responseAs[CsvPreviewResponse].rows shouldBe empty
      }
    }

    "reject a mid-batch invalid row, leaving the prior set byte-for-byte intact" in {
      cleanDb()
      val sourceId = createDatasetSource("Replace Invalid", """[{"name": "age", "type": "integer"}]""", """[[1], [2], [3], [4], [5]]""")

      Put(
        s"/api/data-sources/$sourceId/rows",
        HttpEntity(ContentTypes.`application/json`, """{"rows": [[10], [20], ["not-an-integer"]]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        val preview = responseAs[CsvPreviewResponse]
        preview.rows.map(_.head) shouldBe Vector("1", "2", "3", "4", "5")
      }
    }

    "reject a replacement exceeding the row-count limit, leaving the source unchanged" in {
      cleanDb()
      val sourceId = createDatasetSource("Replace Limit", """[{"name": "a", "type": "string"}]""", """[["x"]]""")
      val tooMany  = (1 to 501).map(i => s"""["v$i"]""").mkString("[", ",", "]")

      Put(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, s"""{"rows": $tooMany}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("500 rows")
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        responseAs[CsvPreviewResponse].rows should have length 1
      }
    }

    "reject a non-dataset (csv) source with a 4xx client error" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Csv For Put Reject", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Put(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["x"]]}""")) ~> routes() ~> check {
        status.intValue should (be >= 400 and be < 500)
      }
    }

    "return 404 for a source owned by another user, identical in shape to the DELETE 404" in {
      cleanDb()
      val sourceId = seedOtherOwnerDatasetSource()

      Put(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [["x"]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "PATCH /api/data-sources/:id/rows/:rowId" should {

    "accept a precondition-matching edit and return the updated row plus recomputed inferred_schema" in {
      cleanDb()
      val sourceId = createDatasetSource("Patch Base", """[{"name": "n", "type": "integer"}]""", """[[1]]""")
      val existingRowId = await(db.run({
        import slick.jdbc.PostgresProfile.api._
        sql"SELECT id FROM dataset_rows WHERE data_source_id = $sourceId AND seq = 0".as[String].head
      }))
      val existingUpdatedAt = await(db.run({
        import slick.jdbc.PostgresProfile.api._
        sql"SELECT updated_at FROM dataset_rows WHERE id = $existingRowId".as[Timestamp].head
      })).toInstant.toString

      Patch(
        s"/api/data-sources/$sourceId/rows/$existingRowId",
        HttpEntity(ContentTypes.`application/json`, s"""{"updatedAt": "$existingUpdatedAt", "data": [42]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowResponse]
        resp.row.id shouldBe existingRowId
        resp.row.data shouldBe Vector(JsNumber(42))
        resp.row.updatedAt should not be existingUpdatedAt
        resp.sourceUpdatedAt shouldBe resp.row.updatedAt
      }

      // PipelineRowJson.staticColumnRuntimeType maps EVERY JsNumber cell (integral or not) to
      // the runtime kind "float" -- there is no distinct runtime "integer" kind, matching the
      // identical assertion in the sibling append test above ("recompute inferred_schema after
      // an append that changes a column's observed runtime type").
      val after = await(dataSourceRepo.findByIdOwned(DataSourceId(sourceId), testUser)).get
      await(StoredColumns.of(dataSourceRepo, after.id)(system.dispatcher)).find(_.name == "n").map(_.`type`) shouldBe Some("float")
    }

    "reject a stale precondition with 409, row unchanged" in {
      cleanDb()
      val sourceId = createDatasetSource("Patch Stale", """[{"name": "a", "type": "string"}]""", """[["orig"]]""")
      val rowId = await(db.run({
        import slick.jdbc.PostgresProfile.api._
        sql"SELECT id FROM dataset_rows WHERE data_source_id = $sourceId".as[String].head
      }))

      Patch(
        s"/api/data-sources/$sourceId/rows/$rowId",
        HttpEntity(ContentTypes.`application/json`, """{"updatedAt": "2020-01-01T00:00:00Z", "data": ["changed"]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        responseAs[CsvPreviewResponse].rows shouldBe Vector(Vector("orig"))
      }
    }

    "reject an edit that fails schema validation before checking the precondition" in {
      cleanDb()
      val sourceId = createDatasetSource("Patch Invalid", """[{"name": "age", "type": "integer"}]""", """[[1]]""")
      val rowId = await(db.run({
        import slick.jdbc.PostgresProfile.api._
        sql"SELECT id FROM dataset_rows WHERE data_source_id = $sourceId".as[String].head
      }))

      Patch(
        s"/api/data-sources/$sourceId/rows/$rowId",
        HttpEntity(ContentTypes.`application/json`, """{"updatedAt": "2020-01-01T00:00:00Z", "data": ["not-an-integer"]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("expected integer, got string")
      }
    }
  }
}
