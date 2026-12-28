package com.helio.api.routes.sources

import com.helio.api._
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** Guards, not red tests (the behaviour was right before they were written): a `header_row` source over a bound answers 422 with the curated
 *  message on the routes that read it, `201` with `fetchError` on create, and the connection test is untouched. They go through the real
 *  `ApiRoutes`. Each is failable by a mutation (see the change's `mutations.md`). The tests send eight requests in all, far under the
 *  120 requests per 60 s a user may send. */
class HeaderRowLimitRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  /** 1,001 columns and one row: over the column limit, tiny on the wire. */
  private val wideSheet: JsValue = {
    val header = JsArray((1 to 1001).map(i => JsString(s"col$i")).toVector)
    JsObject("values" -> JsArray(header, JsArray(JsNumber(1))))
  }

  private def jsonBody(text: String) = HttpEntity(ContentTypes.`application/json`, text)

  /** The connector, the source created over the wide sheet (by the create test's own request) and its routes, made once. */
  private final case class Wide(route: Route, config: String, sourceId: String, createStatus: StatusCode, createBody: JsObject)

  private lazy val wide: Wide = {
    cleanDb()
    val route       = routesWith(successConnector(wideSheet))
    val connectorId = Await.result(
      connectorRepo.create(testUser.id, s"header-row-conn-${UUID.randomUUID()}", "rest_api", "http://example.com", """{"authType":"none"}""", "", "cred"),
      15.seconds
    ).id.value
    val config = s"""{"connectorId": "$connectorId", "endpoint": "/values", "method": "GET", "rootSelector": "values", "rowShape": "header_row"}"""
    Post("/api/sources", jsonBody(s"""{"name": "Wide sheet", "type": "rest_api", "config": $config}""")) ~> route ~> check {
      val body = responseAs[JsValue].asJsObject
      Wide(route, config, body.fields("source").asJsObject.fields("id").convertTo[String], status, body)
    }
  }

  "a header_row source over the column limit" should {
    "be created, with the limit as its fetchError" in {
      wide.createStatus shouldBe StatusCodes.Created
      wide.createBody.fields("fetchError").convertTo[String] should include("1000 columns")
    }

    "answer 422 with the curated message on refresh" in {
      Post(s"/api/sources/${wide.sourceId}/refresh") ~> wide.route ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include("1000 columns")
      }
    }

    "answer 422 with the curated message on preview" in {
      Get(s"/api/sources/${wide.sourceId}/preview") ~> wide.route ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include("1000 columns")
      }
    }

    "answer 422 with the curated message on infer" in {
      Post("/api/sources/infer", jsonBody(wide.config)) ~> wide.route ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include("1000 columns")
      }
    }

    "answer 422 on a run, naming the source and no column" in {
      val pipelineId = seedSoleRootPipeline(wide.sourceId, "Wide pipeline")
      seedStep(pipelineId, "limit", """{"count":10}""")
      Post(s"/api/pipelines/$pipelineId/run") ~> wide.route ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val message = responseAs[ErrorResponse].message
        message should include("""Source "Wide sheet"""")
        message should include("1000 columns")
        message should not include "col1"
      }
    }

    "leave the connection test answering 200 ok" in {
      Post("/api/sources/test", jsonBody(s"""{"url": "${textUrlFor("test-ok")}"}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue].asJsObject.fields.get("ok") shouldBe Some(JsBoolean(true))
      }
    }
  }

  // HEL-2266: the shape texts of a header row are shared with Google Sheets, so a plain REST source answers them the same way.
  "a plain REST header_row source with an empty header cell" should {
    "answer 422 with the shape text on preview" in {
      val route       = routesWith(successConnector(JsObject("values" -> JsArray(JsArray(JsString("name"), JsString("")), JsArray(JsString("a"), JsNumber(1))))))
      val connectorId = Await.result(
        connectorRepo.create(testUser.id, s"header-row-conn-${UUID.randomUUID()}", "rest_api", "http://example.com", """{"authType":"none"}""", "", "cred"),
        15.seconds
      ).id.value
      val config   = s"""{"connectorId": "$connectorId", "endpoint": "/values", "method": "GET", "rootSelector": "values", "rowShape": "header_row"}"""
      var sourceId = ""
      Post("/api/sources", jsonBody(s"""{"name": "Blank header", "type": "rest_api", "config": $config}""")) ~> route ~> check {
        status shouldBe StatusCodes.Created
        sourceId = responseAs[JsValue].asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
      }
      Get(s"/api/sources/$sourceId/preview") ~> route ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message shouldBe """Source "Blank header": The header cell 2 is empty"""
      }
    }
  }
}
