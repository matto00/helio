package com.helio.api.http

import com.helio.api.{ApiRoutes, JsonProtocols}
import com.helio.api.protocols.dashboards.{DashboardAppearancePayload, DashboardLayoutPayload, DashboardSnapshotDashboardEntry, DashboardSnapshotPanelEntry, DashboardSnapshotPayload}
import com.helio.api.protocols.panels.PanelAppearancePayload
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.CompletionTokenApiFixture
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID
import scala.concurrent.Future

/** HEL-1924: a malformed or wrongly-typed JSON body must never be echoed back in a 400's body OR headers.
 *
 *  Drives the REAL composed `ApiRoutes` tree (embedded Postgres, the harness shape of `CompletionTokenNoLogSinkSpec`). Every
 *  request carries a distinct marker, sent (a) in a truncated body and (b) as the value of a wrongly-typed field, over one
 *  route per body-decode mechanism: session `entity(as[T])`, anonymous, PAT bearer, optional-auth completion,
 *  `Try(json.convertTo[X])` catch sites, `Left(d.getMessage)` helpers, RequestValidation, hand-rolled decoders,
 *  multipart `values`, `entity(as[String])` and NDJSON. */
class MalformedBodyNoEchoSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with CompletionTokenApiFixture
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def apiSystem: ActorSystem[Nothing]          = typedSystem
  protected def harnessEc                                = typedSystem.executionContext

  private var ownerId: String       = _
  private var patApi: Route         = _
  private var patToken: String      = _
  private var dashboardId: String   = _
  private var markdownPanel: String = _
  private var pipelineId: String    = _
  private var outputId: String      = _

  private val noFs: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit] = Future.successful(())
    def read(path: String): Future[Array[Byte]]                = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                     = Future.successful(())
    def exists(path: String): Future[Boolean]                  = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  private def csrf = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  private def sessionReq(method: HttpMethod, uri: String, body: String): HttpRequest =
    authed(HttpRequest(method, uri).withEntity(ContentTypes.`application/json`, body), ownerId)

  private def run(route: Route, req: HttpRequest): (StatusCode, String, String) = {
    var out: (StatusCode, String, String) = (StatusCodes.OK, "", "")
    req ~> route ~> check {
      val hs = response.headers.map(h => s"${h.name}: ${h.value}").mkString("\n") + "\n" + response.entity.contentType.toString
      out = (response.status, responseAs[String], hs)
    }
    out
  }

  override def beforeAll(): Unit = {
    startInsightApi()
    ownerId = seedUser()
    val pat = {
      val sessions = new UserSessionRepository {
        override def findValidSession(t: String): Future[Option[AuthenticatedUser]] =
          Future.successful(tokens.get(t).map(uid => AuthenticatedUser(UserId(uid))))
      }
      new ApiRoutes(
        dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, noFs, new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP")))),
        new UserRepository(db)(harnessEc), sessions, new UserPreferenceRepository(db)(harnessEc), pipelineRepo, stepRepo,
        new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(harnessEc),
        apiTokenRepo = new ApiTokenRepository(ctx)(harnessEc), dbContext = ctx
      ).routes
    }
    patApi = pat
    val (_, tokBody, _) = run(patApi, sessionReq(HttpMethods.POST, "/api/tokens", """{"name":"hel1924"}"""))
    patToken = tokBody.parseJson.asJsObject.fields("token").convertTo[String]
    val (_, dBody, _) = run(api, sessionReq(HttpMethods.POST, "/api/dashboards", """{"name":"d"}"""))
    dashboardId = dBody.parseJson.asJsObject.fields("id").convertTo[String]
    val (_, pBody, _) = run(api, sessionReq(HttpMethods.POST, "/api/panels", s"""{"dashboardId":"$dashboardId","title":"p","type":"markdown"}"""))
    markdownPanel = pBody.parseJson.asJsObject.fields("id").convertTo[String]
    val ids = seedPipelineWithOutput(ownerId, "insight")
    pipelineId = ids._1
    outputId = ids._2
  }

  override def afterAll(): Unit = {
    stopHarness()
    super.afterAll()
  }

  private sealed trait Auth
  private case object Session extends Auth
  private case object Anon    extends Auth
  private case object Pat     extends Auth

  /** `wrong` and `trunc` are functions of the per-request marker. `expect` is the status every probe of this case must answer. */
  private final case class Probe(label: String, method: HttpMethod, uri: () => String, auth: Auth, wrong: Option[String => String], trunc: Option[String => String], expect: Int = 400)

  private def probe(label: String, method: HttpMethod, uri: => String, auth: Auth = Session, expect: Int = 400)(wrong: Option[String => String], trunc: Option[String => String]): Probe =
    Probe(label, method, () => uri, auth, wrong, trunc, expect)

  private def build(p: Probe, body: String): (Route, HttpRequest) = {
    val base = HttpRequest(p.method, p.uri()).withEntity(ContentTypes.`application/json`, body)
    p.auth match {
      case Session => (api, authed(base, ownerId))
      case Anon    => (api, base.addHeader(csrf))
      case Pat     => (patApi, base.addHeader(Authorization(OAuth2BearerToken(patToken))))
    }
  }

  private val probes: Seq[Probe] = Seq(
    // (a) global rejection: session / anonymous / PAT / optional-auth completion
    probe("session POST /api/dashboards", HttpMethods.POST, "/api/dashboards")(Some(m => s"""{"name":["$m"]}"""), Some(m => s"""{"name":"$m""")),
    // The login branch's malformed-body rejection falls through `concat` to the authenticated branch, which answers 401
    // (unchanged by HEL-1924); the probe still proves nothing of the body reaches the response.
    probe("anonymous POST /api/auth/login", HttpMethods.POST, "/api/auth/login", Anon, expect = 401)(
      Some(m => s"""{"email":["$m"],"password":"$m"}"""), Some(m => s"""{"email":"a@b.c","password":"$m""")),
    probe("PAT POST /api/dashboards", HttpMethods.POST, "/api/dashboards", Pat)(Some(m => s"""{"name":["$m"]}"""), Some(m => s"""{"name":"$m""")),
    probe("optional-auth completion submit", HttpMethods.POST, "/api/connectors/completion", Anon)(Some(m => s"""{"token":["$m"]}"""), Some(m => s"""{"token":"$m""")),
    // (b) catch sites that Try(json.convertTo[X])
    probe("POST /api/sources/infer rest", HttpMethods.POST, "/api/sources/infer")(Some(m => s"""{"url":["$m"]}"""), None),
    probe("POST /api/sources/infer sql", HttpMethods.POST, "/api/sources/infer")(Some(m => s"""{"type":"sql","config":{"dialect":["$m"],"host":"h"}}"""), None),
    probe("POST /api/sources/test rest", HttpMethods.POST, "/api/sources/test")(Some(m => s"""{"url":["$m"]}"""), None),
    probe("POST /api/sources create", HttpMethods.POST, "/api/sources")(Some(m => s"""{"name":["$m"]}"""), None),
    probe("POST /api/data-sources static", HttpMethods.POST, "/api/data-sources")(Some(m => s"""{"name":["$m"]}"""), None),
    probe("POST /api/data-sources csv url", HttpMethods.POST, "/api/data-sources")(Some(m => s"""{"type":"csv","name":["$m"]}"""), None),
    probe("PUT connector credential", HttpMethods.PUT, s"/api/connectors/${UUID.randomUUID()}/credential")(
      Some(m => s"""{"credential":["$m"]}"""), Some(m => s"""{"credential":"$m""")),
    probe("PATCH connector", HttpMethods.PATCH, s"/api/connectors/${UUID.randomUUID()}")(Some(m => s"""{"name":["$m"]}"""), None),
    // (c) Left(getMessage) helpers and (e) RequestValidation
    probe("POST /api/panels form config wrong type", HttpMethods.POST, "/api/panels")(
      Some(m => s"""{"dashboardId":"$dashboardId","title":"t","type":"form","config":{"dataSourceId":["$m"]}}"""),
      Some(m => s"""{"dashboardId":"$dashboardId","title":"$m""")),
    probe("POST /api/panels form config unknown key", HttpMethods.POST, "/api/panels")(
      Some(m => s"""{"dashboardId":"$dashboardId","title":"t","type":"form","config":{"$m":1}}"""), None),
    probe("POST /api/panels form field unknown attribute", HttpMethods.POST, "/api/panels")(
      Some(m => s"""{"dashboardId":"$dashboardId","title":"t","type":"form","config":{"dataSourceId":"x","fields":[{"sourceField":"a","control":"text","$m":1}]}}"""), None),
    probe("POST /api/panels output controls", HttpMethods.POST, "/api/panels")(
      Some(m => s"""{"dashboardId":"$dashboardId","title":"t","type":"output","config":{"outputId":"$outputId","controls":[{"id":"$m","kind":"$m","column":"c","label":"l"},{"id":"$m","kind":"$m","column":"c","label":"l"}]}}"""), None),
    probe("PATCH /api/panels/:id appearance wrong type", HttpMethods.PATCH, s"/api/panels/$markdownPanel")(
      Some(m => s"""{"appearance":{"background":["$m"]}}"""), Some(m => s"""{"appearance":{"background":"$m""")),
    probe("PATCH /api/panels/:id chartType (RequestValidation)", HttpMethods.PATCH, s"/api/panels/$markdownPanel")(
      Some(m => s"""{"appearance":{"chart":{"chartType":"$m"}}}"""), None),
    probe("PATCH /api/panels/:id config wrong type", HttpMethods.PATCH, s"/api/panels/$markdownPanel")(
      Some(m => s"""{"config":{"content":["$m"]}}"""), None),
    probe("PATCH /api/panels/:id non-object chart appearance", HttpMethods.PATCH, s"/api/panels/$markdownPanel")(
      Some(m => s"""{"appearance":{"chart":"$m"}}"""), None),
    probe("POST /api/panels non-object form config", HttpMethods.POST, "/api/panels")(
      Some(m => s"""{"dashboardId":"$dashboardId","title":"t","type":"form","config":["$m"]}"""), None),
    probe("POST /api/panels non-object output config", HttpMethods.POST, "/api/panels")(
      Some(m => s"""{"dashboardId":"$dashboardId","title":"t","type":"output","config":"$m"}"""), None),
    probe("POST /api/dashboards/import unknown panel type", HttpMethods.POST, "/api/dashboards/import")(
      Some(m => DashboardSnapshotPayload(
        version = DashboardSnapshotPayload.CurrentVersion,
        dashboard = DashboardSnapshotDashboardEntry("Test", DashboardAppearancePayload(Some("transparent"), Some("transparent")),
          DashboardLayoutPayload(Vector.empty, Vector.empty, Vector.empty, Vector.empty)),
        panels = Vector(DashboardSnapshotPanelEntry("snap-1", Some("snap-1"), "Panel", m, PanelAppearancePayload(None, None, None, None), JsObject.empty))
      ).toJson.compactPrint), None),
    probe("POST /api/patch-sets/preview create-panel patch", HttpMethods.POST, "/api/patch-sets/preview")(
      Some(m => s"""{"edits":[{"target":{"kind":"panel"},"op":"create","patch":{"dashboardId":"$dashboardId","title":["$m"]}}]}"""), Some(m => s"""{"edits":[{"op":"$m""")),
    probe("POST /api/patch-sets/preview bad op", HttpMethods.POST, "/api/patch-sets/preview")(
      Some(m => s"""{"edits":[{"target":{"kind":"panel","id":"x"},"op":"$m"}]}"""), None),
    probe("POST /api/patch-sets/preview bad target kind", HttpMethods.POST, "/api/patch-sets/preview")(
      Some(m => s"""{"edits":[{"target":{"kind":"$m"},"op":"create"}]}"""), None),
    probe("POST /api/dashboards/validate-proposal controls", HttpMethods.POST, "/api/dashboards/validate-proposal")(
      Some(m => s"""{"dashboardName":"D","panels":[{"title":"t","type":"output","outputId":"$outputId","config":{"controls":"$m"}}]}"""), None),
    probe("POST /api/dashboards/validate-proposal control element", HttpMethods.POST, "/api/dashboards/validate-proposal")(
      Some(m => s"""{"dashboardName":"D","panels":[{"title":"t","type":"output","outputId":"$outputId","config":{"controls":[{"id":["$m"]}]}}]}"""), None),
    probe("POST /api/dashboards/validate-proposal duplicate control id", HttpMethods.POST, "/api/dashboards/validate-proposal")(
      Some(m => s"""{"dashboardName":"D","panels":[{"title":"t","type":"output","outputId":"$outputId","controls":[{"id":"$m","kind":"$m","column":"c"},{"id":"$m","kind":"$m","column":"c"}]}]}"""), None),
    probe("POST /api/proposals/validate step config wrong type", HttpMethods.POST, "/api/proposals/validate", expect = 422)(
      Some(m => s"""{"pipeline":{"pipelineName":"p","roots":[{"type":"static","name":"r","clientId":"r","config":{"columns":[{"name":"a","type":"string"}],"rows":[]}}],"steps":[{"clientId":"s","type":"filter","config":{"conditions":"$m"}}]},"dashboard":{"dashboardName":"D","panels":[]}}"""), None),
    probe("POST /api/pipelines create missing roots", HttpMethods.POST, "/api/pipelines")(
      Some(m => s"""{"name":"$m","steps":["$m"]}"""), Some(m => s"""{"name":"$m""")),
    probe("POST /api/pipelines create step config wrong type", HttpMethods.POST, "/api/pipelines", expect = 422)(
      Some(m => s"""{"name":"n","roots":[{"type":"static","name":"r","clientId":"r","staticConfig":{"columns":[{"name":"a","type":"string"}],"rows":[]}}],"steps":[{"clientId":"s","type":"filter","config":{"conditions":"$m"}}]}"""), None),
    probe("POST /api/pipelines create wrong-typed name", HttpMethods.POST, "/api/pipelines")(
      Some(m => s"""{"name":["$m"],"roots":[{}],"steps":[]}"""), None),
    // (f) hand-rolled body decoders
    probe("PATCH /api/users/me/preferences top-level key", HttpMethods.PATCH, "/api/users/me/preferences")(Some(m => s"""{"$m":1}"""), Some(m => s"""{"$m""")),
    probe("PATCH /api/users/me/preferences dashboardTabs key", HttpMethods.PATCH, "/api/users/me/preferences")(Some(m => s"""{"dashboardTabs":{"$m":1}}"""), None),
    probe("PATCH /api/users/me/preferences dashboardTabs tab field", HttpMethods.PATCH, "/api/users/me/preferences")(
      Some(m => s"""{"dashboardTabs":{"tabs":[{"id":"x","$m":1}]}}"""), None),
    probe("POST /api/events event name", HttpMethods.POST, "/api/events")(Some(m => s"""{"events":[{"event":"$m"}]}"""), Some(m => s"""{"events":[{"event":"$m""")),
    probe("POST /api/events unknown key", HttpMethods.POST, "/api/events")(Some(m => s"""{"events":[{"$m":1}]}"""), None),
    probe("POST /api/events property key", HttpMethods.POST, "/api/events")(Some(m => s"""{"events":[{"event":"first_dashboard_rendered","properties":{"$m":1}}]}"""), None),
    // entity(as[String]) and NDJSON
    probe("POST /api/outputs/:id/insight/refresh", HttpMethods.POST, s"/api/outputs/$outputId/insight/refresh")(
      Some(m => s"""{"trigger":["$m"]}"""), Some(m => s"""{"trigger":"$m""")),
    probe("POST /api/pipelines/:id/draft-preview", HttpMethods.POST, s"/api/pipelines/$pipelineId/draft-preview")(None, Some(m => s"""{"stepId":"$m"""))
  )

  private def assertNoMarker(label: String, marker: String, status: StatusCode, body: String, headers: String): Unit = {
    info(s"[$label] $status ${body.take(220).replace("\n", " ")}")
    withClue(s"[$label] $status body=<<$body>> headers=<<$headers>>: ") {
      body should not include marker
      headers should not include marker
    }
  }

  "A malformed or wrongly-typed JSON body" should {
    for (p <- probes) {
      p.trunc.foreach { t =>
        s"not be echoed by ${p.label} (truncated body)" in {
          val marker  = "mkt" + UUID.randomUUID().toString.replace("-", "")
          val (route, req) = build(p, t(marker))
          val (status, body, headers) = run(route, req)
          assertNoMarker(p.label + " truncated", marker, status, body, headers)
          withClue(s"[${p.label} truncated] body=<<$body>>: ")(status.intValue shouldBe p.expect)
        }
      }
      p.wrong.foreach { w =>
        s"not be echoed by ${p.label} (marker as the offending value)" in {
          val marker  = "mkw" + UUID.randomUUID().toString.replace("-", "")
          val (route, req) = build(p, w(marker))
          val (status, body, headers) = run(route, req)
          assertNoMarker(p.label + " wrong-typed", marker, status, body, headers)
          withClue(s"[${p.label} wrong-typed] body=<<$body>>: ")(status.intValue shouldBe p.expect)
        }
      }
    }

    "not echo a truncated multipart `values` part (the parse is uncaught, so a generic 500)" in {
      val marker = "mkm" + UUID.randomUUID().toString.replace("-", "")
      val form = Multipart.FormData(Multipart.FormData.BodyPart.Strict("values", HttpEntity(ContentTypes.`application/json`, s"""{"a":"$marker""")))
      val req  = authed(HttpRequest(HttpMethods.POST, s"/api/panels/$markdownPanel/submit").withEntity(form.toEntity()), ownerId)
      val (status, body, headers) = run(api, req)
      assertNoMarker("multipart values", marker, status, body, headers)
      status.intValue shouldBe 500
    }

    "keep the input-free detail of a curated decode error, and its field path through a nested jsonFormat" in {
      val (status, body, _) = run(api, sessionReq(HttpMethods.POST, "/api/panels",
        s"""{"dashboardId":"$dashboardId","title":"t","type":"form","config":{"dataSourceId":"x","fields":"notanarray"}}"""))
      status.intValue shouldBe 400
      body should include("fields must be an array")
      val (s2, b2, _) = run(api, sessionReq(HttpMethods.POST, "/api/patch-sets/preview",
        """{"edits":[{"target":{"kind":"panel","id":"x"},"op":"nonsense"}]}"""))
      s2.intValue shouldBe 400
      b2 should include("edit 'op' must be one of")
      // the declared field path ProductFormats prepends survives on the curated branch
      b2 should include("(field: edits)")
    }

    "answer a truncated body with a fixed sentence quoting none of the input" in {
      val (status, body, _) = run(api, sessionReq(HttpMethods.POST, "/api/dashboards", """{"name":"abc"""))
      status.intValue shouldBe 400
      body should not include "abc"
      body should include("The request body is not valid JSON.")
    }
  }
}
