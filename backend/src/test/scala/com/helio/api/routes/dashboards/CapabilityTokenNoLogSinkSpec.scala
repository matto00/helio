package com.helio.api.routes.dashboards

import ch.qos.logback.classic.{Level, LoggerContext}
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.AppenderBase
import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, OAuthBindingCookie}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.OutputInsightApiHarness
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.event.Logging
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.{Logger, LoggerFactory}
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsString, JsonParser}

import java.nio.file.{Files, Paths}
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.ExecutionContext
import scala.jdk.CollectionConverters._

/** HEL-1861: the mechanical no-capability-in-any-log-sink guard for share tokens (query and header), OAuth
 *  `code`/`state` and connector completion tokens. It drives the REAL composed `ApiRoutes` tree with a logback
 *  appender on the root logger (every logger forced to `ALL`, `pekko.loglevel = DEBUG`), forces the top-level
 *  exception handler to run on the real routes, and fails when any captured event (message, arguments, MDC,
 *  key-values, throwable text) contains a canary or a token-shaped query value that is not masked.
 *
 *  Reach, stated plainly: a `ScalatestRouteTest` has no socket, so Pekko server-level logging of an unparseable
 *  request line, a proxy, a CDN and Cloud Run request logs are NOT covered. */
class CapabilityTokenNoLogSinkSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with OutputInsightApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def apiSystem: ActorSystem[Nothing] = typedSystem
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  override def testConfigSource: String = """pekko.loglevel = "DEBUG""""

  private val headerName: String =
    JsonParser(Files.readString(Paths.get("../shared-test-fixtures/share-token-header/header.json")))
      .asJsObject.fields("headerName").asInstanceOf[JsString].value

  private final class CaptureAppender extends AppenderBase[ILoggingEvent] {
    val events = new ConcurrentLinkedQueue[ILoggingEvent]()
    override protected def append(e: ILoggingEvent): Unit = { e.prepareForDeferredProcessing(); events.add(e) }
  }

  private val loggerContext               = LoggerFactory.getILoggerFactory.asInstanceOf[LoggerContext]
  private val appender                    = new CaptureAppender
  private var savedLevels: Map[String, Level] = Map.empty
  private var owner: String               = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    startInsightApi()
    owner = seedUser()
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

  private def drainBus(): Unit = {
    val sentinel = s"capability-guard-sentinel-${UUID.randomUUID()}"
    Logging(system, "CapabilityTokenNoLogSinkSpec").debug(sentinel)
    val deadline = System.nanoTime() + 15L * 1000000000L
    def seen     = appender.events.asScala.exists(_.getFormattedMessage.contains(sentinel))
    while (!seen && System.nanoTime() < deadline) Thread.sleep(25)
    withClue("the DEBUG sentinel never reached the logback appender (the capture is broken, not clean): ")(seen shouldBe true)
  }

  private def send(req: HttpRequest): (Int, String) = {
    var out = (0, "")
    req ~> api ~> check { out = (response.status.intValue, responseAs[String]) }
    out
  }

  private def get(uri: String, headers: (String, String)*): HttpRequest =
    headers.foldLeft(HttpRequest(HttpMethods.GET, uri))((r, h) => r.addHeader(RawHeader(h._1, h._2)))

  private def seedSharedDashboard(): (String, String) = {
    val dashId = newId()
    awaitDb(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($dashId, 'Dash', $owner, now(), now(),
                     '{"background":"transparent","gridBackground":"transparent"}',
                     '{"lg":[],"md":[],"sm":[],"xs":[]}', ${owner}::uuid)"""
    ))
    val token = "cap-share-" + newId()
    awaitDb(db.run(sqlu"""INSERT INTO share_tokens (dashboard_id, user_id, token_hash) VALUES ($dashId, ${owner}::uuid, ${TokenHashing.sha256Hex(token)})"""))
    (dashId, token)
  }

  /** A panel whose stored `appearance` is valid JSON of the wrong shape: reading it throws inside the route's future. */
  private def seedUndecodablePanel(dashId: String): String = {
    val panelId = newId()
    awaitDb(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
             VALUES ($panelId, $dashId, 'P', $owner, now(), now(), '"not-an-object"', 'markdown', ${owner}::uuid)"""
    ))
    panelId
  }

  private val Mask = "(token|code|state)=([^&\\s\"'}\\]]*)".r

  "No capability value (share token, OAuth code/state, completion token)" should {
    "reach a log event when the top-level exception handler runs on the real tree" in {
      val (dashId, shareToken) = seedSharedDashboard()
      val oauthCode            = "canary-oauth-code-" + newId()
      val oauthState           = "canary-oauth-state-" + newId()
      val unknownToken         = "canary-unknown-share-" + newId()
      val completion           = "canary-completion-" + newId()
      // HEL-1857: a well-formed binding cookie, so the NUL state still reaches the callback's DELETE (a cookieless request
      // is now a plain 400 and would never reach the top-level handler this guard forces). Its nonce is also a canary.
      val bindingNonce         = "canary-oauth-binding-" + newId()
      val canaries             = Seq(shareToken, oauthCode, oauthState, unknownToken, completion, bindingNonce)

      appender.events.clear()
      // Success and 404 on the public routes, token in the query and in the header.
      val ok   = send(get(s"/api/dashboards/$dashId/panels?token=$shareToken"))
      withClue(s"body ${ok._2}: ")(ok._1 shouldBe 200)
      send(get(s"/api/dashboards/$dashId/panels?token=$unknownToken"))._1 shouldBe 404
      send(get(s"/api/dashboards/$dashId/panels", headerName -> shareToken))
      send(get(s"/api/dashboards/$dashId/panels", headerName -> unknownToken))

      val badPanel = seedUndecodablePanel(dashId)
      // Forced exceptions: a panel whose stored appearance cannot be decoded makes the read throw inside the route's future.
      val forced = Seq(
        get(s"/api/dashboards/$dashId/panels?token=$shareToken"),
        get(s"/api/dashboards/$dashId/panels", headerName -> shareToken),
        get(s"/api/dashboards/$dashId/panels/$badPanel/rows?token=$shareToken&limit=5"),
        get(s"/api/dashboards/$dashId/panels/$badPanel/rows", headerName -> shareToken),
        get(s"/api/dashboards/$dashId/panels/$badPanel/history?token=$shareToken"),
        get(s"/api/dashboards/$dashId/panels/$badPanel/insight", headerName -> shareToken),
        // OAuth callback: the state lookup fails (NUL byte) and reaches the top-level handler.
        get(s"/api/auth/google/callback?code=$oauthCode&state=$oauthState%00").addHeader(Cookie(OAuthBindingCookie.Name -> bindingNonce))
      )
      forced.foreach(r => send(r))
      // Rejection case, NOT a forced exception: a completion token in a query string on a POST-only route is a 405 that
      // never reaches the exception handler; it is still scanned for the canary below.
      send(get(s"/api/connectors/completion/lookup?token=$completion&x=1"))
      // Completion tokens in bodies (their legitimate transport) through the same tree.
      send(
        HttpRequest(HttpMethods.POST, "/api/connectors/completion/lookup")
          .withEntity(ContentTypes.`application/json`, s"""{"token":"$completion"}""")
          .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
      )
      drainBus()

      val events = appender.events.asScala.toSeq
      val texts  = events.map(eventText)
      // Non-vacuity (per forced request): each forced request's own path must have produced a handler line, so no
      // forced path can silently stop reaching `TopLevelErrorHandlers` while the guard stays green.
      val handlerLines = events.map(_.getFormattedMessage).filter(_.startsWith("Unhandled exception evaluating GET "))
      // Exact path match (never a substring): `/panels` must not be satisfied by a `/panels/<id>/rows` line. The renderer's
      // output is `GET <path>?...`; the pre-redaction form carried `http://host` before the path, which is dropped here.
      val handlerPaths = handlerLines.map(_.stripPrefix("Unhandled exception evaluating GET ").takeWhile(_ != '?')).map(_.replaceFirst("^https?://[^/]*", ""))
      forced.groupBy(_.uri.path.toString).foreach { case (p, reqs) =>
        withClue(s"handler lines for $p (need ${reqs.size}) in ${handlerLines}: ")(handlerPaths.count(_ == p) should be >= reqs.size)
      }
      withClue(s"the OAuth callback handler line in ${handlerLines}: ")(handlerPaths.contains("/api/auth/google/callback") shouldBe true)

      // The ONE labelled exemption: `slick.*` events BELOW INFO (DEBUG/TRACE statement tracing, off at the production root
      // level INFO). They print every bind parameter, so the single-use OAuth `state` that the callback's own DELETE binds
      // appears there when DEBUG is forced on. A `slick.*` event at INFO or above is NOT exempt, and every other canary is
      // scanned in every event, `slick.*` included.
      val slickExempt = Set(oauthState)
      val scanned     = events.zip(texts)
      canaries.foreach { c =>
        val pool = if (slickExempt(c)) scanned.filterNot { case (e, _) => e.getLoggerName.startsWith("slick.") && !e.getLevel.isGreaterOrEqual(Level.INFO) } else scanned
        withClue(s"a log event contains the capability $c: ")(pool.map(_._2).find(_.contains(c)) shouldBe None)
      }
      texts.foreach { t =>
        Mask.findAllMatchIn(t).foreach { m =>
          withClue(s"an unmasked token-shaped query value `${m.matched}`: ")(m.group(2) should (be("<redacted>") or be("")))
        }
      }
    }
  }
}
