package com.helio.api.routes.pipelines

import com.helio.api.{ExpandPipelineShapeRequest, JsonProtocols}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.services.pipelines.PipelineShapeService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.SameHashNames
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID

/** HEL-2221: `POST /pipeline-shapes/:id/expand` refuses params that name more than 8 fields sharing one hash code (422, the route's status for bad params,
 *  no name quoted) and accepts 8. */
class ShapeSameHashRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols {

  private val user   = AuthenticatedUser(UserId(UUID.randomUUID().toString))
  private val routes = new PipelineShapeRoutes(new PipelineShapeService(), user).routes
  private val names9 = SameHashNames.sameHash(9)

  private def passthrough(names: Seq[String]): ExpandPipelineShapeRequest =
    ExpandPipelineShapeRequest(JsObject("fields" -> JsArray(names.map(n => JsString(n): JsValue).toVector)))

  "POST /pipeline-shapes/:id/expand" should {
    "accept eight same-hash field names and refuse nine with 422, quoting none" in {
      Post("/pipeline-shapes/passthrough/expand", passthrough(names9.take(8))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
      Post("/pipeline-shapes/passthrough/expand", passthrough(names9)) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val body = responseAs[String]
        body should include("hash code")
        names9.foreach(n => body should not include n)
      }
    }
  }
}
