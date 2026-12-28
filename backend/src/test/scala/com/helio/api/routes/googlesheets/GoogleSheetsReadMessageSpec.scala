package com.helio.api.routes.googlesheets

import com.helio.api.ApiRoutes
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{UserId, UserTier}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenWiring, GoogleTokenException}
import com.helio.services.pipelines.PipelineSchedulerService
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.FeatureFlagTestSupport
import com.helio.testsupport.twitch.Answer
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** What a Google Sheets read says when it fails, on every surface, through the real `ApiRoutes` and driver: the fixed text and its status
 *  reach preview, refresh, dry run, step preview, run, scheduled run and run history. Google is never called: the token client is a stub and
 *  the Sheets API is a local server. */
class GoogleSheetsReadMessageSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  private val Reconnect =
    "Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets in Add source, under Google Sheets"
  private val NotConnected = "Google Sheets is not connected. The source's owner can connect Google Sheets in Add source, under Google Sheets"
  private val Unavailable  = "Google Sheets is unavailable right now; try again shortly"
  private val EmptyHeader  = "The header cell 2 is empty"

  private val SpreadsheetId = "1SecretSheetId"
  private val Tab           = "PayrollTab"
  private val GoogleWords   = "GOOGLE-SAYS-NO"

  private val requests                    = new ConcurrentLinkedQueue[String]()
  @volatile private var sheetsMode        = "ok"
  private var binding: Http.ServerBinding = _
  private var sheetsBase: String          = _
  private var api: ApiRoutes                = _
  private var through: HttpRequest => Future[HttpResponse] = _

  private def reply(status: StatusCode, body: String): HttpResponse =
    HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, body))

  private def sheets(req: HttpRequest): Future[HttpResponse] = {
    requests.add(req.uri.path.toString)
    val sent = req.headers.find(_.lowercaseName == "authorization").fold("")(_.value)
    Future.successful(sheetsMode match {
      case "401"         => reply(StatusCodes.Unauthorized, s"""{"error":"$GoogleWords $sent $Tab"}""")
      case "403"         => reply(StatusCodes.Forbidden, s"""{"error":"$GoogleWords $sent"}""")
      case "emptyHeader" => reply(StatusCodes.OK, """{"values":[["name",""],["a",1]]}""")
      case _             => reply(StatusCodes.OK, """{"values":[["name","qty"],["a",1]]}""")
    })
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system.classicSystem).newServerAt("127.0.0.1", 0).bind(sheets _), 10.seconds)
    sheetsBase = s"http://127.0.0.1:${binding.localAddress.getPort}/v4"
    val ec = typedSystem.executionContext
    val wiring = GoogleSheetsTokenWiring.build(
      credentialRepo, grantRepo, stub, clock, FeatureFlagTestSupport.sheetsOn, _ => Future.successful(Some(UserTier.Free))
    )(ec)
    val loopbackAllowed = (host: String, addr: InetAddress) => host != "127.0.0.1" && ContentSourceSupport.isBlockedAddress(addr)
    val driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(new ConnectorRepository(ctx, credentialRepo)(ec)), credentialRepoOpt = Some(credentialRepo),
      isBlocked = loopbackAllowed, tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase
    )(typedSystem)
    api = buildApiRoutes(restDriver = Some(driver), apiBaseUrl = sheetsBase, tokenProvider = Some(wiring.provider), urlIsBlocked = loopbackAllowed)
    through = Route.toFunction(api.routes)(system.classicSystem)
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  // ---- HTTP ----

  private def send(method: HttpMethod, uri: String, body: Option[String] = None, session: String = sessionA): Answer = {
    val entity  = body.fold(HttpEntity.Empty: RequestEntity)(b => HttpEntity(ContentTypes.`application/json`, b))
    val request = HttpRequest(method, Uri(uri), entity = entity).addHeader(sessionCookie(session)).addHeader(csrfHeader)
    val ec = typedSystem.executionContext
    await(through(request).flatMap(res => res.entity.toStrict(20.seconds)(materializer).map { e =>
      Answer(res.status.intValue(), e.data.utf8String, res.headers.map(h => h.lowercaseName -> h.value).toMap)
    }(ec))(ec))
  }

  private def field(answer: Answer, name: String): String = {
    withClue(answer.body)(answer.json.fields.contains(name) shouldBe true)
    answer.json.fields(name).asInstanceOf[JsString].value
  }

  private def sql1[A](action: DBIO[A]): A = await(ctx.withSystemContext(action))

  // ---- set-up ----

  private final case class Rig(connectorId: String, sourceId: String, sourceName: String, pipelineId: String, stepId: String)

  private def parameters = JsObject("spreadsheetId" -> JsString(SpreadsheetId), "tab" -> JsString(Tab), "range" -> JsString("A1:B3"))

  private var rigs = 0

  private def connected(expiresInSeconds: Long = 3600): Unit = {
    await(grantRepo.storeGrant(
      UserId(userIdA), StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1,
      clock.now().plusSeconds(expiresInSeconds), GoogleSheetsScopes.Readonly
    ))
    ()
  }

  private def rig(): Rig = {
    stub.reset(); sheetsMode = "ok"; connected()
    rigs += 1
    val connector = send(HttpMethods.POST, "/api/connectors", Some(JsObject(
      "name" -> JsString(s"Sheets $rigs"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString(sheetsBase), "credential" -> JsString(""),
      "config" -> JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    ).compactPrint))
    withClue(connector.body)(connector.status shouldBe 201)
    val connectorId = field(connector, "id")
    val sourceName  = s"Ledger $rigs"
    val source = send(HttpMethods.POST, "/api/sources", Some(JsObject(
      "name" -> JsString(sourceName), "type" -> JsString("rest_api"),
      "config" -> JsObject("connectorId" -> JsString(connectorId), "parameters" -> parameters)
    ).compactPrint))
    withClue(source.body)(source.status shouldBe 201)
    withClue(source.body)(source.json.fields.get("fetchError").filter(_ != JsNull) shouldBe None)
    val sourceId = source.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
    val pipeline = send(HttpMethods.POST, "/api/pipelines", Some(JsObject(
      "name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId))),
      "steps" -> JsArray(JsObject("clientId" -> JsString("s1"), "type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(5)))),
      "outputs" -> JsArray(JsObject("nodeStepClientId" -> JsString("s1"), "kind" -> JsString("table"), "name" -> JsString("o")))
    ).compactPrint))
    withClue(pipeline.body)(pipeline.status shouldBe 201)
    val pipelineId = field(pipeline, "id")
    Rig(connectorId, sourceId, sourceName, pipelineId, sql1(sql"SELECT id FROM pipeline_steps WHERE pipeline_id = $pipelineId".as[String].head))
  }

  // ---- causes: each leaves the world so that the NEXT read fails that way ----

  private val revokedAtRefresh: () => Unit = () => {
    connected(expiresInSeconds = -1)
    stub.onRefresh = _ => Future.failed(GoogleTokenException(400, Some("invalid_grant")))
  }
  private val secondReadAfterRevoked: Rig => Unit = r => {
    revokedAtRefresh()
    send(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview").body should include(Reconnect)
    ()
  }
  private val refusedWithFreshToken: () => Unit = () => { connected(); sheetsMode = "401" }
  private val neverConnected: () => Unit        = () => { sql1(sqlu"DELETE FROM google_sheets_grants"); () }
  private val tokenEndpointDown: () => Unit = () => {
    connected(expiresInSeconds = -1)
    stub.onRefresh = _ => Future.failed(GoogleTokenException(500, None))
  }
  private val emptyHeaderCell: () => Unit = () => { connected(); sheetsMode = "emptyHeader" }

  // ---- surfaces ----

  private def surfaces(r: Rig, session: String = sessionA): Seq[(String, () => Answer)] = {
    val source = Seq(
      "preview" -> (() => send(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview", session = session)),
      "refresh" -> (() => send(HttpMethods.POST, s"/api/sources/${r.sourceId}/refresh", session = session))
    )
    val pipeline = Seq(
      "dry run"      -> (() => send(HttpMethods.POST, s"/api/pipelines/${r.pipelineId}/run?dry=true", session = session)),
      "step preview" -> (() => send(HttpMethods.GET, s"/api/pipelines/${r.pipelineId}/steps/${r.stepId}/preview", session = session)),
      "run"          -> (() => send(HttpMethods.POST, s"/api/pipelines/${r.pipelineId}/run", session = session))
    )
    // An editor of the pipeline has no access to the source itself.
    if (session == sessionA) source ++ pipeline else pipeline
  }

  private def leaksNothing(text: String): Unit = {
    Seq(StubGoogleTokenClient.AccessToken1, StubGoogleTokenClient.AccessToken2, StubGoogleTokenClient.RefreshToken1,
      SpreadsheetId, Tab, "127.0.0.1", GoogleWords).foreach(secret => text should not include secret)
    ()
  }

  private def summary(name: String, answer: Answer, message: String): String =
    s"$name: ${answer.status}${answer.headers.get("retry-after").fold("")(s => s" retry-after=$s")} " +
      (if (answer.body.contains(message)) "message" else answer.body)

  private def storedErrors(pipelineId: String): Seq[String] =
    sql1(sql"SELECT COALESCE(error_log, '') FROM pipeline_runs WHERE pipeline_id = $pipelineId AND status = 'failed'".as[String])

  /** Arms the cause before each surface, then compares every answer at once, so one failure shows all of them. */
  private def everySurface(r: Rig, message: String, status: Int, session: String = sessionA)(arm: Rig => Unit): Unit = {
    val retry = if (status == 503) " retry-after=10" else ""
    val got = surfaces(r, session).map { case (name, call) =>
      arm(r); requests.clear()
      val answer = call()
      withClue(s"$name read Google more than once: ")(requests.size should be <= 1)
      (summary(name, answer, message), answer.body)
    }
    got.map(_._1) shouldBe surfaces(r, session).map { case (name, _) => s"$name: $status$retry message" }
    got.foreach { case (name, body) => withClue(name)(leaksNothing(body)) }
    storedErrors(r.pipelineId) shouldBe Seq(s"""Source "${r.sourceName}": $message""")
    ()
  }

  "a Google Sheets read" should {
    "say to reconnect when the refresh is refused" in {
      everySurface(rig(), Reconnect, 422)(_ => revokedAtRefresh())
    }

    "say Google Sheets is not connected on the read after the revocation" in {
      everySurface(rig(), NotConnected, 422)(secondReadAfterRevoked)
    }

    "say to reconnect when Google answers 401 to a token that still looks valid, after one request" in {
      val r = rig()
      everySurface(r, Reconnect, 422)(_ => refusedWithFreshToken())
      refusedWithFreshToken()
      requests.clear()
      val infer = send(HttpMethods.POST, "/api/sources/infer",
        Some(JsObject("connectorId" -> JsString(r.connectorId), "parameters" -> parameters).compactPrint))
      summary("infer", infer, Reconnect) shouldBe "infer: 422 message"
      requests.size shouldBe 1
      requests.clear()
      val test = send(HttpMethods.POST, "/api/sources/test",
        Some(JsObject("connectorId" -> JsString(r.connectorId), "parameters" -> parameters).compactPrint))
      summary("connection test", test, Reconnect) shouldBe "connection test: 200 message"
      test.json.fields("ok") shouldBe JsFalse
      requests.size shouldBe 1
      leaksNothing(infer.body + test.body)
    }

    "say Google Sheets is not connected when the owner never connected" in {
      everySurface(rig(), NotConnected, 422)(_ => neverConnected())
    }

    "answer 503 with Retry-After when Google's token endpoint fails" in {
      val r = rig()
      everySurface(r, Unavailable, 503)(_ => tokenEndpointDown())
      // The sample read, once here rather than in `surfaces`: source fetches are limited to 30 per user per window.
      tokenEndpointDown()
      summary("sample", send(HttpMethods.GET, s"/api/data-sources/${r.sourceId}/sample"), Unavailable) shouldBe "sample: 503 retry-after=10 message"
    }

    "name the empty header cell" in {
      everySurface(rig(), EmptyHeader, 422)(_ => emptyHeaderCell())
    }

    "tell an editor of a shared pipeline the same text" in {
      val r = rig()
      val shared = send(HttpMethods.POST, s"/api/pipelines/${r.pipelineId}/permissions", Some(s"""{"granteeId":"$userIdB","role":"editor"}"""))
      withClue(shared.body)(shared.status shouldBe 201)
      everySurface(r, Reconnect, 422, sessionB)(_ => revokedAtRefresh())
    }

    "store the text of a scheduled run" in {
      val r = rig()
      val put = send(HttpMethods.PUT, s"/api/pipelines/${r.pipelineId}/schedule",
        Some("""{"kind":"cron","expression":"0 * * * *","timezone":"UTC"}"""))
      withClue(put.body)(put.status / 100 shouldBe 2)
      revokedAtRefresh()
      val ec             = typedSystem.executionContext
      val dataSourceRepo = new DataSourceRepository(ctx)(ec)
      val later          = new MutableClock(Instant.now().plusSeconds(86400))
      val scheduler = new PipelineSchedulerService(
        new PipelineScheduleRepository(ctx)(ec), new PipelineRepository(ctx, dataSourceRepo)(ec), new PipelineStepRepository(ctx)(ec),
        new PipelineRunRepository(ctx)(ec), api.pipelineRunService, later
      )(ec)
      // The first pass arms a new schedule's next fire time; the second, two hours on, is past it and runs the pipeline.
      await(scheduler.tick())
      later.set(later.now().plusSeconds(7200))
      await(scheduler.tick())
      storedErrors(r.pipelineId) shouldBe Seq(s"""Source "${r.sourceName}": $Reconnect""")
    }

    "keep a refusal that quotes Google out of a run" in {
      val r = rig()
      sheetsMode = "403"
      val preview = send(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview")
      preview.status shouldBe 502
      preview.body should include("HTTP 403")
      preview.body should not include StubGoogleTokenClient.AccessToken1
      val run = send(HttpMethods.POST, s"/api/pipelines/${r.pipelineId}/run")
      field(run, "message") shouldBe "Pipeline execution failed"
      storedErrors(r.pipelineId) shouldBe Seq("Pipeline execution failed")
    }
  }
}
