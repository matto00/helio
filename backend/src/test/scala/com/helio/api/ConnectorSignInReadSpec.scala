package com.helio.api

import ch.qos.logback.classic.Level
import com.helio.api.http.SessionCookies
import com.helio.domain.connectors.OAuthTokenMessages
import com.helio.domain.model.{AuthenticatedUser, PipelineId, UserId}
import com.helio.services.pipelines.TriggerSource
import com.helio.testsupport.{ConnectorSignInApiHarness, FakeOAuthServers, RootLogCapture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, Location, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}
import java.util.regex.Pattern
import scala.concurrent.Future

/** HEL-2275 D6 to D9: reads through a sign-in Connector as a user sees them, on every surface; that nothing secret reaches an answer, a
 *  stored error or a log line; a shared pipeline; the agent's path; and a server that is not set up. */
class ConnectorSignInReadSpec extends ConnectorSignInApiHarness {

  private lazy val routes: Route = newRoutes()

  private def get(path: String, user: String = userA): Reply                 = call(routes, HttpMethods.GET, path, user = user)
  private def post(path: String, body: JsValue, user: String = userA): Reply = call(routes, HttpMethods.POST, path, Some(body), user)

  private def sourceOf(connectorId: String): (Reply, String) = {
    val created = post("/api/sources", sourceBody(connectorId))
    withClue(created.text)(created.status shouldBe StatusCodes.Created)
    created -> created.field("source").asJsObject.fields("id").asInstanceOf[JsString].value
  }

