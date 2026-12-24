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

/** HEL-1977: connection test, field overrides and static sources (same subjects as the original [[DataSourceRoutesSpec]]); shared setup in [[DataSourceRoutesFixtures]]. */
class DataSourceRoutesConnectionStaticSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  // HEL-480: connection-test endpoint. `SqlConnectorDriver.testConnection`/
  // `RestApiConnectorDriver.testConnection` are exercised for real here (not via
  // `fetchOverride`, which only affects `fetch`/`inferSchema`) — SQL tests hit
  // the suite's own embedded Postgres instance, REST tests hit the suite's
  // local `testServerBinding` test server (test-ok / test-fail routes above).
  "POST /api/sources/test" should {

    def sqlBody(port: Int, query: String = "NOT VALID SQL AT ALL", password: String = "postgres"): String =
      s"""{"type": "sql", "config": {"dialect": "postgresql", "host": "localhost", "port": $port,
         |"database": "postgres", "user": "postgres", "password": "$password", "query": "$query", "tlsMode": "insecure"}}""".stripMargin

    "return 200 with ok=true and no 'error' key on the wire for a successful SQL connection" in {
      // The query is deliberately invalid SQL — testConnection only opens+closes the
      // connection and must never execute it (mirrors SqlConnectorSpec.liveConfig).
      Post(
        "/api/sources/test",
        HttpEntity(ContentTypes.`application/json`, sqlBody(embeddedPostgres.getPort))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val raw = responseAs[String]
        raw should not include "\"error\""
        raw.parseJson.asJsObject.fields.get("ok") shouldBe Some(JsBoolean(true))
      }
    }

    "return 200 with the curated 'SQL connection failed' message (not raw driver text) for an unreachable host" in {
      Post(
        "/api/sources/test",
        HttpEntity(ContentTypes.`application/json`, sqlBody(port = 1))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[TestConnectionResponse]
        resp.ok    shouldBe false
        resp.error shouldBe Some("SQL connection failed")
      }
    }

    "return 400 and never invoke the connector when the SQL query contains DDL/DML" in {
      // Deliberately paired with an unreachable port: if the pre-check were
      // skipped and the connector actually invoked, the result would still be
      // 200 (ok=false, "SQL connection failed") rather than 400 — so a 400
      // here proves `checkQuery` short-circuited before dispatch.
      Post(
        "/api/sources/test",
        HttpEntity(ContentTypes.`application/json`, sqlBody(port = 1, query = "DROP TABLE users"))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "return 200 with ok=true for a REST target responding 2xx with a non-JSON body" in {
      val body = s"""{"url": "${textUrlFor("test-ok")}"}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[TestConnectionResponse].ok shouldBe true
      }
    }

    "return 200 with ok=false for a REST target responding with a non-2xx status" in {
      val body = s"""{"url": "${textUrlFor("test-fail")}"}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[TestConnectionResponse]
        resp.ok shouldBe false
        resp.error.getOrElse("") should include("503")
      }
    }

    "return 400 and never invoke the connector when the REST auth payload is structurally invalid" in {
      val body = """{"url": "http://example.invalid", "auth": {"type": "bearer"}}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "accept the same nested-SQL / flat-REST request-body shapes /api/sources/infer already accepts" in {
      Post(
        "/api/sources/test",
        HttpEntity(ContentTypes.`application/json`, sqlBody(embeddedPostgres.getPort))
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }

      val restBody = s"""{"url": "${textUrlFor("test-ok")}"}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, restBody)) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    "never echo the config or its credentials in the response, for either SQL outcome" in {
      Post(
        "/api/sources/test",
        HttpEntity(ContentTypes.`application/json`, sqlBody(embeddedPostgres.getPort, password = "s3cr3t-pw"))
      ) ~> routes() ~> check {
        val raw = responseAs[String]
        raw should not include "s3cr3t-pw"
        raw should not include "password"
        raw should not include "config"
      }

      Post(
        "/api/sources/test",
        HttpEntity(ContentTypes.`application/json`, sqlBody(port = 1, password = "s3cr3t-pw"))
      ) ~> routes() ~> check {
        val raw = responseAs[String]
        raw should not include "s3cr3t-pw"
        raw should not include "password"
        raw should not include "config"
      }
    }

    "never echo the config or its credentials in the response, for either REST outcome" in {
      val successBody = s"""{"url": "${textUrlFor("test-ok")}", "auth": {"type": "bearer", "token": "sekret-token"}}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, successBody)) ~> routes() ~> check {
        val raw = responseAs[String]
        raw should not include "sekret-token"
        raw should not include "config"
      }

      val failBody = s"""{"url": "${textUrlFor("test-fail")}", "auth": {"type": "bearer", "token": "sekret-token"}}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, failBody)) ~> routes() ~> check {
        val raw = responseAs[String]
        raw should not include "sekret-token"
        raw should not include "config"
      }
    }
  }

  "POST /api/data-sources with fieldOverrides" should {

    // HEL-893 design D3: renamed from "apply display name overrides to inferred fields" -- that
    // test asserted the OLD (broken) behavior, a non-string CSV type override being silently
    // accepted, which is the exact declared-vs-runtime defect this change removes. A CSV column
    // materializes as `String`, always, so a `dataType: "integer"` override is now rejected.
    "reject a non-string CSV field-type override, naming the cast step, and create no source" in {
      cleanDb()
      val fieldOverrides = """[{"name": "id", "displayName": "Record ID", "dataType": "integer"}]"""
      val formData = Multipart.FormData(
        Multipart.FormData.BodyPart.Strict("name",   HttpEntity(ContentTypes.`text/plain(UTF-8)`, "Overridden")),
        Multipart.FormData.BodyPart.Strict("file",   HttpEntity(ContentTypes.`text/plain(UTF-8)`, validCsv)),
        Multipart.FormData.BodyPart.Strict("fields", HttpEntity(ContentTypes.`application/json`, fieldOverrides))
      )
      Post("/api/data-sources", formData) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String]
        body should include("cast")
      }
    }

    "apply a string field-type override (with a displayName) to inferred fields" in {
      cleanDb()
      val fieldOverrides = """[{"name": "id", "displayName": "Record ID", "dataType": "string"}]"""
      val formData = Multipart.FormData(
        Multipart.FormData.BodyPart.Strict("name",   HttpEntity(ContentTypes.`text/plain(UTF-8)`, "Overridden")),
        Multipart.FormData.BodyPart.Strict("file",   HttpEntity(ContentTypes.`text/plain(UTF-8)`, validCsv)),
        Multipart.FormData.BodyPart.Strict("fields", HttpEntity(ContentTypes.`application/json`, fieldOverrides))
      )
      var sourceId = ""
      Post("/api/data-sources", formData) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val body = responseAs[DataSourceResponse]
        body.name shouldBe "Overridden"
        sourceId = body.id
      }
      val ds = await(dataSourceRepo.findByIdOwned(DataSourceId(sourceId), testUser)).get
      await(StoredColumns.of(dataSourceRepo, ds.id)(system.dispatcher)).find(_.name == "id").map(_.`type`) shouldBe Some("string")
    }
  }

  "POST /api/data-sources (static)" should {

    "return 201 and register a DataType for a valid static payload" in {
      cleanDb()
      val body =
        """{
          |  "name": "Lookup Table",
          |  "type": "static",
          |  "columns": [{"name": "id", "type": "integer"}, {"name": "label", "type": "string"}],
          |  "rows": [[1, "Alice"], [2, "Bob"]]
          |}""".stripMargin
      Post(
        "/api/data-sources",
        HttpEntity(ContentTypes.`application/json`, body)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        val ds = responseAs[DataSourceResponse]
        ds.name       shouldBe "Lookup Table"
        ds.`type` shouldBe "dataset"
        ds.id         should not be empty
      }
      val stored = await(dataSourceRepo.findAll(testUser.id, Page(0, 10))).items.head
      stored.name shouldBe "Lookup Table"
      await(StoredColumns.of(dataSourceRepo, stored.id)(system.dispatcher)).map(_.name) should contain allOf ("id", "label")
    }

    "return 400 when name is missing" in {
      cleanDb()
      val body =
        """{
          |  "name": "",
          |  "type": "static",
          |  "columns": [{"name": "x", "type": "string"}],
          |  "rows": []
          |}""".stripMargin
      Post(
        "/api/data-sources",
        HttpEntity(ContentTypes.`application/json`, body)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("name is required")
      }
    }

    "return 400 when row count exceeds 500" in {
      cleanDb()
      val rows = (1 to 501).map(i => s"""[$i, "v$i"]""").mkString("[", ",", "]")
      val body =
        s"""{
           |  "name": "Too Big",
           |  "type": "static",
           |  "columns": [{"name": "id", "type": "integer"}, {"name": "v", "type": "string"}],
           |  "rows": $rows
           |}""".stripMargin
      Post(
        "/api/data-sources",
        HttpEntity(ContentTypes.`application/json`, body)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("500 rows")
      }
    }
  }

  "POST /api/data-sources/:id/refresh (static)" should {

    "return 200 and update the linked DataType fields" in {
      cleanDb()
      val createBody =
        """{
          |  "name": "Static Refresh Test",
          |  "type": "static",
          |  "columns": [{"name": "col1", "type": "string"}],
          |  "rows": [["hello"]]
          |}""".stripMargin
      var sourceId = ""
      Post(
        "/api/data-sources",
        HttpEntity(ContentTypes.`application/json`, createBody)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      val refreshBody =
        """{
          |  "columns": [{"name": "col1", "type": "string"}, {"name": "col2", "type": "integer"}],
          |  "rows": [["hello", 42]]
          |}""".stripMargin
      Post(
        s"/api/data-sources/$sourceId/refresh",
        HttpEntity(ContentTypes.`application/json`, refreshBody)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[DataSourceResponse].id shouldBe sourceId
      }

      val ds = await(dataSourceRepo.findByIdOwned(DataSourceId(sourceId), testUser)).get
      await(StoredColumns.of(dataSourceRepo, ds.id)(system.dispatcher)).map(_.name) should contain allOf ("col1", "col2")
    }

    "return 400 when row count exceeds 500 on refresh" in {
      cleanDb()
      val createBody =
        """{
          |  "name": "Static Refresh Limit",
          |  "type": "static",
          |  "columns": [{"name": "x", "type": "string"}],
          |  "rows": []
          |}""".stripMargin
      var sourceId = ""
      Post(
        "/api/data-sources",
        HttpEntity(ContentTypes.`application/json`, createBody)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      val rows        = (1 to 501).map(i => s"""["v$i"]""").mkString("[", ",", "]")
      val refreshBody = s"""{"columns": [{"name": "x", "type": "string"}], "rows": $rows}"""
      Post(
        s"/api/data-sources/$sourceId/refresh",
        HttpEntity(ContentTypes.`application/json`, refreshBody)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "GET /api/data-sources/:id/preview (static)" should {

    "return 200 with headers and rows as strings" in {
      cleanDb()
      val createBody =
        """{
          |  "name": "Static Preview Test",
          |  "type": "static",
          |  "columns": [{"name": "id", "type": "integer"}, {"name": "name", "type": "string"}],
          |  "rows": [[1, "Alice"], [2, "Bob"]]
          |}""".stripMargin
      var sourceId = ""
      Post(
        "/api/data-sources",
        HttpEntity(ContentTypes.`application/json`, createBody)
      ) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Get(s"/api/data-sources/$sourceId/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val preview = responseAs[CsvPreviewResponse]
        preview.headers           shouldBe Vector("id", "name")
        preview.rows              should have length 2
        preview.rows.head         shouldBe Vector("1", "Alice")
        preview.rows.last         shouldBe Vector("2", "Bob")
      }
    }
  }
}
