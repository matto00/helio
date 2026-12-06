package com.helio.testsupport

import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse, StatusCode}
import org.apache.pekko.http.scaladsl.model.headers.{HttpOrigin, Origin}
import org.scalatest.matchers.should.Matchers
import spray.json._

/** HEL-1990: what every refusal path must carry for a cross-origin browser to read `Retry-After`, asserted the same way by every
 *  per-path spec. Each spec drives the ASSEMBLED `ApiRoutes(...).routes` tree with [[AllowedOrigin]] (never a route wrapped in its
 *  own `cors(...)`, which would pass vacuously), then calls [[assertReadableRefusal]] with the response and the body it read. */
trait CorsExposeAssertions { this: Matchers =>

  /** `ApiRoutes`' default `corsAllowedOrigins`. */
  val AllowedOrigin: String = "http://localhost:5173"

  def originHeader: Origin = Origin(HttpOrigin(AllowedOrigin))

  def withOrigin(request: HttpRequest): HttpRequest = request.addHeader(originHeader)

  private def headerValue(response: HttpResponse, name: String): Option[String] = response.headers.find(_.is(name)).map(_.value)

  /** The refusal's status, a positive `Retry-After`, the allowed origin echoed, `Retry-After` in the exposed list, and (when given)
   *  the distinguishing body message proving THIS path's own emitter answered. */
  def assertReadableRefusal(response: HttpResponse, expected: StatusCode, body: String, message: Option[String]): Unit = {
    withClue(s"body=$body: ") { response.status shouldBe expected }
    val retryAfter = headerValue(response, "retry-after")
    withClue("Retry-After header: ") { retryAfter should not be empty }
    withClue(s"Retry-After=$retryAfter: ") { retryAfter.get.trim.toLong should be > 0L }
    withClue("Access-Control-Allow-Origin: ") { headerValue(response, "access-control-allow-origin") shouldBe Some(AllowedOrigin) }
    val exposed = headerValue(response, "access-control-expose-headers").toSeq.flatMap(_.split(",")).map(_.trim.toLowerCase)
    withClue(s"Access-Control-Expose-Headers=$exposed: ") { exposed should contain("retry-after") }
    message.foreach { m =>
      val actual = body.parseJson.asJsObject.fields("message") match { case JsString(s) => s; case other => other.compactPrint }
      withClue(s"body=$body: ") { actual should include(m) }
    }
  }
}
