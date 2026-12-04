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

/** HEL-1977: DELETE reference conflicts, the infer routes and the guard-rejected SQL query cases (same subjects as the original [[DataSourceRoutesSpec]]); shared setup in [[DataSourceRoutesFixtures]]. */
class DataSourceRoutesDeleteInferSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  "DELETE /api/data-sources/:id" should {

    // HEL-989 (owner ruling any-reference): a source that is one of SEVERAL roots used to delete
    // with 204, silently cascading pipeline_roots -> outputs -> panels and destroying every panel
    // placed on that root's Output. It now 409s naming the pipeline, destroying nothing.
    "return 409 naming the pipeline when the source is one of SEVERAL roots, leaving source/root/Output/panel intact" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Multi Root Source", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }
      val otherRootId = seedExtraRootDataSource()
      val pipelineId  = seedSoleRootPipeline(sourceId, name = "Multi Root Pipeline", extraRootSourceIds = Seq(otherRootId))
      val panelId     = seedPanelOnRootOutput(pipelineId, sourceId)

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
        val body = responseAs[JsValue].asJsObject
        body.fields("resourceKind").convertTo[String] shouldBe "data_source"
        body.fields("resourceId").convertTo[String]   shouldBe sourceId
        body.fields("reason").convertTo[String]       should include("Multi Root Pipeline")
        body.fields("message").convertTo[String]      shouldBe body.fields("reason").convertTo[String]
        val pipelines = body.fields("pipelines").convertTo[Vector[JsValue]].map(_.asJsObject)
        pipelines.map(_.fields("id").convertTo[String])   shouldBe Vector(pipelineId)
        pipelines.map(_.fields("name").convertTo[String]) shouldBe Vector("Multi Root Pipeline")
      }

      countRows(s"SELECT count(*) FROM data_sources WHERE id = '$sourceId'")             shouldBe 1
      countRows(s"SELECT count(*) FROM pipeline_roots WHERE data_source_id = '$sourceId'") shouldBe 1
      countRows(s"SELECT count(*) FROM panels WHERE id = '$panelId'")                    shouldBe 1
    }

    "include a pipelines array naming the sole-root pipeline in the 409" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Sole Root Source 2", validCsv)) ~> routes() ~> check {
        sourceId = responseAs[DataSourceResponse].id
      }
      val pipelineId = seedSoleRootPipeline(sourceId, name = "Sole Pipeline 2")

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
        val pipelines = responseAs[JsValue].asJsObject.fields("pipelines").convertTo[Vector[JsValue]].map(_.asJsObject)
        pipelines.map(_.fields("id").convertTo[String]) shouldBe Vector(pipelineId)
      }
    }

    // HEL-1252: every persisted config reference blocks the delete -- not only roots.
    for ((op, kind, config) <- Seq(
      ("join", "join", (id: String) => s"""{"secondaryInput":{"kind":"source","dataSourceId":"$id"}}"""),
      ("lookup", "lookup", (id: String) => s"""{"secondaryInput":{"kind":"source","dataSourceId":"$id"}}"""),
      ("union", "union", (id: String) => s"""{"secondaryInput":{"kind":"source","dataSourceId":"$id"}}"""),
      ("upsertsource", "upsertTarget", (id: String) => s"""{"target":{"kind":"existingSource","dataSourceId":"$id"},"mode":"append"}""")
    ).map { case (a, b, c) => (a, b, c) }) {
      s"return 409 naming the pipeline with reference kind $kind when a $op step references the source" in {
        cleanDb()
        var sourceId = ""
        Post("/api/data-sources", multipartUpload(s"Ref $kind Source", validCsv)) ~> routes() ~> check {
          sourceId = responseAs[DataSourceResponse].id
        }
        val baseId     = seedExtraRootDataSource()
        val pipelineId = seedSoleRootPipeline(baseId, name = s"Pipeline $kind")
        seedStep(pipelineId, op, config(sourceId))

        Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
          status shouldBe StatusCodes.Conflict
          val body      = responseAs[JsValue].asJsObject
          val pipelines = body.fields("pipelines").convertTo[Vector[JsValue]].map(_.asJsObject)
          pipelines.map(_.fields("id").convertTo[String]) shouldBe Vector(pipelineId)
          pipelines.head.fields("references").convertTo[Vector[String]] shouldBe Vector(kind)
          body.fields("panels").convertTo[Vector[JsValue]] shouldBe empty
          body.fields("message").convertTo[String] shouldBe body.fields("reason").convertTo[String]
          body.compactPrint should not include "SQLSTATE"
          assertConflictMatchesSchemas(body)
        }
        countRows(s"SELECT count(*) FROM data_sources WHERE id = '$sourceId'") shouldBe 1
      }
    }

    "return 409 naming the form panel, its dashboard id and name, when a form panel is bound to the source" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Form Bound Source", validCsv)) ~> routes() ~> check {
        sourceId = responseAs[DataSourceResponse].id
      }
      val (dashboardId, panelId) = seedFormPanel(sourceId, "Ops board", "Entry form")

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
        status shouldBe StatusCodes.Conflict
        val body   = responseAs[JsValue].asJsObject
        val panels = body.fields("panels").convertTo[Vector[JsValue]].map(_.asJsObject)
        panels.map(_.fields("id").convertTo[String])            shouldBe Vector(panelId)
        panels.map(_.fields("title").convertTo[String])         shouldBe Vector("Entry form")
        panels.map(_.fields("dashboardId").convertTo[String])   shouldBe Vector(dashboardId)
        panels.map(_.fields("dashboardName").convertTo[String]) shouldBe Vector("Ops board")
        body.fields("pipelines").convertTo[Vector[JsValue]] shouldBe empty
        assertConflictMatchesSchemas(body)
      }
      countRows(s"SELECT count(*) FROM panels WHERE id = '$panelId'") shouldBe 1
    }

    "still return 409 when the only referencing step is DISABLED" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Disabled Ref Source", validCsv)) ~> routes() ~> check {
        sourceId = responseAs[DataSourceResponse].id
      }
      val pipelineId = seedSoleRootPipeline(seedExtraRootDataSource(), name = "Disabled Step Pipeline")
      seedStep(pipelineId, "join", s"""{"secondaryInput":{"kind":"source","dataSourceId":"$sourceId"}}""")
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"UPDATE pipeline_steps SET enabled = false WHERE pipeline_id = $pipelineId"))

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check { status shouldBe StatusCodes.Conflict }
    }

    "return 204 when the only 'references' are a lane input, a new-source upsert and an empty draft input" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Non Ref Source", validCsv)) ~> routes() ~> check {
        sourceId = responseAs[DataSourceResponse].id
      }
      val pipelineId = seedSoleRootPipeline(seedExtraRootDataSource(), name = "Non Ref Pipeline")
      seedStep(pipelineId, "join", """{"secondaryInput":{"kind":"lane","stepId":"x"}}""")
      seedStep(pipelineId, "union", """{"secondaryInput":{"kind":"source","dataSourceId":""}}""")
      seedStep(pipelineId, "upsertsource", """{"target":{"kind":"newSource","name":"n"},"mode":"append"}""")

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check { status shouldBe StatusCodes.NoContent }
    }

    "return 204 for an unreferenced source (control)" in {
      cleanDb()
      var sourceId = ""
      Post("/api/data-sources", multipartUpload("Unreferenced Source", validCsv)) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[DataSourceResponse].id
      }

      Delete(s"/api/data-sources/$sourceId") ~> routes() ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }
  }

  "POST /api/data-sources/infer" should {

    "return 200 with inferred schema fields for a valid CSV file" in {
      val formData = Multipart.FormData(
        Multipart.FormData.BodyPart.Strict("file", HttpEntity(ContentTypes.`text/plain(UTF-8)`, validCsv))
      )
      Post("/api/data-sources/infer", formData) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[InferredSchemaResponse]
        resp.fields.map(_.name)        should contain allOf ("id", "name", "score")
        resp.fields.map(_.displayName) should contain allOf ("Id", "Name", "Score")
      }
    }

    "return 400 when file field is missing" in {
      val noFile = Multipart.FormData(
        Multipart.FormData.BodyPart.Strict("other", HttpEntity(ContentTypes.`text/plain(UTF-8)`, "x"))
      )
      Post("/api/data-sources/infer", noFile) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("file is required")
      }
    }
  }

  "POST /api/sources/infer" should {

    "return 200 with inferred schema fields when fetch succeeds" in {
      Post(
        "/api/sources/infer",
        HttpEntity(ContentTypes.`application/json`, inferConfigBody)
      ) ~> routesWith(successConnector(sampleJson)) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[InferredSchemaResponse]
        resp.fields.map(_.name) should contain allOf ("id", "name")
      }
    }

    // HEL-1013 D9: pagingNotice only for an unconfigured response that looks paged; a configured request is
    // validated (400 when malformed) but never followed and never warned.
    "carry pagingNotice for an unconfigured response whose body looks paged, and omit it otherwise" in {
      val paged = """{"results": [{"id": 1}], "has_more": true}""".parseJson
      Post("/api/sources/infer", HttpEntity(ContentTypes.`application/json`, inferConfigBody)) ~> routesWith(successConnector(paged)) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue].asJsObject.fields.get("pagingNotice").collect { case JsString(v) => v }.exists(_.contains("first page")) shouldBe true
      }
      Post("/api/sources/infer", HttpEntity(ContentTypes.`application/json`, inferConfigBody)) ~> routesWith(successConnector(sampleJson)) ~> check {
        responseAs[JsValue].asJsObject.fields.keySet shouldBe Set("fields")
      }
    }

    "carry pagingNotice on the connectorId path for an unconfigured paged body, and key the response to fields only when pagination is set" in {
      val paged      = """{"results": [{"id": 1}], "has_more": true}""".parseJson
      val plain      = """{"connectorId": "conn-1", "endpoint": "/items"}"""
      val configured = """{"connectorId": "conn-1", "endpoint": "/items", "pagination": {"style": "link"}}"""
      Post("/api/sources/infer", HttpEntity(ContentTypes.`application/json`, plain)) ~> routesWith(successConnector(paged)) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue].asJsObject.fields.get("pagingNotice").collect { case JsString(v) => v }.exists(_.contains("first page")) shouldBe true
      }
      Post("/api/sources/infer", HttpEntity(ContentTypes.`application/json`, configured)) ~> routesWith(successConnector(paged)) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue].asJsObject.fields.keySet shouldBe Set("fields")
      }
    }

    "omit pagingNotice when the request configures pagination, and reject a malformed pagination with 400" in {
      val paged      = """{"results": [{"id": 1}], "has_more": true}""".parseJson
      val configured = """{"url": "http://example.com", "pagination": {"style": "link"}}"""
      Post("/api/sources/infer", HttpEntity(ContentTypes.`application/json`, configured)) ~> routesWith(successConnector(paged)) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue].asJsObject.fields.keySet shouldBe Set("fields")
      }
      val malformed = """{"url": "http://example.com", "pagination": {"style": "offset"}}"""
      Post("/api/sources/infer", HttpEntity(ContentTypes.`application/json`, malformed)) ~> routesWith(successConnector(paged)) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("pagination.limit")
      }
    }

    "return 502 when the connector fetch fails" in {
      Post(
        "/api/sources/infer",
        HttpEntity(ContentTypes.`application/json`, inferConfigBody)
      ) ~> routesWith(errorConnector("connection refused")) ~> check {
        status shouldBe StatusCodes.BadGateway
        responseAs[ErrorResponse].message should include("connection refused")
      }
    }
  }

  // HEL-547 task 3.6: create / infer / test all run the shared read-only guard before any connection. Each case pairs a
  // guard-rejected query with an UNREACHABLE port: a connection attempt would be a 502 (infer) / 200 ok=false (test) /
  // 400 only via the guard, so a 400 carrying the guard's message proves it short-circuited before connecting.
  "POST /api/sources, /api/sources/infer and /api/sources/test with a guard-rejected SQL query (HEL-547)" should {

    val stackedMessage = "Query must be a single statement: statements separated by ';' are not permitted"
    val intoMessage    = "Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted"

    def sqlConfigJson(query: String): String =
      s"""{"dialect": "postgresql", "host": "localhost", "port": 1, "database": "postgres",
         |"user": "postgres", "password": "postgres", "query": "$query"}""".stripMargin

    val cases = Seq(
      "a stacked query"                     -> ("SELECT 1; SELECT 2", stackedMessage),
      "a comment-hidden stacked statement"  -> ("SELECT 1 /* x */ ; SELECT 2", stackedMessage),
      "a SELECT ... INTO"                   -> ("SELECT 1 AS a INTO t", intoMessage)
    )

    for ((label, (query, message)) <- cases) {
      s"create: return 400 with the guard message for $label" in {
        Post(
          "/api/sources",
          HttpEntity(ContentTypes.`application/json`, s"""{"name": "guarded", "type": "sql", "config": ${sqlConfigJson(query)}}""")
        ) ~> routes() ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message shouldBe message
        }
      }
      s"infer: return 400 with the guard message for $label" in {
        Post(
          "/api/sources/infer",
          HttpEntity(ContentTypes.`application/json`, s"""{"type": "sql", "config": ${sqlConfigJson(query)}}""")
        ) ~> routes() ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message shouldBe message
        }
      }
      s"test: return 400 with the guard message for $label" in {
        Post(
          "/api/sources/test",
          HttpEntity(ContentTypes.`application/json`, s"""{"type": "sql", "config": ${sqlConfigJson(query)}}""")
        ) ~> routes() ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message shouldBe message
        }
      }
    }
  }
}
