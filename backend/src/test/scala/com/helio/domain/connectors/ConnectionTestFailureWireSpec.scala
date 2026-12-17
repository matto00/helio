package com.helio.domain.connectors

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.net.ServerSocket
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}
import scala.jdk.CollectionConverters._
import scala.util.Try

/** HEL-1025: the classifier against the exceptions REAL local servers make Pekko raise (the probe output is in the change dir), and the
 *  operator log line of a failed test. Nothing here builds an exception by hand. */
class ConnectionTestFailureWireSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private val htmlPage = "<html><body><h1>Moved</h1><p>wire-html-marker</p></body></html>"
  private val Token    = "tok-wire-9f8e7d"

  private var binding: Http.ServerBinding = _
  private def url(path: String)           = s"http://localhost:${binding.localAddress.getPort}$path"

  private val issuer = new RestRequestIssuer(ContentSourceSupport.defaultResolveHost, (_, _) => false)

  override def beforeAll(): Unit = {
    super.beforeAll()
    val routes = concat(
      path("html") { complete(HttpResponse(StatusCodes.MovedPermanently, entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, htmlPage))) },
      path("echo-token") { complete(HttpResponse(StatusCodes.Unauthorized, entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, s"<p>bad token $Token</p>"))) },
      path("late") { onComplete(akkaLater())(_ => complete(HttpResponse(StatusCodes.InternalServerError, entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, htmlPage)))) },
      path("ok") { complete("ok") }
    )
    binding = Await.result(Http().newServerAt("localhost", 0).bind(routes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  private def akkaLater(): Future[Int] = {
    val p = Promise[Int]()
    system.scheduler.scheduleOnce(1500.millis)(p.success(1))(system.dispatcher)
    p.future
  }

  /** Runs `body` with a capture of the driver category's log lines (the category `RestRequestIssuer` logs under). */
  private def logged[T](body: => T): (T, Seq[String]) = {
    val logger   = LoggerFactory.getLogger(classOf[RestApiConnectorDriver]).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]
    appender.start()
    logger.addAppender(appender)
    try {
      val result = body
      (result, appender.list.asScala.toSeq.map(e => e.getFormattedMessage))
    } finally logger.detachAppender(appender)
  }

  private def test(path: String, request: HttpRequest = null, connectorId: Option[String] = None, deadline: FiniteDuration = ConnectionTestFailure.TestDeadline) =
    Await.result(issuer.issueTest(Option(request).getOrElse(HttpRequest(uri = url(path))), connectorId = connectorId, deadline = deadline), 20.seconds)

  "the exceptions real servers make Pekko raise" should {
    "classify a closed port as refused" in {
      val closed = { val s = new ServerSocket(0); val p = s.getLocalPort; s.close(); p }
      val e      = Try(Await.result(Http().singleRequest(HttpRequest(uri = s"http://localhost:$closed/")), 10.seconds)).failed.get
      ConnectionTestFailure.forException(e) shouldBe "The server refused the connection."
    }
    "classify an https request to a plain-HTTP server as a TLS failure" in {
      val e = Try(Await.result(Http().singleRequest(HttpRequest(uri = s"https://localhost:${binding.localAddress.getPort}/ok")), 10.seconds)).failed.get
      ConnectionTestFailure.forException(e) shouldBe "The TLS handshake with the server failed, or its certificate could not be verified."
    }
  }

  "a failed test" should {
    "log one warn line with host, connector id, status, content type and a markup-free excerpt, and nothing from the request" in {
      val request = HttpRequest(uri = url("/html"), headers = List(Authorization(OAuth2BearerToken(Token))))
      val (result, lines) = logged(test("/html", request, connectorId = Some("conn-42")))
      result shouldBe Left("The server answered HTTP 301 (Moved Permanently). It redirects to another address: check the base URL.")
      val failure = lines.filter(_.startsWith("REST connection test failed"))
      failure should have size 1
      failure.head shouldBe """REST connection test failed: host=localhost connector=conn-42 status=301 contentType="text/html" excerpt="Moved wire-html-marker""""
      failure.head should not include Token
      failure.head should not include "Authorization"
    }
    "redact the credential in the excerpt when the upstream echoes it" in {
      val request = HttpRequest(uri = url("/echo-token"), headers = List(Authorization(OAuth2BearerToken(Token))))
      val (result, lines) = logged(test("/echo-token", request))
      result.left.toOption.get should not include Token
      val failure = lines.filter(_.startsWith("REST connection test failed")).mkString
      failure should include("""excerpt="bad token [redacted]"""")
      failure should not include Token
    }
    "answer the deadline message and discard a response that arrives later (no second answer, no raw body)" in {
      val (result, lines) = logged {
        val answer = test("/late", deadline = 400.millis)
        Thread.sleep(2000) // the upstream's late 500 (with an HTML body) arrives meanwhile
        answer
      }
      result shouldBe Left("The server did not respond within 400 milliseconds.")
      lines.filter(_.startsWith("REST connection test failed")) should have size 1
    }
  }
}
