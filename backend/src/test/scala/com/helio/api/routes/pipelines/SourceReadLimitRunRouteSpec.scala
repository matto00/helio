package com.helio.api.routes.pipelines

import com.helio.domain.connectors.LargeReadGate
import com.helio.testsupport.PagingRunHarness
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.Materializer
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Promise
import scala.concurrent.duration.DurationInt

/** HEL-1964 (D5a, D9): the real `POST /api/pipelines/:id/run` route over a real run service, driver and local stub answers a source-read refusal with
 *  the wire status, the `Retry-After` header and the curated message in the body: 503 + `Retry-After: 10` while the only large-read permit is held,
 *  422 for a body over the limit. The service-level specs pin the `ServiceError`; this one pins what the route puts on the wire. */
class SourceReadLimitRunRouteSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
  override protected def largeReadGate: LargeReadGate = gate

  private val tenMiB  = 10L * 1024L * 1024L
  private val bodyMsg = "The response body is larger than the 8388608-byte limit; raise the source's maxResponseBytes (at most 16777216) or narrow the response"

  private def wide(n: Int, width: Int): String = (1 to n).map(i => s"""{"id":$i,"pad":"${"x" * width}"}""").mkString("[", ",", "]")
  extraBodies.put("/body9mib", _ => wide(9000, 1000))
  extraBodies.put("/rows10", _ => objs(1 to 10))

  private lazy val route: Route = new PipelineRunSubmitRoutes(service, dummyUser).routes

  private def post(pipelineId: String): (HttpResponse, JsObject) = {
    implicit val mat: Materializer = Materializer(typedSystem)
    val response = await(Route.toFunction(route)(typedSystem.classicSystem)(HttpRequest(HttpMethods.POST, s"/pipelines/$pipelineId/run")))
    val body     = await(response.entity.toStrict(10.seconds)).data.utf8String.parseJson.asJsObject
    (response, body)
  }

  "POST /api/pipelines/:id/run" should {
    "answer 503 with Retry-After 10 and the curated busy message while the only large-read permit is held" in {
      val (pid, _) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      val held     = Promise[Either[String, Unit]]()
      val gated    = gate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
      try {
        val (response, body) = post(pid.value)
        response.status shouldBe StatusCodes.ServiceUnavailable
        response.header[`Retry-After`].map(_.value) shouldBe Some("10")
        body.fields("message") shouldBe JsString(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}""")
      } finally { held.success(Right(())); await(gated) }
    }

    "answer 422 with the curated body-limit message for a body over the limit, with no Retry-After" in {
      val (pid, _)         = seedWith("/body9mib", None, None, "")
      val (response, body) = post(pid.value)
      response.status shouldBe StatusCodes.UnprocessableEntity
      response.header[`Retry-After`] shouldBe None
      body.fields("message") shouldBe JsString(s"""Source "paged-body9mib": $bodyMsg""")
    }
  }
}
