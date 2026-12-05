package com.helio.api.routes

import com.helio.services.ServiceError
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Future

/** HEL-1964 D4: `ServiceUnavailable` answers 503 with a `Retry-After` header and the plain error body; `UnprocessableEntity` stays 422 with none. */
class ServiceResponseUnavailableSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private def routeOf(e: ServiceError): Route =
    get { ServiceResponse.run(Future.successful(Left(e): Either[ServiceError, String]))(s => s) }

  "ServiceResponse" should {
    "answer a ServiceUnavailable with 503, Retry-After and the message" in {
      Get("/") ~> routeOf(ServiceError.ServiceUnavailable("busy now", 10L)) ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        header[`Retry-After`].map(_.value) shouldBe Some("10")
        responseAs[String].parseJson.asJsObject.fields("message") shouldBe JsString("busy now")
      }
    }

    "answer an UnprocessableEntity with 422 and no Retry-After" in {
      Get("/") ~> routeOf(ServiceError.UnprocessableEntity("too big")) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        header[`Retry-After`] shouldBe None
      }
    }
  }
}
