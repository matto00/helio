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
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.util.ByteString
import com.helio.domain.engine.SchemaField
import com.helio.api.protocols.sources.{DatasetSchemaResponse, FieldAggregateResponse, RowListResponse}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.PdfFixtures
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

/** HEL-1977: rows listing, declared schema and aggregate (same subjects as the original [[DataSourceRoutesSpec]]); shared setup in [[DataSourceRoutesFixtures]]. */
class DataSourceRoutesRowsSchemaSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  "GET /api/data-sources/:id/rows" should {

    // design.md D2 cursor-boundary + CR1 (cursor=0 valid).
    "paging via nextCursor retrieves the remainder, and a page ending exactly at the cap with no further rows omits nextCursor" in {
      cleanDb()
      val sourceId = createDatasetSource("List Cursor Boundary", """[{"name": "a", "type": "string"}]""", """[["a"], ["b"], ["c"]]""")

      var firstCursor: Option[Long] = None
      Get(s"/api/data-sources/$sourceId/rows?limit=1") ~> routes() ~> check {
        val resp = responseAs[RowListResponse]
        resp.rows.map(_.seq) shouldBe Vector(0L)
        resp.nextCursor shouldBe Some(0L)
        firstCursor = resp.nextCursor
      }

      // cursor=0 is a valid cursor value (design.md D2 CR1), never a 400.
      Get(s"/api/data-sources/$sourceId/rows?cursor=${firstCursor.get}&limit=1") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RowListResponse]
        resp.rows.map(_.seq) shouldBe Vector(1L)
        resp.nextCursor shouldBe Some(1L)
      }

      // Last page: exactly `limit` rows returned, no further rows exist -- nextCursor absent.
      Get(s"/api/data-sources/$sourceId/rows?cursor=1&limit=1") ~> routes() ~> check {
        val resp = responseAs[RowListResponse]
        resp.rows.map(_.seq) shouldBe Vector(2L)
        resp.nextCursor shouldBe None
      }
    }

    // AC #5 / task 4.8: assert via raw JSON parsing that `nextCursor` is genuinely ABSENT (key
    // not present), not present with a `null` value -- deserializing to a case class would mask
    // a `null`-emission bug, since both `null` and absent parse back to `None`.
    "omits the nextCursor key entirely from the raw JSON body at the end of the row set (never emits null)" in {
      cleanDb()
      val sourceId = createDatasetSource("List Absent Cursor", """[{"name": "a", "type": "string"}]""", """[["only"]]""")

      Get(s"/api/data-sources/$sourceId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val json = responseAs[JsValue].asJsObject
        json.fields.contains("nextCursor") shouldBe false
      }
    }

    "malformed cursor or limit is rejected with 400 before any DB call" in {
      cleanDb()
      val sourceId = createDatasetSource("List Malformed", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Get(s"/api/data-sources/$sourceId/rows?cursor=not-a-number") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get(s"/api/data-sources/$sourceId/rows?cursor=-1") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get(s"/api/data-sources/$sourceId/rows?limit=0") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get(s"/api/data-sources/$sourceId/rows?limit=-5") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get(s"/api/data-sources/$sourceId/rows?limit=not-a-number") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "reject a non-dataset (csv) source with 400, not 500" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Csv For List Reject", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "return 404 for a source owned by another user, identical in shape to the sibling row routes' 404" in {
      cleanDb()
      val sourceId = seedOtherOwnerDatasetSource()

      Get(s"/api/data-sources/$sourceId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 404 for a nonexistent source id" in {
      Get("/api/data-sources/does-not-exist/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // AC #3 / task 4.5 (MUST): GET a row, take its `updatedAt` EXACTLY as returned in the JSON
    // response body, then PATCH using that exact string value -- must succeed, not 409.
    "a row's updatedAt as returned by this endpoint round-trips into a successful PATCH precondition" in {
      cleanDb()
      val sourceId = createDatasetSource("List Round Trip", """[{"name": "n", "type": "integer"}]""", """[[1]]""")

      var rowId = ""
      var updatedAtFromGet = ""
      Get(s"/api/data-sources/$sourceId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val row = responseAs[RowListResponse].rows.head
        rowId = row.id
        updatedAtFromGet = row.updatedAt
      }

      Patch(
        s"/api/data-sources/$sourceId/rows/$rowId",
        HttpEntity(ContentTypes.`application/json`, s"""{"updatedAt": "$updatedAtFromGet", "data": [2]}""")
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  // HEL-1122: additive declared-schema route (design.md Decision 1).
  "GET /api/data-sources/:id/schema" should {

    "return the declared field list for a dataset-kind source" in {
      cleanDb()
      val sourceId = createDatasetSource(
        "Schema Base",
        """[{"name": "a", "type": "string", "required": true}, {"name": "b", "type": "integer"}]""",
        """[["x", 1]]"""
      )

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[DatasetSchemaResponse]
        resp.fields.map(_.name) shouldBe Vector("a", "b")
        resp.fields.map(_.`type`) shouldBe Vector("string", "integer")
        resp.fields.map(_.required) shouldBe Vector(true, false)
      }
    }

    "always writes `required` even when false (never omitted behind an Option)" in {
      cleanDb()
      val sourceId = createDatasetSource("Schema Required False", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val raw = responseAs[JsValue].asJsObject.fields("fields").asInstanceOf[JsArray].elements.head.asJsObject
        raw.fields.keySet should contain("required")
        raw.fields("required") shouldBe JsBoolean(false)
      }
    }

    "omits `default` entirely from the wire body when the field has no declared default (never emits null)" in {
      cleanDb()
      val sourceId = createDatasetSource("Schema No Default", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val raw = responseAs[JsValue].asJsObject.fields("fields").asInstanceOf[JsArray].elements.head.asJsObject
        raw.fields.keySet should not contain "default"
      }
    }

    "round-trips a declared default value" in {
      cleanDb()
      val sourceId = createDatasetSource(
        "Schema Default",
        """[{"name": "a", "type": "string", "default": "fallback"}]""",
        """[["x"]]"""
      )

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[DatasetSchemaResponse].fields.head.default shouldBe Some(JsString("fallback"))
      }
    }

    "reject a non-dataset (csv) source with 400, not 500" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Csv For Schema Reject", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("csv")
      }
    }

    "return 404 for a source owned by another user" in {
      cleanDb()
      val sourceId = seedOtherOwnerDatasetSource()

      Get(s"/api/data-sources/$sourceId/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 404 for a nonexistent source id" in {
      Get("/api/data-sources/does-not-exist/schema") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "does not add a new field to the existing StaticSourceResponse shape on GET /api/data-sources (regression)" in {
      cleanDb()
      val sourceId = createDatasetSource("Schema Regression Base", """[{"name": "a", "type": "string"}]""", """[["x"]]""")

      Get("/api/data-sources") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsValue].asJsObject.fields("items").asInstanceOf[JsArray].elements
        val raw = items.map(_.asJsObject).find(_.fields("id") == JsString(sourceId)).getOrElse(fail("source not found in list"))
        raw.fields.keySet shouldBe Set("id", "name", "createdAt", "updatedAt", "inferredSchema", "type")
      }
    }
  }

  // HEL-1095 design.md D2/D3/D4, `dataset-field-aggregate` spec.md: the reconciliation read
  // FormPanelView's compact counter fetches after a successful submit. Task 1.3 (route wiring)
  // + task 3.6 (ACL: non-owner 404, non-dataset 400, undeclared/non-numeric field 400) -- same
  // per-rejection-branch style as the sibling `GET .../schema` suite above.
  "GET /api/data-sources/:id/rows/aggregate" should {

    "returns {field, op, value} summing the field's delta across every stored row" in {
      cleanDb()
      val sourceId = createDatasetSource(
        "Aggregate Base",
        """[{"name": "label", "type": "string"}, {"name": "delta", "type": "integer"}]""",
        """[["a", 1], ["b", 2], ["c", 3]]"""
      )

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=delta&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[FieldAggregateResponse]
        resp.field shouldBe "delta"
        resp.op shouldBe "sum"
        resp.value shouldBe BigDecimal(6)
      }
    }

    "reflects a row appended by a different request before the aggregate is read" in {
      cleanDb()
      val sourceId = createDatasetSource("Aggregate Live", """[{"name": "delta", "type": "integer"}]""", """[[1]]""")

      Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, """{"rows": [[4]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=delta&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[FieldAggregateResponse].value shouldBe BigDecimal(5)
      }
    }

    "rejects an unsupported op with 400 and computes no aggregate" in {
      cleanDb()
      val sourceId = createDatasetSource("Aggregate Bad Op", """[{"name": "delta", "type": "integer"}]""", """[[1]]""")

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=delta&op=avg") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "rejects a non-numeric field with 400" in {
      cleanDb()
      val sourceId = createDatasetSource("Aggregate Non Numeric", """[{"name": "label", "type": "string"}]""", """[["x"]]""")

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=label&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("label")
      }
    }

    "rejects an undeclared field with 400" in {
      cleanDb()
      val sourceId = createDatasetSource("Aggregate Undeclared", """[{"name": "delta", "type": "integer"}]""", """[[1]]""")

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=nope&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("nope")
      }
    }

    "rejects a non-dataset (csv) source with 400" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Csv For Aggregate Reject", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=a&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "returns 404 for a source owned by another user" in {
      cleanDb()
      val sourceId = seedOtherOwnerDatasetSource()

      Get(s"/api/data-sources/$sourceId/rows/aggregate?field=a&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "returns 404 for a nonexistent source id" in {
      Get("/api/data-sources/does-not-exist/rows/aggregate?field=a&op=sum") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }
}
