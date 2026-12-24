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
import com.helio.domain.model.{Page, PagedResult}
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.util.ByteString
import com.helio.domain.engine.SchemaField
import com.helio.api.protocols.sources.ImageSourceResponse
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

/** HEL-1977: image upload and URL ingestion, PDF URL ingestion, refresh, preview and the first DELETE tests (same subjects as the original [[DataSourceRoutesSpec]]); shared setup in [[DataSourceRoutesFixtures]]. */
class DataSourceRoutesImageRefreshDeleteSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  "POST /api/data-sources (image upload, HEL-216)" should {

    "return 201 and register a DataType for a valid PNG upload" in {
      cleanDb()
      Post("/api/data-sources", imageMultipartUpload("Product Photo", validPngBytes(), "photo.png")) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val body = responseAs[DataSourceResponse]
        body.name shouldBe "Product Photo"
        body.`type` shouldBe "image"
        body.id should not be empty
      }
      val ds = await(dataSourceRepo.findAll(testUser.id, Page(0, 10))).items.head
      await(StoredColumns.of(dataSourceRepo, ds.id)(system.dispatcher)).map(_.name) should contain allOf
        ("content", "filename", "sizeBytes", "width", "height", "mimeType")
    }

    "return 201 for a valid JPEG upload" in {
      cleanDb()
      val out = new ByteArrayOutputStream()
      ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpg", out)
      Post("/api/data-sources", imageMultipartUpload("Photo JPEG", out.toByteArray, "photo.jpg")) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        responseAs[DataSourceResponse].`type` shouldBe "image"
      }
    }

    "return 400 for an unsupported extension" in {
      cleanDb()
      Post("/api/data-sources", imageMultipartUpload("Bad Ext", validPngBytes(), "photo.tiff")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("Unsupported file extension")
      }
    }

    "return 400 for unreadable/corrupt image bytes" in {
      cleanDb()
      Post("/api/data-sources", imageMultipartUpload("Corrupt", Array[Byte](0x00, 0x01, 0x02), "photo.png")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("Unable to read image dimensions")
      }
    }

    "return 400 for a truncated-but-header-valid PNG (ImageIO.read throws rather than returning null)" in {
      cleanDb()
      val truncated = validPngBytes(16, 16).dropRight(30)
      Post("/api/data-sources", imageMultipartUpload("Truncated", truncated, "photo.png")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("Unable to read image dimensions")
      }
    }

    "return 400 when name is missing" in {
      cleanDb()
      val noName = Multipart.FormData(
        Multipart.FormData.BodyPart.Strict("type", HttpEntity(ContentTypes.`text/plain(UTF-8)`, "image")),
        Multipart.FormData.BodyPart.Strict(
          "file",
          HttpEntity(ContentTypes.`application/octet-stream`, validPngBytes()),
          Map("filename" -> "photo.png")
        )
      )
      Post("/api/data-sources", noName) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "POST /api/data-sources (pdf URL ingestion, HEL-214)" should {

    "return 201 with sourceUrl set for a reachable .pdf URL" in {
      cleanDb()
      val url = pdfUrlFor("report.pdf")
      val body = s"""{"name": "URL Report", "type": "pdf", "config": {"url": "$url"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val ds = responseAs[DataSourceResponse].asInstanceOf[PdfSourceResponse]
        ds.`type` shouldBe "pdf"
        ds.config.sourceUrl shouldBe Some(url)
      }
      val stored = await(dataSourceRepo.findAll(testUser.id, Page(0, 10))).items.head
      await(StoredColumns.of(dataSourceRepo, stored.id)(system.dispatcher)).map(_.name) should contain allOf
        ("content", "filename", "sizeBytes", "pageNumber", "pageCount", "characterCount")
    }

    "return 502 when the URL cannot be fetched" in {
      cleanDb()
      val body = s"""{"name": "Bad URL", "type": "pdf", "config": {"url": "${pdfUrlFor("missing.pdf")}"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadGateway
      }
    }

    "return 502 and never echo the upstream body for a loopback URL (SSRF guard)" in {
      cleanDb()
      val body = """{"name": "SSRF loopback", "type": "pdf", "config": {"url": "http://127.0.0.1:1/x"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadGateway
        responseAs[String] should include("disallowed address")
      }
    }
  }

  "POST /api/data-sources (image URL ingestion, HEL-216)" should {

    "return 201 with sourceUrl set for a reachable image URL" in {
      cleanDb()
      val url = textUrlFor("photo.png")
      val body =
        s"""{"name": "URL Photo", "type": "image", "config": {"url": "$url"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val ds = responseAs[DataSourceResponse].asInstanceOf[ImageSourceResponse]
        ds.`type` shouldBe "image"
        ds.config.sourceUrl shouldBe Some(url)
      }
      val stored = await(dataSourceRepo.findAll(testUser.id, Page(0, 10))).items.head
      await(StoredColumns.of(dataSourceRepo, stored.id)(system.dispatcher)).map(_.name) should contain allOf
        ("content", "filename", "sizeBytes", "width", "height", "mimeType")
    }

    "return 502 when the URL cannot be fetched" in {
      cleanDb()
      val body = s"""{"name": "Bad URL", "type": "image", "config": {"url": "${textUrlFor("missing.png")}"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadGateway
      }
    }

    // HEL-216 reuse mandate (task 8.1): image URL ingestion reuses the same
    // guarded fetch as text — these SSRF cases prove the guard is wired
    // through the real HTTP route for images too.
    "return 502 and never echo the upstream body for a loopback URL (SSRF guard)" in {
      cleanDb()
      val body = """{"name": "SSRF loopback", "type": "image", "config": {"url": "http://127.0.0.1:1/x"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadGateway
        responseAs[String] should include("disallowed address")
      }
    }

    "return 502 for the GCP metadata address (169.254.169.254)" in {
      cleanDb()
      val body =
        """{"name": "SSRF metadata", "type": "image", "config": {"url": "http://169.254.169.254/computeMetadata/v1/"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadGateway
        responseAs[String] should include("disallowed address")
      }
    }

    "return 502 for a non-http(s) scheme" in {
      cleanDb()
      val body = """{"name": "SSRF scheme", "type": "image", "config": {"url": "file:///etc/passwd"}}"""
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadGateway
        responseAs[String] should include("scheme")
      }
    }
  }

  "POST /api/data-sources/:id/refresh" should {

    "return 200 and update the linked DataType schema" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Refresh Test", "col1,col2\n1,true")) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      // Refresh (re-parses the stored file — same content, just verifying it succeeds)
      Post(s"/api/data-sources/$sourceId/refresh") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[DataSourceResponse].id shouldBe sourceId
      }
    }

    "return 404 for an unknown source id" in {
      Post("/api/data-sources/does-not-exist/refresh") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /api/data-sources/:id/preview" should {

    "return 200 with headers and up to 10 rows" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Preview Test", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val preview = responseAs[CsvPreviewResponse]
        preview.headers shouldBe Vector("id", "name", "score")
        preview.rows    should have length 2
        preview.rows.head shouldBe Vector("1", "Alice", "9.5")
      }
    }

    "return 404 for an unknown source id" in {
      Get("/api/data-sources/does-not-exist/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 200 with 200 rows when limit=200 is provided" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Large Preview Test", largeCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/preview?limit=200") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val preview = responseAs[CsvPreviewResponse]
        preview.headers shouldBe Vector("id", "value")
        preview.rows should have length 200
      }
    }

    "return 10 rows by default when no limit param is provided for large CSV" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Default Limit Test", largeCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val preview = responseAs[CsvPreviewResponse]
        preview.rows should have length 10
      }
    }
  }

  "DELETE /api/data-sources/:id" should {

    "return 204 and remove the source record" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Delete Test", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
        status shouldBe StatusCodes.NoContent
      }

      Get("/api/data-sources") ~> routes() ~> check {
        responseAs[PagedResult[DataSourceResponse]].items shouldBe empty
      }
    }

    "return 404 for an unknown source id" in {
      Delete("/api/data-sources/does-not-exist") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-987: a source that is a pipeline's SOLE root cascades (V98's
    // `pipeline_roots.data_source_id ON DELETE CASCADE`) into a delete that would
    // leave that still-existing pipeline with zero roots -- V99's
    // `hel913_prevent_zero_root_pipelines` trigger raises P0001 for exactly this case,
    // which used to escape as a raw 500. `seedSoleRootPipeline`/`seedExtraRootDataSource`
    // build the fixture directly against `pipeline_roots` (mirroring
    // `V99PreventZeroRootPipelinesMigrationSpec`'s own seeding), since there is no
    // authoring route in this spec's route set to create a pipeline through.
    "return 409 naming the blocking pipeline when the source is a pipeline's sole root" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Sole Root Source", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }
      seedSoleRootPipeline(sourceId, name = "Sole Root Pipeline")

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
        val body = responseAs[JsValue].asJsObject
        // HEL-987 evaluation-1.md CR1: resourceKind/resourceId/resourceName identify the
        // SOURCE being deleted (matching specs/datasource-edit-delete/spec.md and the teardown
        // precedent), not the blocking pipeline -- the pipeline is named only in reason/message.
        body.fields("resourceKind").convertTo[String] shouldBe "data_source"
        body.fields("resourceId").convertTo[String]   shouldBe sourceId
        body.fields("resourceName").convertTo[String] shouldBe "Sole Root Source"
        body.fields("reason").convertTo[String]       should include("Sole Root Pipeline")
        body.fields("message").convertTo[String]      shouldBe body.fields("reason").convertTo[String]
      }

      // The rejected delete must not have destroyed the source or its backing file
      // (design.md tasks.md 3.4 -- the pre-check runs before `deleteFileF`).
      Get("/api/data-sources") ~> routes() ~> check {
        responseAs[PagedResult[DataSourceResponse]].items.map(_.id) should contain(sourceId)
      }
    }
  }
}
