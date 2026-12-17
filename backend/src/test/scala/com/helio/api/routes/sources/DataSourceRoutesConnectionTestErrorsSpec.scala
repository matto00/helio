package com.helio.api.routes.sources

import com.helio.api._
import com.helio.domain.connectors.{ConnectionTestFailure, ConnectorResolveContext, RestApiConnectorDriver}
import com.helio.domain.model.RestApiConfig
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.{InetAddress, ServerSocket}
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.util.Try

/** HEL-1025: `POST /api/sources/test` for a REST target that fails, against REAL local fixture servers (design D7).
 *  Each case asserts a readable, markup-free `error` that names what failed. */
class DataSourceRoutesConnectionTestErrorsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with TempDirectorySupport
    with DataSourceRoutesFixtures {

  // The hung-server case waits for its shortened (1 s) deadline, so the harness bound is set explicitly well above it.
  override implicit def routeTestTimeout: RouteTestTimeout = RouteTestTimeout(20.seconds)

  private var fixtureBinding: Http.ServerBinding = _
  private def fixtureUrl(path: String): String   = s"http://localhost:${fixtureBinding.localAddress.getPort}$path"

  private val BearerToken = "tok-9f8e7d6c5b"
  private val KeyValue    = "key-1a2b3c4d5e"
  private val QueryRaw    = "a%20b%26c%2Bd"
  private val QueryDecode = "a b&c+d"

  private val htmlPage =
    "<html><head><title>301 Moved</title></head><body><h1>Moved</h1><p>upstream-html-marker <a href=\"/v2\">here</a></p></body></html>"

  private val fixtureRoutes: Route = withRequestTimeout(Duration.Inf) {
    concat(
      path("moved") {
        complete(HttpResponse(StatusCodes.MovedPermanently, headers = List(RawHeader("Location", "https://api.example.com/v2")), entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, htmlPage)))
      },
      path("boom") {
        complete(HttpResponse(StatusCodes.InternalServerError, entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, htmlPage)))
      },
      path("custom477") {
        // An unregistered code whose wire reason phrase is markup: Pekko keeps that phrase, the message must not.
        // (The design named 599, but Pekko registers 599 as "Network connect timeout error".)
        complete(HttpResponse(StatusCodes.custom(477, "<b>x</b>"), entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, htmlPage)))
      },
      path("nested-json") {
        complete(HttpResponse(StatusCodes.Unauthorized, entity = HttpEntity(ContentTypes.`application/json`, """{"error":{"message":"invalid api key"}}""")))
      },
      path("echo") {
        extractRequest { req =>
          val asHtml = req.uri.query().get("fmt").contains("html")
          def header(name: String) = req.headers.find(_.lowercaseName == name).map(_.value).getOrElse("")
          val text = s"rejected ${header("authorization")} ${header("x-api-key")} ${req.uri.rawQueryString.getOrElse("")} ${req.uri.query().get("q").getOrElse("")}"
          if (asHtml) complete(HttpResponse(StatusCodes.Unauthorized, entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, s"<html><body>$text</body></html>")))
          else complete(HttpResponse(StatusCodes.Unauthorized, entity = HttpEntity(ContentTypes.`application/json`, JsObject("message" -> JsString(text)).compactPrint)))
        }
      },
      path("hang") { onComplete(Promise[Int]().future)(_ => complete("never")) },
      path("ok") { complete("ok") }
    )
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    fixtureBinding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(fixtureRoutes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.ready(fixtureBinding.unbind(), 10.seconds)
    super.afterAll()
  }

  /** The driver under test; `deadline` shortens the connection-test deadline for the hung case. The route testkit does not apply the
   *  server's 20 s `request-timeout`, so "200, not 503" in production rests on `ConnectionTestFailureSpec` (deadline < configured
   *  request-timeout); this route test proves the deadline answer itself is a 200 with the message. */
  private def connector(deadline: FiniteDuration = ConnectionTestFailure.TestDeadline): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Left("no real HTTP in tests"))), isBlocked = admitLocalhost, connectionTestDeadline = deadline)

  private def testError(url: String, headers: Map[String, String] = Map.empty, driver: RestApiConnectorDriver = connector()): String = {
    val body = JsObject("url" -> JsString(url), "headers" -> JsObject(headers.map { case (k, v) => k -> JsString(v) })).compactPrint
    var error = ""
    Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, body)) ~> routesWith(driver) ~> check {
      status shouldBe StatusCodes.OK
      val resp = responseAs[TestConnectionResponse]
      resp.ok shouldBe false
      error = resp.error.getOrElse("")
    }
    error
  }

  private def readable(error: String): Unit = {
    error should not include "<"
    error should not include ">"
    error should not include "upstream-html-marker"
    error.codePointCount(0, error.length) should be <= 500
  }

  "POST /api/sources/test for a failing REST target" should {

    "name a 301 with an HTML body, the redirect target and a base-URL hint, with no markup (AC1, AC2)" in {
      val error = testError(fixtureUrl("/moved"))
      readable(error)
      error should include("HTTP 301")
      error should include("https://api.example.com")
      error should include("base URL")
    }

    "name a 500 with an HTML body and say to try again later" in {
      val error = testError(fixtureUrl("/boom"))
      readable(error)
      error should include("HTTP 500")
      error should include("Internal Server Error")
      error should include("try again later")
    }

    "not repeat the wire's own reason phrase of an unregistered status (477 <b>x</b>)" in {
      testError(fixtureUrl("/custom477")) shouldBe "The server answered HTTP 477."
    }

    "keep the nested JSON error message of a 401 and hint at the credential" in {
      val error = testError(fixtureUrl("/nested-json"))
      error should include("HTTP 401")
      error should include("credential")
      error should include("invalid api key")
    }

    for (fmt <- Seq("json", "html")) {
      s"never echo the request's own credential back ($fmt body)" in {
        val url   = fixtureUrl(s"/echo?fmt=$fmt&q=$QueryRaw")
        val error = testError(url, Map("Authorization" -> s"Bearer $BearerToken", "X-Api-Key" -> KeyValue))
        error should not include BearerToken
        error should not include KeyValue
        error should not include QueryRaw
        error should not include QueryDecode
        readable(error)
        if (fmt == "json") error should include("[redacted]")
      }
    }

    "report a hung server as a message, not a hang (shortened deadline)" in {
      val error = testError(fixtureUrl("/hang"), driver = connector(1.second))
      error shouldBe "The server did not respond within 1 second."
    }

    "say the server refused the connection when nothing listens" in {
      val closed = { val s = new ServerSocket(0); val p = s.getLocalPort; s.close(); p }
      testError(s"http://localhost:$closed/") should include("refused")
    }

    "say the TLS handshake failed for an https URL against a plain-HTTP server" in {
      testError(s"https://localhost:${fixtureBinding.localAddress.getPort}/ok") should include("TLS")
    }

    // Guard (failable by removing `restUserFacing` from the connectorId branch of `testRest`): a driver that slips a raw body through.
    "replace a markup message from the connectorId branch by the generic line" in {
      val leaky = new RestApiConnectorDriver(isBlocked = admitLocalhost) {
        override def testConnection(
            config: RestApiConfig,
            resolveContext: ConnectorResolveContext,
            overrideResolveHost: String => Try[Array[InetAddress]],
            overrideIsBlocked: (String, InetAddress) => Boolean
        )(implicit ec: ExecutionContext): Future[Either[String, Unit]] = Future.successful(Left("HTTP 500: <html>raw upstream page</html>"))
      }
      val body = s"""{"connectorId": "${UUID.randomUUID()}", "endpoint": "/x"}"""
      Post("/api/sources/test", HttpEntity(ContentTypes.`application/json`, body)) ~> routesWith(leaky) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[TestConnectionResponse].error shouldBe Some(ConnectionTestFailure.GenericMessage)
      }
    }

    // Regression guard, already passing on unchanged code (the SSRF guard owns this text); not red evidence.
    "keep the SSRF guard's curated message for an unresolvable host (regression guard)" in {
      testError("http://hel1025-nonexistent.invalid/") shouldBe "Could not resolve host 'hel1025-nonexistent.invalid'"
    }
  }
}
