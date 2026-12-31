package com.helio.api.routes.googlesheets

import com.helio.api.ApiRoutes
import com.helio.domain.connectors.{LargeReadGate, RestApiConnectorDriver, RestRetryTiming}
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.model.{UserId, UserTier}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenWiring, GoogleTokenException}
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
import java.util.concurrent.ConcurrentLinkedQueue
import scala.collection.mutable.ListBuffer
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future, Promise}

/** A Google Sheets source read through the real `ApiRoutes` and driver, shared by the specs of what a read says when it fails. Google is
 *  never called: the token client is a stub and the Sheets API is a local server on a port of its own. */
trait GoogleSheetsReadFixture extends GoogleSheetsGrantFixture { this: AnyWordSpec with Matchers =>

  protected val Where        = "on the source's page, under Sources"
  protected val Reconnect    = s"Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets $Where"
  protected val NotConnected = s"Google Sheets is not connected. The source's owner can connect Google Sheets $Where"

  protected val SpreadsheetId = "1SecretSheetId"
  protected val Tab           = "PayrollTab"
  protected val ColumnName    = "SecretSalaryColumn"
  protected val GoogleWords   = "GOOGLE-SAYS-NO"

  protected val requests                    = new ConcurrentLinkedQueue[String]()
  @volatile protected var sheetsMode        = "ok"
  private var binding: Http.ServerBinding   = _
  protected var sheetsBase: String          = _
  protected var api: ApiRoutes              = _
  private var through: HttpRequest => Future[HttpResponse] = _

