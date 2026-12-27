package com.helio.services.sources

import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, LoggerContext, Logger => LogbackLogger}
import ch.qos.logback.core.ConsoleAppender
import com.helio.domain.connectors._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.oauth.{ClientCredentialsTokens, FetchedToken, OAuthTokenClient}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{FakeOAuthServers, RawReplyServer}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ErrorInfo, IllegalResponseException}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.{Logger, LoggerFactory}
import spray.json._

import java.io.{ByteArrayInputStream, ByteArrayOutputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** HEL-595: outbound replies are never quoted in the log. Every reply shape below is sent to the token request, a single read, a paged read
 *  and a connection test, and what the production `json` appender of `logback.xml` writes holds no marker from any of them. The marker stands
 *  in every place a reply has, and is also the client secret and the access token. */
class OutboundRepliesNotQuotedSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def ec: ExecutionContext                       = typedSystem.executionContext

  private lazy val server = new RawReplyServer()
  private val M           = "zqmkr7e1x-9b"
  private val user        = AuthenticatedUser(UserId("00000000-0000-0000-0000-00000000000b"))

  override def afterAll(): Unit = { server.stop(); super.afterAll() }

  private def r(status: String, headers: String*)(body: String = "{}"): String =
    s"HTTP/1.1 $status\r\n${headers.map(_ + "\r\n").mkString}\r\n$body"
  private val L = "Content-Length: 2"
  private val J = "Content-Type: application/json"
  private val C = "Connection: close"
  private val K = "Transfer-Encoding: chunked"

  private val shapes: Vector[(String, String)] = Vector(
    "not HTTP"            -> s"$M hello\r\n\r\n",
    "a few bytes"         -> M,
    "nothing"             -> "",
    "binary frames"       -> s"\u0000\u0000\u0012\u0004\u0000$M",
    "version"             -> s"HTTP/3.7 403 $M\r\n\r\n",
    "status code"         -> s"HTTP/1.1 4$M x\r\n\r\n",
    "status code 99"      -> s"HTTP/1.1 99 $M\r\n$L\r\n\r\n{}",
    "reason"              -> r(s"403 $M", J, L, C)(),
    "status 999"          -> r(s"999 $M", J, L, C)(),
    "status 799"          -> r(s"799 $M", J, L, C)(),
    "control in reason"   -> r(s"403 \u0001$M", J, L, C)(),
    "long reason"         -> r(s"403 ${M * 100}", J, L, C)(),
    "authenticate"        -> r("401 Unauthorized", s"""WWW-Authenticate: Basic realm="x" bad $M""", J, L, C)(),
    "other header"        -> r("401 Unauthorized", s"X-Err: $M", J, L, C)(),
    "transfer coding"     -> r("403 F", s"Transfer-Encoding: $M", J, C)(),
    "two codings"         -> r("403 F", K, s"Transfer-Encoding: $M", C)(),
    "coding and length"   -> r("403 F", K, s"Content-Length: $M", C)(),
    "length"              -> r("403 F", s"Content-Length: $M", C)(),
    "two lengths"         -> r("403 F", L, s"Content-Length: 3$M", C)(),
    "huge length"         -> r("403 F", "Content-Length: 99999999999999999999", C)(M),
    "content subtype"     -> r("403 F", s"Content-Type: application/$M", L, C)(),
    "content parameter"   -> r("403 F", s"Content-Type: text/plain; x=$M", L, C)(),
    "two content types"   -> r("403 F", J, s"Content-Type: text/$M", L, C)(),
    "content encoding"    -> r("403 F", s"Content-Encoding: $M", J, L, C)(),
    "connection"          -> r("403 F", s"Connection: $M @@", J, L)(),
    "keep-alive"          -> r("403 F", s"Keep-Alive: $M=@", J, L)(),
    "long name"           -> r("403 F", s"${M * 40}: v", J, L, C)(),
    "long value"          -> r("403 F", s"X-A: ${M * 1000}", J, L, C)(),
    "many headers"        -> r("403 F", (Vector.fill(90)(s"X-A: $M") :+ L): _*)(),
    "no colon"            -> r("403 F", M, J, L, C)(),
    "space in name"       -> r("403 F", s"X $M : v", J, L, C)(),
    "empty name"          -> r("403 F", s": $M", J, L, C)(),
    "accented name"       -> r("403 F", s"X-\u00e9: $M", J, L, C)(),
    "chunk size"          -> r("403 F", K, J, C)(s"$M\r\nabc\r\n"),
    "chunk extension"     -> r("403 F", K, J, C)(s"2;$M\r\n{}\r\n0\r\n\r\n"),
    "long extension"      -> r("403 F", K, J, C)(s"2;${M * 100}\r\n{}\r\n0\r\n\r\n"),
    "chunk end"           -> r("403 F", K, J, C)(s"2\r\n{}$M\r\n0\r\n\r\n"),
    "short chunk"         -> r("403 F", K, J, C)(s"ff\r\n$M"),
    "ok chunk size"       -> r("200 OK", K, J, C)(s"$M\r\nabc\r\n"),
    "ok chunk end"        -> r("200 OK", K, J, C)(s"2\r\n{}$M\r\n0\r\n\r\n"),
    "ok huge chunk"       -> r("200 OK", K, J, C)(s"7fffffff\r\n$M"),
    "trailer headers"     -> r("403 F", K, J, C)(s"2\r\n{}\r\n0\r\nSet-Cookie: $M\r\nWWW-Authenticate: Basic $M @\r\n\r\n"),
    "trailer line"        -> r("403 F", K, J, C)(s"2\r\n{}\r\n0\r\n$M\r\n\r\n"),
    "short body"          -> r("403 F", J, "Content-Length: 500", C)(M),
    "short ok body"       -> r("200 OK", J, "Content-Length: 500", C)(M),
    "extra bytes"         -> r("403 F", J, L)(s"{}$M more\r\n\r\n"),
    "extra ok bytes"      -> r("200 OK", J, L)(s"{}$M more\r\n\r\n"),
    "a second reply"      -> (r("200 OK", J, L)() + r(s"403 $M", s"Set-Cookie: $M", J, L)()),
    "100 first"           -> (s"HTTP/1.1 100 $M\r\nX-B: $M\r\n\r\n" + r("403 F", J, L, C)()),
    "101"                 -> r(s"101 $M", s"Upgrade: $M", "Connection: upgrade")(M),
    "102 first"           -> (s"HTTP/1.1 102 $M\r\n\r\n" + r("403 F", J, L, C)()),
    "204 with a body"     -> r("204 N", L)(M),
    "304"                 -> r("304 N", s"ETag: $M")(M),
    "redirect"            -> r("302 F", s"Location: https://$M.example.test/$M", L, C)(),
    "redirect target"     -> r("302 F", s"Location: http://[$M", L, C)(),
    "cut head"            -> s"HTTP/1.1 403 F\r\nX-A: $M",
    "cut status line"     -> s"HTTP/1.1 403 $M",
    "bare line feeds"     -> s"HTTP/1.1 403 F\nX-A: $M\n\n{}",
    "ok body not JSON"    -> r("200 OK", J, "Content-Length: 12", C)(M),
    "ok charset"          -> r("200 OK", s"Content-Type: application/json; charset=$M", L, C)(),
    "ok content type"     -> r("200 OK", s"Content-Type: @@$M", L, C)(),
    "refused charset"     -> r("403 F", s"Content-Type: text/plain; charset=$M", L, C)()
  )

  private def url(host: String) = s"http://$host:${server.port}"

  private def token(): Any = {
    val client = new OAuthTokenClient(FakeOAuthServers.Loopback, FakeOAuthServers.Unblocked, Set("http"), 1.second)
    Await.result(client.fetch("c", ClientCredentialsSettings(url("token.fake.test"), "id", None, "body"), M), 20.seconds)
  }

  private lazy val driver: RestApiConnectorDriver = {
    val connector = Connector(ConnectorId("h"), user.id, "h", DataSourceKind.RestApi, url("api.fake.test"),
      """{"authType":"oauth2_client_credentials","clientCredentials":{"tokenUrl":"http://token.fake.test/x","clientId":"id","clientAuth":"basic"}}""",
      Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)
    val repo = new ConnectorRepository(null, null)(ec) {
      override def findByIdOwned(id: ConnectorId, u: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connector))
      override def findByIdInternal(id: ConnectorId): Future[Option[Connector]]                    = Future.successful(Some(connector))
    }
    val credentials = new ConnectorCredentialRepository(null, null)(ec) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some("other-secret"))
    }
    new RestApiConnectorDriver(connectorRepoOpt = Some(repo), credentialRepoOpt = Some(credentials), resolveHost = FakeOAuthServers.Loopback,
      isBlocked = FakeOAuthServers.Unblocked, requestTimeout = 1.second, connectionTestDeadline = 1.second,
      clientCredentials = Some(new ClientCredentialsTokens((_, _, _) => Future.successful(Right(FetchedToken(M, 1.hour))))(ec)))
  }

  private val config = RestApiConfig(connectorId = "h", endpoint = "/items")

  private val paths: Vector[() => Any] = Vector(
    () => token(),
    () => Await.result(driver.fetch(config, ConnectorResolveContext.Owned(user)), 20.seconds),
    () => Await.result(driver.fetch(config.copy(pagination = Some(RestPagination.Link())), 10, ConnectorResolveContext.Internal)(ec), 20.seconds),
    () => Await.result(driver.testConnection(config, ConnectorResolveContext.Owned(user))(ec), 20.seconds)
  )

  /** The `json` appender of the shipped `logback.xml`, filters and encoder included: the file is configured in a context of its own with its
   *  root pointed at that appender, so no environment variable is needed. */
  private lazy val jsonAppender: ConsoleAppender[ILoggingEvent] = {
    val xml = new String(getClass.getResourceAsStream("/logback.xml").readAllBytes(), UTF_8)
    xml should include("ref=\"${LOG_APPENDER}\"")
    val context      = new LoggerContext
    val configurator = new JoranConfigurator
    configurator.setContext(context)
    configurator.doConfigure(new ByteArrayInputStream(xml.replace("ref=\"${LOG_APPENDER}\"", "ref=\"json\"").getBytes(UTF_8)))
    context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("json").asInstanceOf[ConsoleAppender[ILoggingEvent]]
  }

  /** What the `json` appender writes while `body` runs, at the production level; Pekko's own lines arrive on another thread. */
  private def printed(body: => Unit): String = {
    val root  = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val out   = new ByteArrayOutputStream()
    val level = root.getLevel
    jsonAppender.setOutputStream(out)
    root.setLevel(Level.INFO)
    root.addAppender(jsonAppender)
    try { body; Thread.sleep(500) }
    finally { root.detachAppender(jsonAppender); root.setLevel(level) }
    out.toString(UTF_8)
  }

  "outbound replies" should {

    "never be quoted in the log, or in an answer, on any of the four paths" in {
      var answers = Vector.empty[String]
      val log = printed {
        for ((label, reply) <- shapes; path <- paths) {
          server.reply.set(reply)
          val answer = Try(path()).toString
          if (answer.contains(M.take(6))) answers :+= s"$label: ${answer.take(200)}"
        }
      }
      val hex = M.take(6).map(c => f"${c.toInt}%02X").mkString(" ")
      // Each path wrote its own failure line, so the log that is searched is the one they write to.
      Vector("OAuth token request failed", "REST source request failed", "REST connection test failed").foreach(line => log should include(line))
      // The connection test's excerpt of a refusing reply's body is redacted, not absent; it is searched with everything else.
      log.linesIterator.filter(l => l.contains(M.take(6)) || l.toUpperCase.contains(hex)).map(_.take(400)).toVector shouldBe empty
      answers shouldBe empty

      // No exception's message and no throwable, on any path: no line carries a stack trace, and a line about a failed request holds only
      // the host, the connector and exception class names.
      log.linesIterator.filter(_.contains("\"stack_trace\"")).map(_.take(400)).toVector shouldBe empty
      val failures = log.linesIterator.map(_.parseJson.asJsObject.fields("message")).collect { case JsString(message) => message }
        .filter(m => m.startsWith("REST source request failed") || (m.startsWith("REST connection test failed") && m.contains("exception=")))
        .toVector
      failures.map(_.takeWhile(_ != ':')).distinct should contain allOf ("REST source request failed", "REST connection test failed")
      val classesOnly = """REST (source request|connection test) failed: host=\S+( connector=\S+)? exception=[\w.$]+( causedBy=[\w.$,]+)?"""
      failures.filterNot(_.matches(classesOnly)) shouldBe empty
    }

    "leave every other line of the HTTP library and of Helio in the log" in {
      val log = printed {
        val library = LoggerFactory.getLogger("org.apache.pekko.actor.ActorSystemImpl")
        val stage   = "Error in stage [org.apache.pekko.http.impl.engine.client.OutgoingConnectionBlueprint$PrepareResponse]: x"
        library.error("Error in stage [x]: boom", new IllegalStateException("kept-1"))
        library.warn("kept-2")
        LoggerFactory.getLogger("com.helio.X").error("kept-3", new IllegalResponseException(new ErrorInfo("a", "")))
        library.error(stage + " gone-1", new IllegalResponseException(new ErrorInfo("a", "")))
        library.error(stage + " gone-2")
      }
      Vector("kept-1", "kept-2", "kept-3").foreach(line => log should include(line))
      log should not include "gone-"
    }
  }
}
