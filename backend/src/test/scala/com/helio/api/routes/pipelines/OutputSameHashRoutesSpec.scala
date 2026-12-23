package com.helio.api.routes.pipelines

import com.helio.api.protocols.pipelines.{CreateOutputRequest, OutputResponse, UpdateOutputRequest}
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import com.helio.testsupport.SameHashNames
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2221: an Output create or update whose `fieldMapping` holds more than 8 names (slot keys or column names) sharing one hash code is refused with 400, the
 *  plain `ErrorResponse`, no name quoted. Eight are never refused for their hash codes (the unknown-slot refusal that follows is a different message). */
class OutputSameHashRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  private val names9 = SameHashNames.sameHash(9)

  private def mapping(keys: Seq[String]): JsObject =
    JsObject("fieldMapping" -> JsObject(keys.map(k => k -> (JsString("amount"): JsValue)): _*))

  private def mappingValues(columns: Seq[String]): JsObject =
    JsObject("fieldMapping" -> JsObject("value" -> JsArray(columns.map(c => JsString(c): JsValue).toVector)))

  "POST /pipelines/:id/outputs" should {
    "refuse a fieldMapping with nine same-hash slot names or nine same-hash column names with 400 and no name" in {
      val pipelineId = newSharedPipeline()
      Seq(mapping(names9), mappingValues(names9)).foreach { config =>
        Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "metric", "Same Hash", Some(config))) ~> routesFor(owner) ~> check {
          status shouldBe StatusCodes.BadRequest
          val message = responseAs[ErrorResponse].message
          message should include("hash code")
          names9.foreach(n => message should not include n)
        }
      }
    }

    "answer eight same-hash slot names with the unknown-slot refusal, not the hash-code one" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "metric", "Eight", Some(mapping(names9.take(8))))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should not include "hash code"
      }
    }
  }

  "PATCH /outputs/:id" should {
    "refuse nine same-hash fieldMapping names with 400 and no name" in {
      val pipelineId = newSharedPipeline()
      val created = Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "metric", "Patched", None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        responseAs[OutputResponse].id
      }
      Patch(s"/outputs/$created", UpdateOutputRequest(None, Some(mapping(names9)))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        val message = responseAs[ErrorResponse].message
        message should include("hash code")
        names9.foreach(n => message should not include n)
      }
    }
  }
}
