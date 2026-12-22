package com.helio.api

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.SameHashNames
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.jdk.CollectionConverters._

/** HEL-2212: the routes that read a REST source refuse a reply with more than 8 field names that share a hash code with the one fixed message, and quote no
 *  name: preview, refresh and infer answer 422, create answers 201 with the message as `fetchError`. Eight such names are read as before. */
class SameHashPreviewRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with ApiRoutesSupport {

  private val Refusal = SourceReadLimits.FlattenSameHashMessage
  private val names9  = SameHashNames.sameHash(9)

  private val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
  private val appender   = new ListAppender[ILoggingEvent]

  override def beforeAll(): Unit = { super.beforeAll(); appender.start(); rootLogger.addAppender(appender) }
  override def afterAll(): Unit  = { rootLogger.detachAppender(appender); super.afterAll() }

  private def reply(names: Seq[String]): Either[String, JsValue] = Right(JsArray(SameHashNames.obj(names)))

  private def seedSource(): RestSource = {
    val now = Instant.now()
    val source = RestSource(
      id        = DataSourceId(UUID.randomUUID().toString),
      name      = "Hash Source",
      ownerId   = UserId(testUserId),
      createdAt = now,
      updatedAt = now,
      config    = RestApiConfig(connectorId = "conn-1", endpoint = "http://example.com", method = "GET")
    )
    await(dataSourceRepo.insert(source, testUser))
    source
  }

  private def noName(body: String): Unit = names9.foreach(n => body should not include n)

  "GET /api/sources/:id/preview" should {
    "answer 422 with the fixed message for nine names that share a hash code, and 200 for eight" in {
      cleanDb()
      val source = seedSource()
      Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(reply(names9))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val body = responseAs[String]
        responseAs[ErrorResponse].message should (include(Refusal) and include("Hash Source"))
        noName(body)
      }
      Get(s"/api/sources/${source.id.value}/preview") ~> routes(stubConnector(reply(names9.take(8)))) ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  "POST /api/sources/:id/refresh" should {
    "answer 422 with the fixed message, and quote no name" in {
      cleanDb()
      val source = seedSource()
      Post(s"/api/sources/${source.id.value}/refresh") ~> routes(stubConnector(reply(names9))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include(Refusal)
        noName(responseAs[String])
      }
    }
  }

  "POST /api/sources/infer" should {
    "answer 422 with the fixed message, and quote no name" in {
      cleanDb()
      val body = HttpEntity(ContentTypes.`application/json`, """{"connectorId":"conn-1"}""")
      Post("/api/sources/infer", body) ~> routes(stubConnector(reply(names9))) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include(Refusal)
        noName(responseAs[String])
      }
    }
  }

  "POST /api/sources" should {
    "create the source and answer the fixed message as fetchError, quoting no name" in {
      cleanDb()
      val connectorId = await(
        connectorRepo.create(
          ownerId             = testUser.id,
          name                = s"hel2212-conn-${UUID.randomUUID()}",
          kind                = "rest_api",
          baseUrl             = "http://example.com",
          config              = """{"authType":"none"}""",
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      ).id.value
      val request = CreateSourceRequest(name = "Hash API", `type` = "rest_api", config = RestApiConfigPayload(connectorId = Some(connectorId), method = None), fieldOverrides = None)
      Post("/api/sources", request) ~> routes(stubConnector(reply(names9))) ~> check {
        status shouldBe StatusCodes.Created
        val response = responseAs[CreateSourceResponse]
        response.inferredSchema shouldBe None
        response.fetchError.exists(_.contains(Refusal)) shouldBe true
        names9.foreach(n => response.fetchError.exists(_.contains(n)) shouldBe false)
      }
    }
  }

  "The log, after every refusal above" should {
    "hold no field name (this runs last: the specs above fill the list)" in {
      val logged = appender.list.asScala.toSeq.map(e => e.getFormattedMessage + " " + Option(e.getThrowableProxy).map(_.getMessage).getOrElse(""))
      logged should not be empty // the appender is attached and saw the requests
      names9.foreach(n => logged.filter(_.contains(n)) shouldBe empty)
    }
  }
}
