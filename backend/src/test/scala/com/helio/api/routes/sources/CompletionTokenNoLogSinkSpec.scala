package com.helio.api.routes.sources

import ch.qos.logback.classic.{Level, LoggerContext}
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.AppenderBase
import com.helio.api.JsonProtocols
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.CompletionTokenApiFixture
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.event.Logging
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.{Logger, LoggerFactory}
import spray.json._

import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters._

/** HEL-1010: the mechanical no-token-in-any-log-sink and no-token-in-any-URI guard for the connector completion
 *  token. It drives the REAL composed `ApiRoutes` tree (so any future wrapping directive, e.g. an access log or request
 *  tracing, is inside the test) with a logback appender on the root logger and the root plus every logger already in
 *  the context forced to `ALL` (restored after), and with `pekko.loglevel = DEBUG` so Pekko's own Debug events (Pekko
 *  HTTP's `logRequest`/`logRequestResult`) reach logback instead of being cut by the application's `INFO`.
 *
 *  Reach, stated plainly: this is a `ScalatestRouteTest` (no socket), so server-level network-byte logging
 *  (`pekko.http.server.log-unencrypted-network-bytes`, off by default) and anything outside the application process
 *  (a proxy, a CDN, Cloud Run request logs) are NOT covered; those are exactly why no token may be in a URI or
 *  `Referer` (the e2e `hel1010-completion-token-transport.spec.ts` covers what the page sends).
 *
 *  Two request groups, judged separately:
 *   - body group (the legitimate shapes: live / unknown / expired / consumed / superseded / empty tokens on both
 *     operations, plus truncated-JSON, non-JSON and wrong-typed bodies): no log event and no RESPONSE body contains
 *     any of their tokens or the credential;
 *   - query probes (their own distinct live tokens in a query string): only judged by "not honoured", never by the log
 *     assertion (a URI the client never sends is not the property, and including it would ban ordinary access logging). */
class CompletionTokenNoLogSinkSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with CompletionTokenApiFixture
    with BeforeAndAfterAll {

  /** Overridden in the M3-without-override control run only. */
  protected def pekkoLogLevel: String = "DEBUG"

  /** Overridden by the M3 / M3c mutation runs, which wrap the real tree in a Pekko HTTP access log. */
  protected def wrapRoutes(route: Route): Route = route

  override def testConfigSource: String = s"""pekko.loglevel = "$pekkoLogLevel""""

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def apiSystem: ActorSystem[Nothing]          = typedSystem
  protected def harnessEc                                = typedSystem.executionContext

  private final class CaptureAppender extends AppenderBase[ILoggingEvent] {
    val events = new ConcurrentLinkedQueue[ILoggingEvent]()
    override protected def append(e: ILoggingEvent): Unit = { e.prepareForDeferredProcessing(); events.add(e) }
  }

  private val loggerContext = LoggerFactory.getILoggerFactory.asInstanceOf[LoggerContext]
  private val appender      = new CaptureAppender
  private var savedLevels: Map[String, Level] = Map.empty
  private var ownerId: String                 = _

  override def beforeAll(): Unit = {
    startInsightApi()
    ownerId = seedUser()
    // Capture everything: root AND every logger already created, so a future `<logger level=...>` cannot cap the guard.
    savedLevels = loggerContext.getLoggerList.asScala.map(l => l.getName -> l.getLevel).toMap
    loggerContext.getLoggerList.asScala.foreach(_.setLevel(Level.ALL))
    appender.setContext(loggerContext)
    appender.start()
    loggerContext.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(appender)
  }

  override def afterAll(): Unit = {
    loggerContext.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(appender)
    appender.stop()
    loggerContext.getLoggerList.asScala.foreach(l => l.setLevel(savedLevels.getOrElse(l.getName, null)))
    stopHarness()
    super.afterAll()
  }

  private def eventText(e: ILoggingEvent): String = {
    val args = Option(e.getArgumentArray).map(_.map(String.valueOf).mkString("\n")).getOrElse("")
    val mdc  = e.getMDCPropertyMap.asScala.values.mkString("\n")
    val kvs  = Option(e.getKeyValuePairs).map(_.asScala.map(kv => s"${kv.key}=${kv.value}").mkString("\n")).getOrElse("")
    val thr  = Option(e.getThrowableProxy).map(ThrowableProxyUtil.asString).getOrElse("")
    Seq(e.getFormattedMessage, e.getMessage, e.getLoggerName, e.getThreadName, args, mdc, kvs, thr).mkString("\n")
  }

  /** Sends `sentinel` through the CLASSIC event bus (the typed `ActorSystem.log` is a synchronous slf4j logger that
   *  bypasses the bus) and waits until the appender holds it: only a bus-routed event proves the asynchronous
   *  Slf4jLogger actor has drained everything sent before it. */
  private def drainBus(): Unit = {
    val sentinel = s"completion-guard-sentinel-${UUID.randomUUID()}"
    Logging(system, "CompletionTokenNoLogSinkSpec").debug(sentinel)
    val deadline = System.nanoTime() + 15L * 1000000000L
    def seen     = appender.events.asScala.exists(_.getFormattedMessage.contains(sentinel))
    while (!seen && System.nanoTime() < deadline) Thread.sleep(25)
    withClue("the DEBUG sentinel never reached the logback appender (the capture is broken, not clean): ")(seen shouldBe true)
  }

  private def status(req: HttpRequest): (Int, String) = {
    var out = (0, "")
    req ~> wrapRoutes(api) ~> check { out = (response.status.intValue, responseAs[String]) }
    out
  }

  private def tokenBody(t: String, credential: Option[String] = None): String =
    JsObject((Seq("token" -> JsString(t)) ++ credential.map(c => "credential" -> JsString(c))).toMap).compactPrint

  "A completion token" should {
    "never reach a log event or a response body in any outcome of lookup or submit, at every log level" in {
      val credential = "cred-" + UUID.randomUUID()
      val live       = mintToken(pendingConnector(ownerId))
      val liveSubmit = mintToken(pendingConnector(ownerId))
      val expired    = mintToken(pendingConnector(ownerId), Instant.now().minusSeconds(60))
      val doneC      = pendingConnector(ownerId)
      val consumed   = mintToken(doneC)
      completeDirectly(doneC)
      val supC       = pendingConnector(ownerId)
      val superseded = mintToken(supC)
      mintToken(supC)
      val unknown    = "unknown-" + UUID.randomUUID()
      val tokens     = Seq(live, liveSubmit, expired, consumed, superseded, unknown)

      val malformedTokens = Seq("trunc-" + UUID.randomUUID(), "plain-" + UUID.randomUUID(), "typed-" + UUID.randomUUID())
      val malformed = for {
        path <- Seq(LookupPath, SubmitPath)
        (t, body) <- Seq(
          malformedTokens(0) -> s"""{"token":"${malformedTokens(0)}"""",
          malformedTokens(1) -> s"token=${malformedTokens(1)}",
          malformedTokens(2) -> s"""{"token":"${malformedTokens(2)}","credential":123}"""
        )
      } yield (path, t, body)

      appender.events.clear()
      var bodies = Vector.empty[(String, String)]
      def send(label: String, req: HttpRequest): Unit = bodies :+= (label -> status(req)._2)
      tokens.foreach(t => send(s"lookup $t", postRaw(LookupPath, tokenBody(t))))
      send("lookup empty", postRaw(LookupPath, tokenBody("")))
      tokens.foreach(t => send(s"submit $t", postRaw(SubmitPath, tokenBody(t, Some(credential)))))
      // Anonymous AND signed in: a signed-in caller passes `authenticate`, so a malformed-body rejection reaches the
      // top-level rejection handler (an anonymous one is answered 401 first and never gets that far).
      malformed.foreach { case (path, t, body) =>
        send(s"malformed $path $t", postRaw(path, body))
        send(s"malformed signed-in $path $t", authed(postRaw(path, body), ownerId))
      }
      drainBus()

      // Positive controls: the capture works (the bus sentinel arrived in drainBus) AND saw other DEBUG events, so a
      // capture that only ever sees the sentinel cannot pass vacuously.
      val debugEvents = appender.events.asScala.filter(_.getLevel.toInt <= Level.DEBUG.toInt).toSeq
      withClue("expected DEBUG events besides the sentinel: ")(debugEvents.count(!_.getFormattedMessage.startsWith("completion-guard-sentinel")) should be > 0)
      // Each leak channel is a real one: a signed-in truncated-submit-body refusal is a 400 (so the response path is exercised).
      status(authed(postRaw(SubmitPath, malformed(3)._3), ownerId))._1 shouldBe 400

      val sensitive = tokens ++ malformedTokens :+ credential
      val texts     = appender.events.asScala.map(eventText).toSeq
      sensitive.foreach { s =>
        withClue(s"a log event contains the sensitive value $s: ") {
          texts.find(_.contains(s)) shouldBe None
        }
        withClue(s"a response body contains the sensitive value $s: ") {
          bodies.find(_._2.contains(s)) shouldBe None
        }
      }
    }

    "never be honoured from a query string on any completion route" in {
      def probe(label: String)(uri: String, mk: String => HttpRequest, expect: Option[Int]): Unit = {
        val c   = pendingConnector(ownerId)
        val tok = mintToken(c)
        val (code, body) = status(mk(uri.replace("TOKEN", tok)))
        withClue(s"[$label] status $code body $body: ") {
          code should not be 200
          body should not include "authType"
          expect.foreach(code shouldBe _)
        }
        withClue(s"[$label] the probe's Connector was completed: ")(stillPending(c) shouldBe true)
      }
      probe("GET removed route")(s"$SubmitPath?token=TOKEN", getReq, Some(401))
      probe("GET lookup path")(s"$LookupPath?token=TOKEN", getReq, Some(401))
      probe("POST lookup, query token, empty object")(s"$LookupPath?token=TOKEN", postRaw(_, "{}"), Some(400))
      probe("POST lookup, query token, no body")(s"$LookupPath?token=TOKEN", u => postRaw(u, ""), Some(400))
      probe("POST submit, query token, credential only")(s"$SubmitPath?token=TOKEN", postRaw(_, """{"credential":"c-1010"}"""), Some(400))
    }
  }

}
