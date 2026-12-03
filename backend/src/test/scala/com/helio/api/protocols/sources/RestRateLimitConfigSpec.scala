package com.helio.api.protocols.sources

import com.helio.domain.connectors.RestRateLimit
import com.helio.domain.model.RestApiConfig
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-597: `rateLimit` on a REST source config: stored, decoded, validated, and ignorable by an older decoder. */
class RestRateLimitConfigSpec extends AnyWordSpec with Matchers with DataSourceProtocol {

  private val rateLimit = RestRateLimit(maxRetries = Some(2), maxWaitSeconds = Some(30), retryOn503 = Some(true), minIntervalMs = Some(250))

  "DataSourceConfigCodec rateLimit" should {
    "round-trip through encode -> decode, echoing exactly what was written" in {
      val original = RestApiConfig(connectorId = "c1", rateLimit = Some(rateLimit))
      val encoded  = DataSourceConfigCodec.encodeRest(original)
      encoded.parseJson.asJsObject.fields("rateLimit") shouldBe """{"maxRetries":2,"maxWaitSeconds":30,"retryOn503":true,"minIntervalMs":250}""".parseJson
      DataSourceConfigCodec.decodeRest(encoded) shouldBe Right(original)
    }
    "echo only the keys that were written" in {
      val original = RestApiConfig(connectorId = "c1", rateLimit = Some(RestRateLimit(maxRetries = Some(0))))
      DataSourceConfigCodec.encodeRest(original).parseJson.asJsObject.fields("rateLimit") shouldBe """{"maxRetries":0}""".parseJson
    }
    "omit the key when there is none, and decode a stored config without it unchanged" in {
      DataSourceConfigCodec.encodeRest(RestApiConfig(connectorId = "c1")) should not include "rateLimit"
      DataSourceConfigCodec.decodeRest("""{"connectorId":"c1","endpoint":"/x"}""").map(_.rateLimit) shouldBe Right(None)
    }
    "refuse a stored config whose rateLimit is invalid, rather than dropping it" in {
      DataSourceConfigCodec.decodeRest("""{"connectorId":"c1","rateLimit":{"maxRetries":99}}""").left.toOption.get should include("rateLimit.maxRetries")
    }
    "be ignored by the previous twelve-field decoder, so a rollback still reads the row" in {
      final case class Previous(
          connectorId: Option[String], url: Option[String], endpoint: Option[String], method: Option[String], queryParams: Option[JsValue],
          headers: Option[Map[String, String]], body: Option[String], bodyContentType: Option[String], rootSelector: Option[String],
          auth: Option[JsValue], parameters: Option[Map[String, String]], pagination: Option[JsValue]
      )
      implicit val previous: RootJsonFormat[Previous] = jsonFormat12(Previous.apply)
      val stored = DataSourceConfigCodec.encodeRest(RestApiConfig(connectorId = "c1", rateLimit = Some(rateLimit)))
      stored.parseJson.convertTo[Previous].connectorId shouldBe Some("c1")
    }
  }

  "RestApiConfigPayload rateLimit" should {
    def payload(rl: String) = s"""{"connectorId":"c1","endpoint":"/x","rateLimit":$rl}""".parseJson.convertTo[RestApiConfigPayload]

    "carry a valid rateLimit to the domain config and back" in {
      val domain = RestApiConfigPayload.toDomain(payload("""{"maxRetries":2,"maxWaitSeconds":30,"retryOn503":true,"minIntervalMs":250}""")).toOption.get
      domain.rateLimit shouldBe Some(rateLimit)
      RestApiConfigPayload.fromDomain(domain).rateLimit shouldBe Some(RestRateLimit.toJson(rateLimit))
    }
    "refuse an invalid rateLimit naming the field, and an unknown key" in {
      RestApiConfigPayload.toDomain(payload("""{"maxRetries":-1}""")) shouldBe Left("rateLimit.maxRetries must be an integer from 0 to 10")
      RestApiConfigPayload.toDomain(payload("""{"maxRetries":2,"retries":5}""")) shouldBe Left("rateLimit.retries is not accepted")
      RestApiConfigPayload.toDomain(payload("\"fast\"")) shouldBe Left("rateLimit must be an object")
    }
    "validate on its own, for the paths that never use it" in {
      RestApiConfigPayload.validateRateLimit(payload("""{"minIntervalMs":60001}""")).isLeft shouldBe true
      RestApiConfigPayload.validateRateLimit(RestApiConfigPayload(connectorId = Some("c1"))) shouldBe Right(None)
    }
  }
}