  private def pipelineOver(sourceId: String): String =
    post("/api/pipelines", JsObject("name" -> JsString("sign-in pipe"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId))))).string("id")

  private def historyOf(pipelineId: String, runs: Int, user: String = userA): String = {
    val deadline = System.nanoTime() + 20000000000L
    def read     = get(s"/api/pipelines/$pipelineId/run-history", user).text
    def done(h: String) = "\"(failed|succeeded)\"".r.findAllIn(h).size >= runs
    var history  = read
    while (!done(history) && System.nanoTime() < deadline) { Thread.sleep(50); history = read }
    history
  }

  private def run(pipelineId: String, user: String = userA): String = {
    post(s"/api/pipelines/$pipelineId/run", JsObject(), user)
    historyOf(pipelineId, 1, user)
  }

  /** Create, preview, refresh, connection test, dry run, manual run and scheduled run of one source: each must say `message`. */
  private def everySurfaceSays(connectorId: String, message: String): Unit = {
    val (created, sourceId) = sourceOf(connectorId)
    withClue("create: ")(created.string("fetchError") shouldBe message)
    for ((label, reply) <- Seq(
      "preview" -> get(s"/api/sources/$sourceId/preview"),
      "refresh" -> post(s"/api/sources/$sourceId/refresh", JsObject()))) {
      withClue(s"$label: ${reply.text}") {
        reply.status shouldBe StatusCodes.UnprocessableEntity
        reply.message should endWith(message)
      }
    }
    post("/api/sources/test", testBody(connectorId)).string("error") shouldBe message
    val pipeline = pipelineOver(sourceId)
    val dry      = post(s"/api/pipelines/$pipeline/run?dry=true", JsObject())
    withClue(s"dry run: ${dry.text}")(dry.text should include(message))
    run(pipeline) should include(message)
    await(assembled.pipelineRunService.submit(PipelineId(pipeline), isDry = false, AuthenticatedUser(UserId(userA)), TriggerSource.Scheduled))
    val history = historyOf(pipeline, 2)
    history should include("\"scheduled\"")
    history.split(Pattern.quote(message), -1).length should be >= 3
  }

  "a sign-in that cannot be used" should {

    "say the connector is not signed in, on every surface" in {
      provider.install()
      everySurfaceSays(signInConnector(), OAuthTokenMessages.NotSignedIn)
      fakes.apiRequests shouldBe empty
    }

    "say the sign-in was revoked, on every surface, once the provider refuses the refresh token" in {
      provider.install()
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      provider.revoke()
      await(db.run(sqlu"UPDATE connector_oauth_grants SET renew_at = now() WHERE connector_id = $id::uuid"))
      everySurfaceSays(id, OAuthTokenMessages.SignInLost)
      provider.refreshes.get shouldBe 1
      fakes.apiRequests shouldBe empty
    }
  }

  "a signed-in connector" should {

    "renew a revoked access token after one 401 without the user noticing" in {
      provider.install()
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      val (_, sourceId) = sourceOf(id)
      provider.revokeAccess()
      get(s"/api/sources/$sourceId/preview").status shouldBe StatusCodes.OK
      provider.refreshes.get shouldBe 1
      signInOf(routes, id).fields("state") shouldBe JsString("signed_in")
    }

    "end an endpoint that always answers 401 in the fixed text, with one renewal for two sources, and recover on success" in {
      provider.install()
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      val (_, first)  = sourceOf(id)
      val (_, second) = sourceOf(id)
      val working     = fakes.apiReply.get
      fakes.apiReply.set(_ => Future.successful(FakeOAuthServers.json("""{"why":"no"}""", 401)))
      def refused(source: String): Unit = {
        val reply = get(s"/api/sources/$source/preview")
        reply.status shouldBe StatusCodes.UnprocessableEntity
        reply.message should endWith(OAuthTokenMessages.RefusedByApi)
      }
      val before = fakes.apiRequests.size
      refused(first)
      fakes.apiRequests.size - before shouldBe 2
      refused(first)
      refused(second)
      provider.refreshes.get shouldBe 1
      post("/api/sources/test", testBody(id)).string("error") shouldBe OAuthTokenMessages.RefusedByApi
      signInOf(routes, id).fields("reason") shouldBe JsString("refused")
      fakes.apiReply.set(working)
      get(s"/api/sources/$second/preview").status shouldBe StatusCodes.OK
      signInOf(routes, id).fields("state") shouldBe JsString("signed_in")
    }

    "run a shared pipeline for another user with the owner's sign-in, which that user cannot see, start or end" in {
      provider.install()
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      val (_, sourceId) = sourceOf(id)
      val pipeline      = pipelineOver(sourceId)
      post(s"/api/pipelines/$pipeline/permissions", JsObject("granteeId" -> JsString(userB), "role" -> JsString("editor")))
        .status shouldBe StatusCodes.Created
      val history = run(pipeline, userB)
      history should include("\"succeeded\"")
      fakes.apiRequests.last.authorization shouldBe Some("Bearer access-2")
      get(s"/api/connectors/$id", userB).status shouldBe StatusCodes.NotFound
      post(s"/api/connectors/$id/oauth/start", JsObject(), userB).status shouldBe StatusCodes.NotFound
      call(routes, HttpMethods.DELETE, s"/api/connectors/$id/oauth", user = userB).status shouldBe StatusCodes.NotFound
      signInOf(routes, id).fields("state") shouldBe JsString("signed_in")
    }

    "keep the secret, the codes, the verifiers, the states and every token out of answers and logs, however the fakes echo them" in {
      provider.install()
      val (seen, logs) = RootLogCapture.during({
        val id            = signInConnector()
        val url           = startSignIn(routes, id)
        val (code, state) = provider.authorize(url)
        callback(routes, Seq("code" -> code, "state" -> state)) shouldBe "signed_in"
        val (created, sourceId) = sourceOf(id)
        val pipeline            = pipelineOver(sourceId)
        fakes.apiReply.set(s => Future.successful(FakeOAuthServers.json(
          JsObject("echo" -> JsString(s"${s.authorization.getOrElse("")} $Secret ${provider.issuedRefresh.mkString(" ")}")).compactPrint, 400)))
        val answers = Seq(created.text, get(s"/api/sources/$sourceId/preview").text, post("/api/sources/test", testBody(id)).text,
          run(pipeline), get(s"/api/connectors/$id").text, get("/api/connectors").text, get("/api/workspace/context").text)
        await(db.run(sqlu"UPDATE connector_oauth_grants SET renew_at = now() WHERE connector_id = $id::uuid"))
        fakes.tokenReply.set((_, r) => Future.successful(FakeOAuthServers.json(
          JsObject("error" -> JsString("invalid_client"), "error_description" -> JsString(s"$Secret ${r.body}")).compactPrint, 401)))
        val failed = Seq(get(s"/api/sources/$sourceId/preview").text,
          callback(routes, Seq("code" -> code, "state" -> provider.authorize(startSignIn(routes, id))._2)))
        val audit = await(db.run(sql"SELECT coalesce(string_agg(metadata::text, ' '), '') FROM audit_events".as[String].head))
        (answers ++ failed :+ audit, code +: state +: Nil)
      }, Level.DEBUG)
      val (texts, codeAndState) = seen
      val verifiers = fakes.tokenRequests.flatMap(r => Uri.Query(r.body).get("code_verifier"))
      verifiers should not be empty
      val secrets = secretForms() ++ verifiers ++ codeAndState ++ provider.issuedAccess ++ provider.issuedRefresh
      logs.size should be > 50
      for (text <- texts ++ logs; secret <- secrets) withClue(text.take(400))(text should not include secret)
    }
  }

  "the agent's path" should {

    "prepare, have a person type the secret, and have the owner sign in; no agent step signs in or shows a secret" in {
      provider.install()
      val lenient = newRoutes(signIn = fakeAddressSettings)
      val block   = acConfig("https://auth.example.test/a", "https://token.example.test/t").fields("authorizationCode")
      val body = Map[String, JsValue]("name" -> JsString("agent made"), "kind" -> JsString("rest_api"),
        "baseUrl" -> JsString("https://api.example.test"), "authType" -> JsString("oauth2_authorization_code"), "authorizationCode" -> block)
      asAgent(lenient, HttpMethods.POST, "/api/connectors/pending", Some(JsObject(body + ("clientSecret" -> JsString("x"))))).status shouldBe
        StatusCodes.BadRequest
      val inside = JsObject(block.asJsObject.fields + ("clientSecret" -> JsString("x")))
      asAgent(lenient, HttpMethods.POST, "/api/connectors/pending", Some(JsObject(body + ("authorizationCode" -> inside)))).status shouldBe
        StatusCodes.BadRequest
      val minted = asAgent(lenient, HttpMethods.POST, "/api/connectors/pending", Some(JsObject(body)))
      val id     = minted.string("connectorId")
      // A second request for the same shape lands on the same Connector; another address is another one.
      asAgent(lenient, HttpMethods.POST, "/api/connectors/pending", Some(JsObject(body))).string("connectorId") shouldBe id
      val moved = acConfig("https://other.example.test/a", "https://token.example.test/t").fields("authorizationCode")
      asAgent(lenient, HttpMethods.POST, "/api/connectors/pending", Some(JsObject(body + ("authorizationCode" -> moved))))
        .string("connectorId") should not be id
      asAgent(lenient, HttpMethods.PATCH, s"/api/connectors/$id", Some(JsObject("config" -> acConfig("https://other.example.test/a",
        "https://token.example.test/t")))).status shouldBe StatusCodes.BadRequest
      asAgent(lenient, HttpMethods.POST, s"/api/connectors/$id/oauth/start").status shouldBe StatusCodes.Forbidden

      val second = asAgent(lenient, HttpMethods.POST, "/api/connectors/pending", Some(JsObject(body)))
      call(lenient, HttpMethods.POST, "/api/connectors/completion",
        Some(JsObject("token" -> second.field("token"), "credential" -> JsString(Secret)))).status shouldBe StatusCodes.NoContent
      val after = asAgent(lenient, HttpMethods.GET, s"/api/connectors/$id")
      after.field("signIn").asJsObject.fields("state") shouldBe JsString("needs_sign_in")
      after.text should not include Secret
      // The callback reads a session cookie only.
      HttpRequest(HttpMethods.GET, "/api/connectors/oauth/callback?code=c&state=s")
        .addHeader(Authorization(OAuth2BearerToken(AccessToken))) ~> lenient ~> check {
        header[Location].map(_.uri.query().get("signIn")) shouldBe Some(Some("signed_out"))
      }
      asAgent(lenient, HttpMethods.DELETE, s"/api/connectors/$id/oauth").status shouldBe StatusCodes.NoContent
    }
  }

  "the callback" should {

    "name itself when the session lookup fails" in {
      val (_, logs) = RootLogCapture.during({
        HttpRequest(HttpMethods.GET, "/api/connectors/oauth/callback?code=c&state=s")
          .addHeader(Cookie(SessionCookies.Name -> "broken-session")) ~> routes ~> check {
          header[Location].map(_.uri.query().get("signIn")) shouldBe Some(Some("unavailable"))
        }
      }, Level.WARN)
      logs.filter(_.startsWith("Session lookup failed")) shouldBe
        Vector("Session lookup failed on the connector sign-in callback (java.lang.RuntimeException)")
    }
  }

  "a server without its public API origin" should {

    "refuse to create, prepare, start or finish a sign-in, warn once, and still read with an earlier one" in {
      provider.install()
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      val (bare, logs) = RootLogCapture.during(newRoutes(signIn = signInSettings.copy(apiUrl = None)), Level.WARN)
      logs.count(_.contains("Signing in to a provider is unavailable")) shouldBe 1
      logs.filter(_.contains("Signing in to a provider is unavailable")).head should include("HELIO_API_URL")
      val config = acConfig("https://auth.example.test/a", "https://token.example.test/t")
      val create = JsObject("name" -> JsString("c"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString("https://api.example.test"),
        "config" -> config, "credential" -> JsString(Secret))
      val pending = JsObject("name" -> JsString("c"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString("https://api.example.test"),
        "authType" -> JsString("oauth2_authorization_code"), "authorizationCode" -> config.fields("authorizationCode"))
      for (reply <- Seq(
        call(bare, HttpMethods.GET, "/api/connectors/oauth/redirect-address"),
        call(bare, HttpMethods.POST, "/api/connectors", Some(create)),
        call(bare, HttpMethods.POST, "/api/connectors/pending", Some(pending)),
        call(bare, HttpMethods.POST, s"/api/connectors/$id/oauth/start"),
        call(bare, HttpMethods.GET, "/api/connectors/oauth/callback?code=c&state=s"))) {
        withClue(reply.text) {
          reply.status shouldBe StatusCodes.ServiceUnavailable
          reply.string("code") shouldBe "SIGN_IN_UNAVAILABLE"
        }
      }
      call(bare, HttpMethods.POST, "/api/sources/test", Some(testBody(id))).field("ok") shouldBe JsTrue
    }

    "be given the same address by both deploy files" in {
      def named(path: String): Set[String] =
        "HELIO_API_URL(?::-|=)(https://[a-z.]+)".r.findAllMatchIn(Files.readString(Paths.get(path))).map(_.group(1)).toSet
      named("../.github/workflows/cd-backend.yml") shouldBe Set("https://api.helioapp.dev")
      named("../infra/deploy-backend.sh") shouldBe Set("https://api.helioapp.dev")
    }
  }
}
