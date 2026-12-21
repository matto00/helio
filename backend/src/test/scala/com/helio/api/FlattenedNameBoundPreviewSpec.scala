package com.helio.api

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{BoundaryBatches, NestedNameBatches}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-2205: the routes that read a REST source refuse a reply whose flattened names are over the limit with the one fixed message, and quote no key:
 *  preview, refresh and infer answer 422, create answers 201 with the message as `fetchError`. A reply exactly at the limit is accepted. */
class FlattenedNameBoundPreviewSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with ApiRoutesSupport {

  override implicit def routeTestTimeout: RouteTestTimeout = RouteTestTimeout(5.minutes)

  private val Refusal = SourceReadLimits.NestedNamesTooLongMessage

  private def seedSource(): RestSource = {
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
    source
  }

  private def reply(rows: JsObject*): Either[String, JsValue] = Right(JsArray(rows.toVector))

  private val overLimit: Vector[Seq[JsObject]] = Vector(
    Seq(NestedNameBatches.longKeyOverManyFields),
    Seq(NestedNameBatches.longKeyOverEmptyObjects),
    NestedNameBatches.manyRowsSharingALongKey
  )

  "GET /api/sources/:id/preview" should {
    overLimit.zipWithIndex.foreach { case (rows, i) =>
      s"answer 422 with the fixed message for an over-limit reply ($i)" in {
        cleanDb()
        val source = seedSource()
        Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(reply(rows: _*))) ~> check {
          status shouldBe StatusCodes.UnprocessableEntity
          val message = responseAs[ErrorResponse].message
          message should include(Refusal)
          message should include("Preview Source")
          message should not include NestedNameBatches.longKey
        }
      }
    }
    "answer 200 for a reply exactly at the limit, and 422 one character over" in {
      cleanDb()
      val source = seedSource()
      Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(reply(BoundaryBatches.atRepeatedLimit("k" * 121, 6)))) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PreviewSourceResponse].rows.head.asJsObject.fields should have size BoundaryBatches.FieldsAtLimit
      }
      Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(reply(BoundaryBatches.atRepeatedLimit("k" * 121, 6, extra = 1)))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }
    "answer 422 when only the classification pass refuses (a literal a.b hiding a nested one)" in {
      cleanDb()
      val source = seedSource()
      Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(reply(BoundaryBatches.classificationOnly: _*))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }
  }

  "POST /api/sources/:id/refresh" should {
    "answer 422 with the fixed message, and quote no key" in {
      cleanDb()
      val source = seedSource()
      Post(s"/api/sources/${source.id.value}/refresh") ~> routes(stubConnector(reply(NestedNameBatches.longKeyOverManyFields))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include(Refusal)
        responseAs[String] should not include NestedNameBatches.longKey
      }
    }
  }

  "POST /api/sources/infer" should {
    "answer 422 with the fixed message, and quote no key" in {
      cleanDb()
      val body = HttpEntity(ContentTypes.`application/json`, """{"connectorId":"conn-1"}""")
      Post("/api/sources/infer", body) ~> routes(stubConnector(reply(NestedNameBatches.longKeyOverManyFields))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include(Refusal)
        responseAs[String] should not include NestedNameBatches.longKey
      }
    }
  }

  "POST /api/sources" should {
    "create the source and answer the fixed message as fetchError, quoting no key" in {
      cleanDb()
      val connectorId = await(
        connectorRepo.create(
          ownerId             = testUser.id,
          name                = s"hel2205-conn-${UUID.randomUUID()}",
          kind                = "rest_api",
          baseUrl             = "http://example.com",
          config              = """{"authType":"none"}""",
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      ).id.value
      val request = CreateSourceRequest(name = "Wide API", `type` = "rest_api", config = RestApiConfigPayload(connectorId = Some(connectorId), method = None), fieldOverrides = None)
      Post("/api/sources", request) ~> routes(stubConnector(reply(NestedNameBatches.longKeyOverManyFields))) ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[CreateSourceResponse]
        response.inferredSchema shouldBe None
        response.fetchError.exists(_.contains(Refusal)) shouldBe true
        response.fetchError.exists(_.contains(NestedNameBatches.longKey)) shouldBe false
      }
    }
  }
}
