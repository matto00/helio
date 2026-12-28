package com.helio.api.routes.sources

import com.helio.api.routes.sources.ConnectorRoutes
import org.apache.pekko.http.scaladsl.model.StatusCodes
import com.helio.api.{ConnectorMetadataResponse, JsonProtocols}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.FeatureFlagTestSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import java.util.UUID

/** HEL-484 — `GET /api/connector-types` HTTP-layer coverage. No DB dependency (unlike most route
 *  specs) since `ConnectorRoutes` wraps only the static `ConnectorRegistry`; the 401-unauthenticated
 *  case is covered separately in `ApiRoutesProtectedAndRegisterSpec`'s "Protected routes" suite, which exercises the
 *  full auth-directive stack this spec deliberately bypasses. */
class ConnectorRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols {

  private val user  = AuthenticatedUser(UserId(UUID.randomUUID().toString))
  // HEL-2216 D2b: Sheets is off by default, and the fixture lists every brand, so this spec passes an explicit Sheets-on gate as set-up.
  private val routes = new ConnectorRoutes(user, FeatureFlagTestSupport.sheetsOnGate).routes

  "GET /connector-brands" should {

    "equal the shared fixture the frontend tests read" in {
      val fixture = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/connector-brands/brands.json")))
      Get("/connector-brands") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsValue] shouldBe fixture
      }
    }

    "never put the logo-usage record on the wire" in {
      Get("/connector-brands") ~> routes ~> check {
        responseAs[JsValue].compactPrint.toLowerCase should not include "logousage"
      }
    }
  }

  "GET /connector-types" should {

    "carry the transport of every kind" in {
      Get("/connector-types") ~> routes ~> check {
        val entries = responseAs[JsValue].asInstanceOf[JsArray].elements.map(_.asJsObject)
        entries.map(e => e.fields("kind") -> e.fields("transport")) shouldBe Vector(
          JsString("rest_api") -> JsString("http"),
          JsString("csv")      -> JsString("file"),
          JsString("dataset")  -> JsString("manual"),
          JsString("sql")      -> JsString("sql"),
          JsString("text")     -> JsString("file"),
          JsString("pdf")      -> JsString("file"),
          JsString("image")    -> JsString("file"),
          JsString("bigquery") -> JsString("http"),
          JsString("gcs")      -> JsString("object_storage"),
          JsString("s3")       -> JsString("object_storage"),
          JsString("webhook")  -> JsString("push"),
          JsString("twitch")   -> JsString("http"),
          JsString("snowflake") -> JsString("http")
        )
      }
    }

    "return 200 with exactly 13 entries, one per source kind" in {
      Get("/connector-types") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val entries = responseAs[Vector[ConnectorMetadataResponse]]
        entries.map(_.kind).toSet shouldBe Set("csv", "rest_api", "sql", "dataset", "text", "pdf", "image", "bigquery", "gcs", "s3", "webhook", "twitch", "snowflake")
        entries should have size 13
      }
    }

    "include non-empty requiredFields for every entry" in {
      Get("/connector-types") ~> routes ~> check {
        val entries = responseAs[Vector[ConnectorMetadataResponse]]
        entries.foreach { entry =>
          entry.requiredFields shouldNot be(empty)
        }
      }
    }

    "never include a secret field value anywhere in the serialized response" in {
      // requiredFields carries name/label/secret descriptors only — assert no
      // stray "value"-shaped key and no plausible credential-looking string
      // sneaks into the payload (defense against a future accidental field add).
      Get("/connector-types") ~> routes ~> check {
        val bodyStr = responseAs[JsValue].compactPrint
        bodyStr should not include "\"value\""
        bodyStr should not include "\"password\":\""
      }
    }

    "mark the sql entry's password field and no other sql field as secret" in {
      Get("/connector-types") ~> routes ~> check {
        val entries = responseAs[Vector[ConnectorMetadataResponse]]
        val sql     = entries.find(_.kind == "sql").get
        sql.requiredFields.filter(_.secret).map(_.name) shouldBe Vector("password")
      }
    }

    "mark no rest_api field as secret (bearer/api-key live inside the optional auth object)" in {
      Get("/connector-types") ~> routes ~> check {
        val entries  = responseAs[Vector[ConnectorMetadataResponse]]
        val restApi  = entries.find(_.kind == "rest_api").get
        restApi.requiredFields.exists(_.secret) shouldBe false
      }
    }
  }
}
