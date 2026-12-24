package com.helio.testsupport

import com.helio.infrastructure.ai._
import com.helio.infrastructure.storage.{FileSystem, LocalFileSystem}
import com.helio.testkit.TempDirectorySupport
import com.typesafe.config.{Config, ConfigFactory}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.{Assertions, Suite}
import org.apache.pekko.NotUsed
import org.apache.pekko.actor.{ActorSystem => ClassicActorSystem}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.settings.ServerSettings
import org.apache.pekko.pattern.after
import org.apache.pekko.stream.scaladsl.Source
import com.helio.api.http.{AuthDirectives, SessionCookies}
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2038: a model transport that answers after a delay on the ACTOR SYSTEM'S SCHEDULER (never `Thread.sleep` on a
 *  dispatcher thread) with one plain-text `end_turn` reply. No network, no billed call. `calls` counts model hops. */
final class DelayedReplyTransport(delay: FiniteDuration, reply: String)(implicit system: ActorSystem[_]) extends ClaudeTransport {
  val calls = new AtomicInteger(0)
  override def send(request: ClaudeApiRequest): Future[ClaudeApiResponse]            = Future.failed(new UnsupportedOperationException)
  override def stream(request: ClaudeApiRequest): Source[ClaudeStreamEvent, NotUsed] = throw new UnsupportedOperationException
  override def sendTool(request: ClaudeApiToolRequest): Future[ClaudeApiResponse] = {
    calls.incrementAndGet()
    val response = ClaudeApiResponse(
      id = "msg_slow", content = Seq(ClaudeApiContentBlock(blockType = "text", text = Some(reply))),
      stopReason = Some("end_turn"), usage = ClaudeApiUsage(10, 5), model = Some(request.model)
    )
    after(delay)(Future.successful(response))(system.classicSystem)
  }
}

/** HEL-2038: a REAL bound server (the route testkit enforces no request timeout, so it cannot prove one) over the real
 *  `ApiRoutes` with the real DB harness, run under an ActorSystem whose `pekko.http.server` timeouts the spec chooses.
 *  `serverConfigOverrides` is HOCON layered over the real `application.conf` (empty = the production config). */
trait ConverseSocketHarness extends AskApiHarness with TempDirectorySupport {
  this: Suite =>

  protected def serverConfigOverrides: String = ""

  protected def socketSystemName: String = "converse-socket"

  private lazy val socketFileRoot = newTempDir("helio-converse-socket")
  override protected def askFileSystem: FileSystem = new LocalFileSystem(socketFileRoot)(askEc)

  protected lazy val socketSystem: ActorSystem[Nothing] =
    ActorSystem[Nothing](Behaviors.empty[Nothing], socketSystemName, ConfigFactory.parseString(serverConfigOverrides).withFallback(ConfigFactory.load()): Config)

  override protected def apiSystem: ActorSystem[Nothing] = socketSystem
  override protected def harnessEc: ExecutionContext     = socketSystem.executionContext

  /** The `Origin` the tree's default `corsAllowedOrigins` admits. */
  protected val allowedOrigin = "http://localhost:5173"

  /** Production's `pekko.http.server.request-timeout`, for a binding that serves only a spec's setup calls (HEL-2251). */
  protected val setupRequestTimeout: FiniteDuration = 20.seconds

  /** How long a client waits for a setup call: longer than [[setupRequestTimeout]], so the server answers first. */
  protected val setupAwait: FiniteDuration = 30.seconds

  /** `requestTimeout` replaces the system's `pekko.http.server.request-timeout` for this one binding. */
  protected def bindApi(route: Route, requestTimeout: Option[FiniteDuration] = None): Http.ServerBinding = {
    implicit val classic: ClassicActorSystem = socketSystem.classicSystem
    val settings = requestTimeout.foldLeft(ServerSettings(classic))((s, t) => s.mapTimeouts(_.withRequestTimeout(t)))
    Await.result(Http().newServerAt("127.0.0.1", 0).withSettings(settings).bind(route), 20.seconds)
  }

  /** What the client received: status, every header (name -> value), body text and the wall time in ms. */
  protected final case class Wire(status: Int, headers: Vector[(String, String)], body: String, elapsedMs: Long) {
    def header(name: String): Option[String] = headers.collectFirst { case (n, v) if n.equalsIgnoreCase(name) => v }
    def json: JsValue                         = body.parseJson
  }

  protected def callApi(
      binding: Http.ServerBinding, method: HttpMethod, path: String, userId: String, body: Option[String], origin: Option[String] = Some(allowedOrigin)
  ): Future[Wire] = {
    implicit val classic: ClassicActorSystem = socketSystem.classicSystem
    implicit val ec: ExecutionContext        = socketSystem.executionContext
    val token = s"ask-token-$userId"
    askApiTokens = askApiTokens + (token -> userId)
    val base = HttpRequest(method, s"http://127.0.0.1:${binding.localAddress.getPort}$path")
      .addHeader(Cookie(SessionCookies.Name -> token))
      .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
    val withOrigin = origin.fold(base)(o => base.addHeader(RawHeader("Origin", o)))
    val req        = body.fold(withOrigin)(b => withOrigin.withEntity(HttpEntity(ContentTypes.`application/json`, b)))
    val started    = System.nanoTime()
    Http().singleRequest(req).flatMap { resp =>
      resp.entity.toStrict(30.seconds).map { e =>
        Wire(resp.status.intValue, resp.headers.map(h => h.name -> h.value).toVector, e.data.utf8String, (System.nanoTime() - started) / 1000000L)
      }
    }
  }

  /** The reply's JSON object; fails with the status and body otherwise, so a server timeout's text reads as one. */
  protected def jsonOf(wire: Wire, status: Int): JsObject =
    if (wire.status == status) wire.json.asJsObject else Assertions.fail(s"expected $status, got ${wire.status}: ${wire.body}")

  /** A setup call: give it a binding under [[setupRequestTimeout]], never one a spec measures a short timeout on. */
  protected def newConversation(binding: Http.ServerBinding, userId: String): String =
    jsonOf(Await.result(callApi(binding, HttpMethods.POST, "/api/assistant-conversations", userId, Some("{}")), setupAwait), 201)
      .fields("id").convertTo[String]

  protected def converse(
      binding: Http.ServerBinding, userId: String, conversationId: String, message: String, key: String,
      origin: Option[String] = Some(allowedOrigin)
  ): Future[Wire] =
    callApi(
      binding, HttpMethods.POST, s"/api/assistant-conversations/$conversationId/converse", userId,
      Some(JsObject("message" -> JsString(message), "idempotencyKey" -> JsString(key)).compactPrint),
      origin
    )
}
