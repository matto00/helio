package com.helio.services.sources

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.ConsoleAppender
import com.helio.api.routes.auth.OAuthRoutes
import com.helio.infrastructure.ai.HttpClaudeTransport
import com.helio.infrastructure.email.{EmailConfig, HttpResendEmailSender}
import com.helio.services.auth.AuthService
import com.helio.services.googlesheets.GoogleTokenClient
import com.helio.domain.connectors.{ClientCredentialsSettings, ConnectorResolveContext, RestApiConnectorDriver}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.oauth.OAuthTokenClient
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{FakeOAuthServers, RawReplyServer, RootLogCapture}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.settings.{ConnectionPoolSettings, ParserSettings}
import org.apache.pekko.stream.scaladsl.{Sink, Source}
import org.apache.pekko.stream.stage.{GraphStage, GraphStageLogic, InHandler, OutHandler}
import org.apache.pekko.stream.{Attributes, FlowShape, Inlet, Materializer, Outlet}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.{Logger, LoggerFactory}

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** A stage whose own callback throws, which Pekko logs as "Error in stage", as it does for its client stages. */
private final class ThrowingStage extends GraphStage[FlowShape[Int, Int]] {
  private val in  = Inlet[Int]("in")
  private val out = Outlet[Int]("out")
  override val shape: FlowShape[Int, Int] = FlowShape(in, out)
  override def createLogic(attributes: Attributes): GraphStageLogic = new GraphStageLogic(shape) with InHandler with OutHandler {
    override def onPush(): Unit = throw new IllegalStateException("another-stage-failure")
    override def onPull(): Unit = pull(in)
    setHandlers(in, out, this)
  }
}

/** HEL-595: outbound replies are never quoted in the log. Here: reply headers, on every outbound Pekko client, with replies read as they are
 *  with the default settings. `OutboundRepliesNotQuotedSpec` covers the four OAuth paths. */
class OutboundHeadersNotQuotedSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def ec: ExecutionContext                       = typedSystem.executionContext

  private lazy val server = new RawReplyServer()
  private val Marker      = "reply-only-marker-93f1"
  private val user        = AuthenticatedUser(UserId("00000000-0000-0000-0000-00000000000b"))

  override def afterAll(): Unit = { server.stop(); super.afterAll() }

  private def withHeader(status: String, header: String): String = {
    val own = Vector("Content-Type" -> "application/json", "Content-Length" -> "2").collect {
      case (name, value) if !header.startsWith(s"$name:") => s"$name: $value\r\n"
    }
    s"HTTP/1.1 $status\r\n$header\r\n${own.mkString}Connection: close\r\n\r\n{}"
  }

  private val replyHeaders: Vector[(String, String)] = Vector(
    "a malformed WWW-Authenticate"       -> s"""WWW-Authenticate: Basic realm="x" bad client $Marker""",
    "a malformed Set-Cookie"             -> s"Set-Cookie: $Marker",
    "a malformed Server"                 -> s"Server: @@ $Marker",
    "a malformed Date"                   -> s"Date: $Marker",
    "a header folded over two lines"     -> s"""WWW-Authenticate: Basic realm="x"\r\n bad $Marker""",
    "a header with an unusual name"      -> s"X-Od.d~Name!: $Marker",
    "a header with an illegal name"      -> s"X Bad Name $Marker: v",
    "a header with a control character"  -> s"X-Ctl: a\u0001$Marker",
    "a malformed Content-Type"           -> s"Content-Type: @@ $Marker",
    "a malformed Content-Length"         -> s"Content-Length: $Marker",
    "a malformed Location"               -> s"Location: http://[ $Marker"
  )

  /** Everything logged while `body` runs, at the production level; Pekko's own lines arrive on another thread, so they are waited for. */
  private def logged[T](body: => T): (T, Vector[String]) =
    RootLogCapture.during({ val result = body; Thread.sleep(300); result }, Level.INFO)

  private def url(host: String): String = s"http://$host:${server.port}/x"

  private def token(): Either[String, Any] = {
    val client = new OAuthTokenClient(FakeOAuthServers.Loopback, FakeOAuthServers.Unblocked, Set("http"))
    Await.result(client.fetch("c", ClientCredentialsSettings(url("token.fake.test"), "id", None, "basic"), "s"), 20.seconds)
  }

  private def apiRead(): Either[String, Any] = {
    val connector = Connector(ConnectorId("h"), user.id, "h", DataSourceKind.RestApi, s"http://api.fake.test:${server.port}",
      """{"authType":"bearer"}""", Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)
    val repo = new ConnectorRepository(null, null)(ec) {
      override def findByIdOwned(id: ConnectorId, u: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connector))
    }
    val credentials = new ConnectorCredentialRepository(null, null)(ec) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some("bearer-value"))
    }
    val driver = new RestApiConnectorDriver(connectorRepoOpt = Some(repo), credentialRepoOpt = Some(credentials),
      resolveHost = FakeOAuthServers.Loopback, isBlocked = FakeOAuthServers.Unblocked, requestTimeout = 5.seconds)
    Await.result(driver.fetch(RestApiConfig(connectorId = "h", endpoint = "/items"), ConnectorResolveContext.Owned(user)), 20.seconds)
  }

  private def pinned: ConnectionPoolSettings =
    PinnedPoolSettingsCache(typedSystem.classicSystem).settingsFor(InetAddress.getByName("127.0.0.1"))

  /** What a request reads of the reply: the status and each header as parsed, or the failure. */
  private def reading(settings: ConnectionPoolSettings): Either[String, (Int, Seq[(String, String, String)])] = {
    implicit val materializer: Materializer = Materializer(typedSystem)
    val read = Http()(typedSystem.classicSystem).singleRequest(HttpRequest(uri = url("api.fake.test")), settings = settings)
      .flatMap { response =>
        response.entity.toStrict(5.seconds).map(_ =>
          (response.status.intValue(), response.headers.map(h => (h.getClass.getName, h.lowercaseName, h.value))))(ec)
      }(ec)
    Try(Await.result(read, 20.seconds)).toEither.left.map(e => s"${e.getClass.getName}: ${e.getMessage}")
  }

  "outbound reply headers" should {
    replyHeaders.foreach { case (label, header) =>
      s"never be quoted in the log, from the token URL: $label" in {
        server.reply.set(withHeader("401 Unauthorized", header))
        val (_, lines) = logged(token())
        lines.filter(_.contains(Marker)) shouldBe empty
      }

      s"never be quoted in the log, from an API: $label" in {
        server.reply.set(withHeader("403 Forbidden", header))
        val (_, lines) = logged(apiRead())
        lines.filter(_.contains(Marker)) shouldBe empty
      }

      s"read as it did before: $label" in {
        server.reply.set(withHeader("403 Forbidden", header))
        val before = ConnectionPoolSettings(typedSystem.classicSystem)
          .withTransport(ContentSourceSupport.pinnedTransport(InetAddress.getByName("127.0.0.1")))
        reading(pinned) shouldBe reading(before)
      }
    }
  }

  private def googleSignIn(): Either[String, Any] = {
    val routes = new OAuthRoutes(null.asInstanceOf[AuthService], "id", "s", "http://localhost/callback") {
      override protected def tokenEndpoint: String = s"http://127.0.0.1:${server.port}/token"
      def exchange(): Future[String]               = exchangeCodeForTokenImpl("code", "verifier")
    }
    Try(Await.result(routes.exchange(), 20.seconds)).toEither.left.map(_.getClass.getName)
  }

  private def sheetsToken(): Either[String, Any] = {
    val client = new GoogleTokenClient("id", "s", "https://api.helio.test/cb") {
      override protected def tokenEndpoint: String = s"http://127.0.0.1:${server.port}/token"
    }
    Try(Await.result(client.refresh("refresh"), 20.seconds)).toEither.left.map(_.getClass.getName)
  }

  "the outbound clients with a connection of their own" should {
    for ((label, call) <- Vector[(String, () => Either[String, Any])]("the Google sign-in exchange" -> (() => googleSignIn()),
           "the Sheets token client" -> (() => sheetsToken()))) {
      s"never quote a reply header in the log: $label" in {
        server.reply.set(withHeader("401 Unauthorized", s"""WWW-Authenticate: Basic realm="x" bad client $Marker"""))
        val (_, lines) = logged(call())
        lines.filter(_.contains(Marker)) shouldBe empty
      }
    }

    // Their endpoints are fixed, so their settings are read instead.
    "never quote a reply header in the log: the Claude and Resend transports' settings" in {
      new HttpClaudeTransport("k").poolSettings.connectionSettings.parserSettings.illegalHeaderWarnings shouldBe false
      new HttpResendEmailSender(EmailConfig("k", "from@example.test")).poolSettings.connectionSettings.parserSettings.illegalHeaderWarnings shouldBe false
    }
  }

  /** What `logback.xml`'s console appender writes while `body` runs: its filters and encoder included, at the production level. */
  private def printed[T](body: => T): (T, String) = {
    val root     = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val appender = root.getAppender("plain").asInstanceOf[ConsoleAppender[ILoggingEvent]]
    val out      = new ByteArrayOutputStream()
    val (stream, level) = (appender.getOutputStream, root.getLevel)
    root.setLevel(Level.INFO)
    appender.setOutputStream(out)
    try {
      val result = body
      Thread.sleep(300)
      (result, out.toString("UTF-8"))
    } finally { appender.setOutputStream(stream); root.setLevel(level) }
  }

  "a reply that cannot be read at all" should {
    "read as it did before, with an unknown transfer coding" in {
      server.reply.set(withHeader("403 Forbidden", s"Transfer-Encoding: $Marker"))
      val before = ConnectionPoolSettings(typedSystem.classicSystem)
        .withTransport(ContentSourceSupport.pinnedTransport(InetAddress.getByName("127.0.0.1")))
      reading(pinned) shouldBe reading(before)
    }

    Vector("an unknown transfer coding" -> withHeader("403 Forbidden", s"Transfer-Encoding: $Marker"),
      "bytes that are not HTTP" -> s"$Marker is not a reply\r\n\r\n").foreach { case (label, reply) =>
      s"never be quoted in the log, and still show as a failure: $label" in {
        server.reply.set(reply)
        val (tokenResult, tokenLog) = printed(token())
        val (apiResult, apiLog)     = printed(apiRead())
        tokenResult.isLeft shouldBe true
        apiResult.isLeft shouldBe true
        for (log <- Vector(tokenLog, apiLog)) {
          log should not include Marker.take(8)
          log should not include "start of response"
          log should include("org.apache.pekko.http.scaladsl.model.IllegalResponseException")
        }
        tokenLog should include("OAuth token request failed")
        apiLog should include("REST source request failed")
      }
    }

    "leave another stage failure in the log" in {
      val (_, log) = printed(Await.ready(
        Source.single(1).via(new ThrowingStage).runWith(Sink.ignore)(Materializer(typedSystem)), 20.seconds))
      log should include("Error in stage [")
      log should include("another-stage-failure")
    }
  }

  "the server's own request parsing" should {
    "keep its settings, and the outbound connection keep its own" in {
      val server = ParserSettings.forServer(typedSystem.classicSystem)
      server.ignoreIllegalHeaderFor should contain allOf ("x-forwarded-for", "authorization")
      server.illegalHeaderWarnings shouldBe true
      pinned.connectionSettings.parserSettings.illegalHeaderWarnings shouldBe false
    }
  }
}