  private def reply(status: StatusCode, body: String): HttpResponse =
    HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, body))

  /** How many `401 together` requests are held before they are all refused at once. */
  @volatile protected var together: Int = 1
  private val held                      = ListBuffer.empty[() => Unit]

  private def refusedTogether(refusal: String): Future[HttpResponse] = held.synchronized {
    val answer = Promise[HttpResponse]()
    held += (() => { answer.success(reply(StatusCodes.Unauthorized, refusal)); () })
    if (held.size >= together) { held.foreach(_.apply()); held.clear() }
    answer.future
  }

  private def sheets(req: HttpRequest): Future[HttpResponse] = {
    requests.add(req.uri.path.toString)
    val sent    = req.headers.find(_.lowercaseName == "authorization").fold("")(_.value)
    val refusal = s"""{"error":"$GoogleWords $sent $Tab"}"""
    if (sheetsMode == "401 together") refusedTogether(refusal)
    else Future.successful(sheetsMode match {
      // Only the first owner's token is refused: another owner's read works meanwhile.
      case "401 for the first owner" if sent.contains(StubGoogleTokenClient.AccessToken1) => reply(StatusCodes.Unauthorized, refusal)
      case "400" => reply(StatusCodes.BadRequest, refusal)
      case "401" => reply(StatusCodes.Unauthorized, refusal)
      case "403" => reply(StatusCodes.Forbidden, refusal)
      case "404" => reply(StatusCodes.NotFound, refusal)
      case "409" => reply(StatusCodes.Conflict, refusal)
      case "429" => reply(StatusCodes.TooManyRequests, refusal)
      case "500" => reply(StatusCodes.InternalServerError, refusal)
      case "503" => reply(StatusCodes.ServiceUnavailable, refusal)
      // The owner reconnects while this request is on its way, so the refused token is no longer the stored one.
      case "401 after a reconnect" =>
        connect("reconnected-access-token", "reconnected-refresh-token", 3600)
        reply(StatusCodes.Unauthorized, refusal)
      case "dupHeader"   => reply(StatusCodes.OK, s"""{"values":[["$ColumnName","qty","$ColumnName"],["a",1,2]]}""")
      case "emptyHeader" => reply(StatusCodes.OK, """{"values":[["name",""],["a",1]]}""")
      case _             => reply(StatusCodes.OK, """{"values":[["name","qty"],["a",1]]}""")
    })
  }

  /** A fresh route tree over a real driver, so each set-up starts with a full source-fetch allowance. */
  protected def readRoutes(
      flags: FeatureFlagResolver = FeatureFlagTestSupport.sheetsOn,
      largeReadGate: LargeReadGate = LargeReadGate.shared,
      retryTiming: Option[RestRetryTiming] = None
  ): ApiRoutes = {
    val ec = typedSystem.executionContext
    val wiring = GoogleSheetsTokenWiring.build(
      credentialRepo, grantRepo, stub, clock, flags, _ => Future.successful(Some(UserTier.Free))
    )(ec)
    val loopbackAllowed = (host: String, addr: InetAddress) => host != "127.0.0.1" && ContentSourceSupport.isBlockedAddress(addr)
    val driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(new ConnectorRepository(ctx, credentialRepo)(ec)), credentialRepoOpt = Some(credentialRepo),
      isBlocked = loopbackAllowed, tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase, 
      largeReadGate = largeReadGate, retryTiming = retryTiming
    )(typedSystem)
    buildApiRoutes(
      flags = flags, restDriver = Some(driver), apiBaseUrl = sheetsBase, tokenProvider = Some(wiring.provider), urlIsBlocked = loopbackAllowed
    )
  }

  protected def serve(routes: ApiRoutes): Unit = {
    api = routes
    through = Route.toFunction(routes.routes)(system.classicSystem)
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system.classicSystem).newServerAt("127.0.0.1", 0).bind(sheets _), 10.seconds)
    sheetsBase = s"http://127.0.0.1:${binding.localAddress.getPort}/v4"
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  // ---- HTTP ----

  protected def send(method: HttpMethod, uri: String, body: Option[String] = None, session: String = sessionA): Answer =
    await(sendAsync(method, uri, body, session))

  protected def sendAsync(method: HttpMethod, uri: String, body: Option[String] = None, session: String = sessionA): Future[Answer] = {
    val entity  = body.fold(HttpEntity.Empty: RequestEntity)(b => HttpEntity(ContentTypes.`application/json`, b))
    val request = HttpRequest(method, Uri(uri), entity = entity).addHeader(sessionCookie(session)).addHeader(csrfHeader)
    val ec      = typedSystem.executionContext
    through(request).flatMap(res => res.entity.toStrict(20.seconds)(materializer).map { e =>
      Answer(res.status.intValue(), e.data.utf8String, res.headers.map(h => h.lowercaseName -> h.value).toMap)
    }(ec))(ec)
  }

  protected def field(answer: Answer, name: String): String = {
    withClue(answer.body)(answer.json.fields.contains(name) shouldBe true)
    answer.json.fields(name).asInstanceOf[JsString].value
  }

  protected def sql1[A](action: DBIO[A]): A = await(ctx.withSystemContext(action))

  // ---- set-up ----

  protected final case class Rig(connectorId: String, sourceId: String, sourceName: String, pipelineId: String, stepId: String)

  protected def parameters: JsObject = JsObject("spreadsheetId" -> JsString(SpreadsheetId), "tab" -> JsString(Tab), "range" -> JsString("A1:B3"))

  private var rigs = 0

  private def connect(access: String, refresh: String, expiresInSeconds: Long): Unit = {
    await(grantRepo.storeGrant(UserId(userIdA), refresh, access, clock.now().plusSeconds(expiresInSeconds), GoogleSheetsScopes.Readonly))
    ()
  }

  protected def connected(expiresInSeconds: Long = 3600): Unit =
    connect(StubGoogleTokenClient.AccessToken1, StubGoogleTokenClient.RefreshToken1, expiresInSeconds)

  /** `/api/sources/infer` or `/api/sources/test` on the rig's Connector. */
  protected def draft(route: String, connectorId: String): Answer =
    send(HttpMethods.POST, s"/api/sources/$route",
      Some(JsObject("connectorId" -> JsString(connectorId), "parameters" -> parameters).compactPrint))

  protected def createSource(connectorId: String, name: String): Answer =
    send(HttpMethods.POST, "/api/sources", Some(JsObject(
      "name" -> JsString(name), "type" -> JsString("rest_api"),
      "config" -> JsObject("connectorId" -> JsString(connectorId), "parameters" -> parameters)
    ).compactPrint))

  /** A source that may read past the server's default body limit, so its reads take the one large-read permit; the caller's own Connector. */
  protected def largeSource(session: String): String = {
    val connector = send(HttpMethods.POST, "/api/connectors", Some(JsObject(
      "name" -> JsString(s"Large $session"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString(sheetsBase), "credential" -> JsString(""),
      "config" -> JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    ).compactPrint), session)
    withClue(connector.body)(connector.status shouldBe 201)
    val source = send(HttpMethods.POST, "/api/sources", Some(JsObject(
      "name" -> JsString("Large"), "type" -> JsString("rest_api"),
      "config" -> JsObject("connectorId" -> JsString(field(connector, "id")), "parameters" -> parameters, "maxResponseBytes" -> JsNumber(16777216))
    ).compactPrint), session)
    withClue(source.body)(source.status shouldBe 201)
    source.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
  }

  /** The second user's own grant, with tokens the first user never holds. */
  protected def secondOwnerConnected(): Unit = {
    await(grantRepo.storeGrant(UserId(userIdB), "other-refresh-token", "other-access-token", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
    ()
  }

  protected def rig(): Rig = {
    stub.reset(); sheetsMode = "ok"; connected()
    serve(readRoutes())
    rigs += 1
    val connector = send(HttpMethods.POST, "/api/connectors", Some(JsObject(
      "name" -> JsString(s"Sheets $rigs"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString(sheetsBase), "credential" -> JsString(""),
      "config" -> JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    ).compactPrint))
    withClue(connector.body)(connector.status shouldBe 201)
    val connectorId = field(connector, "id")
    val sourceName  = s"Ledger $rigs"
    val source      = createSource(connectorId, sourceName)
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

  protected def shareWithEditorB(r: Rig): Unit = {
    val shared = send(HttpMethods.POST, s"/api/pipelines/${r.pipelineId}/permissions", Some(s"""{"granteeId":"$userIdB","role":"editor"}"""))
    withClue(shared.body)(shared.status shouldBe 201)
    ()
  }

  protected def invalidGrant(): Unit = stub.onRefresh = _ => Future.failed(GoogleTokenException(400, Some("invalid_grant")))

  // ---- surfaces ----

  private def surfaces(r: Rig, session: String): Seq[(String, () => Answer)] = {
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

  protected def leaksNothing(text: String): Unit = {
    Seq(StubGoogleTokenClient.AccessToken1, StubGoogleTokenClient.AccessToken2, StubGoogleTokenClient.RefreshToken1,
      SpreadsheetId, Tab, ColumnName, "127.0.0.1", GoogleWords).foreach(secret => text should not include secret)
    ()
  }

  protected def summary(name: String, answer: Answer, message: String): String =
    s"$name: ${answer.status}${answer.headers.get("retry-after").fold("")(s => s" retry-after=$s")} " +
      (if (answer.body.contains(message)) "message" else answer.body)

  protected def storedErrors(pipelineId: String): Seq[String] =
    sql1(sql"SELECT COALESCE(error_log, '') FROM pipeline_runs WHERE pipeline_id = $pipelineId AND status = 'failed'".as[String])

  /** Arms the cause before each surface, then compares every answer at once, so one failure shows all of them. A surface reads Google at
   *  most once, unless `sent` names how often it does. */
  protected def everySurface(r: Rig, message: String, status: Int, session: String = sessionA, sent: Map[String, Int] = Map.empty)(
      arm: Rig => Unit
  ): Unit = {
    val retry = if (status == 503) " retry-after=10" else ""
    val got = surfaces(r, session).map { case (name, call) =>
      arm(r); requests.clear()
      val answer = call()
      sent.get(name) match {
        case Some(times) => withClue(s"requests of $name: ")(requests.size shouldBe times)
        case None        => withClue(s"$name read Google more than once: ")(requests.size should be <= 1)
      }
      (summary(name, answer, message), answer.body)
    }
    got.map(_._1) shouldBe surfaces(r, session).map { case (name, _) => s"$name: $status$retry message" }
    got.foreach { case (name, body) => withClue(name)(leaksNothing(body)) }
    storedErrors(r.pipelineId) shouldBe Seq(s"""Source "${r.sourceName}": $message""")
    ()
  }
}
