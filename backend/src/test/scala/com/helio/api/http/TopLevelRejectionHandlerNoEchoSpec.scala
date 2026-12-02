package com.helio.api.http

import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.HttpChallenge
import org.apache.pekko.http.scaladsl.server._
import org.apache.pekko.http.scaladsl.server.AuthenticationFailedRejection.CredentialsMissing
import org.apache.pekko.http.scaladsl.model.EntityStreamSizeException
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

/** HEL-1924: `topLevelRejectionHandler` unit coverage. Each case raises a rejection LIST from a route sealed with the
 *  handler (the way a real request reaches it) and asserts the response, so the same spec runs unmodified on main
 *  (red for the echo cases) and on the fix. */
class TopLevelRejectionHandlerNoEchoSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private val Marker = "MKR-handler-unit-7f3a"

  private implicit val handler: RejectionHandler = TopLevelErrorHandlers.topLevelRejectionHandler

  private def sealed1(rs: Rejection*): Route = Route.seal(reject(rs: _*))
  private def reject(rs: Rejection*): Route  = _.reject(rs: _*)

  private def msgOf(body: String): String = body.parseJson.asJsObject.fields("message").convertTo[String]

  "topLevelRejectionHandler" should {
    "answer a JSON parse failure with a fixed sentence" in {
      val cause = new JsonParser.ParsingException(s"Unexpected end-of-input at input index 9 (line 1, position 10), expected '\"':\n{\"a\":\"$Marker\n         ^\n")
      Get("/x") ~> sealed1(MalformedRequestContentRejection(cause.getMessage, cause)) ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String]
        body should not include Marker
        msgOf(body) should include("The request body is not valid JSON.")
      }
    }

    "answer a shape failure with a fixed sentence plus the declared field path" in {
      val cause = new DeserializationException(s"Expected String as JsString, but got \"$Marker\"", null, List("name"))
      Get("/x") ~> sealed1(MalformedRequestContentRejection(cause.getMessage, cause)) ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String]
        body should not include Marker
        msgOf(body) should include("The request body does not match the expected shape.")
        msgOf(body) should include("name")
      }
    }

    "answer a missing member with a fixed sentence plus the field path" in {
      val cause = new DeserializationException(s"Object is missing required member '$Marker'", new NoSuchElementException(Marker), List("name"))
      Get("/x") ~> sealed1(MalformedRequestContentRejection(cause.getMessage, cause)) ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String]
        body should not include Marker
        msgOf(body) should include("A required field is missing.")
        msgOf(body) should include("name")
      }
    }

    "answer an arbitrary cause with the shape sentence and no input" in {
      val cause = new NumberFormatException(s"For input string: \"$Marker\"")
      Get("/x") ~> sealed1(MalformedRequestContentRejection(cause.getMessage, cause)) ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String]
        body should not include Marker
        msgOf(body) should include("The request body does not match the expected shape.")
      }
    }

    "sanitise a ValidationRejection that carries a cause" in {
      val cause = new IllegalArgumentException(s"requirement failed: $Marker")
      Get("/x") ~> sealed1(ValidationRejection(cause.getMessage, Some(cause))) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should not include Marker
      }
    }

    "leave an oversized entity a 413" in {
      val cause = EntityStreamSizeException(10L, Some(20L))
      Get("/x") ~> sealed1(MalformedRequestContentRejection(cause.getMessage, cause)) ~> check {
        status shouldBe StatusCodes.ContentTooLarge
      }
    }

    "leave a wrong content type a 415, a wrong method a 405, an unmatched path a 404" in {
      Get("/x") ~> sealed1(UnsupportedRequestContentTypeRejection(Set.empty, None)) ~> check { status shouldBe StatusCodes.UnsupportedMediaType }
      Get("/x") ~> sealed1(MethodRejection(HttpMethods.POST)) ~> check { status shouldBe StatusCodes.MethodNotAllowed }
      Get("/x") ~> sealed1() ~> check { status shouldBe StatusCodes.NotFound }
    }

    "keep the precedence of the default handler for mixed rejection lists" in {
      val bad = MalformedRequestContentRejection(s"echo $Marker", new RuntimeException(Marker))
      Get("/x") ~> sealed1(MethodRejection(HttpMethods.POST), bad) ~> check {
        status shouldBe StatusCodes.MethodNotAllowed
        responseAs[String] should not include Marker
      }
      Get("/x") ~> sealed1(AuthorizationFailedRejection, bad) ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[String] should not include Marker
      }
      Get("/x") ~> sealed1(AuthenticationFailedRejection(CredentialsMissing, HttpChallenge("Bearer", None)), ValidationRejection(s"echo $Marker", Some(new RuntimeException(Marker)))) ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[String] should not include Marker
      }
    }
  }
}
