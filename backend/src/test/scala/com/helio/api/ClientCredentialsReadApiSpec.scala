package com.helio.api

import ch.qos.logback.classic.Level
import com.helio.testsupport.{ClientCredentialsApiHarness, EchoSpellings, FakeOAuthServers, RootLogCapture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future

/** HEL-595: reads through a client-credentials Connector as a user sees them (source create, preview, refresh, connection test, a pipeline
 *  run), and that neither the secret nor a token appears in any answer, stored error, audit row or log line, even when the fakes echo them. */
class ClientCredentialsReadApiSpec extends ClientCredentialsApiHarness {

  import FakeOAuthServers._

  private lazy val routes: Route = newRoutes()

  private def get(path: String): Reply                  = call(routes, HttpMethods.GET, path)
  private def post(path: String, body: JsValue): Reply  = call(routes, HttpMethods.POST, path, Some(body))

  private def sourceBody(connectorId: String): JsObject = JsObject(
    "name" -> JsString("cc source"), "type" -> JsString("rest_api"),
    "config" -> JsObject("connectorId" -> JsString(connectorId), "endpoint" -> JsString("/items")))

  private def testBody(connectorId: String): JsObject = JsObject("connectorId" -> JsString(connectorId), "endpoint" -> JsString("/items"))

  /** Every answer the specs saw, scanned for secrets at the end of each case. */
  private def assertClean(text: String, tokens: Seq[String]): Unit =
    (secretForms() ++ tokens).foreach(f => text should not include f)

  private def pipelineOver(sourceId: String): String = {
    val reply = post("/api/pipelines", JsObject(
      "name" -> JsString("cc pipe"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId)))))
    reply.status shouldBe StatusCodes.Created
    reply.string("id")
  }

  private def runAndAwait(pipelineId: String): String = {
    post(s"/api/pipelines/$pipelineId/run", JsObject()).status
    val deadline = System.nanoTime() + 20000000000L
    var history  = get(s"/api/pipelines/$pipelineId/run-history").text
    while (!history.contains("\"failed\"") && !history.contains("\"succeeded\"") && System.nanoTime() < deadline) {
      Thread.sleep(50)
      history = get(s"/api/pipelines/$pipelineId/run-history").text
    }
    history
  }

  "a REST source over a client-credentials Connector" should {

    "read with a Bearer token it fetched once, and replace a revoked one" in {
      fakes.reset()
      val connector = fakeConnector()
      val created   = post("/api/sources", sourceBody(connector))
      created.status shouldBe StatusCodes.Created
      created.json.fields.get("fetchError") shouldBe None
      val sourceId = created.field("source").asJsObject.fields("id").asInstanceOf[JsString].value
      get(s"/api/sources/$sourceId/preview").status shouldBe StatusCodes.OK
      fakes.tokenRequests should have size 1
      fakes.apiRequests.map(_.authorization).distinct shouldBe Vector(Some("Bearer access-token-1"))
      fakes.tokenRequests.head.authorization shouldBe Some(basicOf(ClientId, Secret))

      // The API now refuses the cached token and accepts the next one.
      fakes.apiReply.set(s => Future.successful(
        if (s.authorization.contains("Bearer access-token-1")) json("""{"error":"expired"}""", 401) else json("""[{"id":1}]""")))
      post(s"/api/sources/$sourceId/refresh", JsObject()).status shouldBe StatusCodes.OK
      fakes.tokenRequests should have size 2
    }

    "give one fixed message everywhere when the token URL refuses the client, echoing the secret" in {
      fakes.reset()
      val Message = "Sign-in to the API's token URL was refused: check the client ID, the client secret and how they are sent"
      fakes.tokenReply.set((_, seen) => Future.successful(json(JsObject(
        "error" -> JsString("invalid_client"),
        "error_description" -> JsString(s"$Secret ${seen.authorization.getOrElse("")} ${seen.body}")).compactPrint, 401)))
      val (seenText, logs) = RootLogCapture.during({
        val connector = fakeConnector()
        val created   = post("/api/sources", sourceBody(connector))
        created.status shouldBe StatusCodes.Created
        created.string("fetchError") shouldBe Message
        val sourceId = created.field("source").asJsObject.fields("id").asInstanceOf[JsString].value
        val preview  = get(s"/api/sources/$sourceId/preview")
        preview.status shouldBe StatusCodes.UnprocessableEntity
        preview.message should endWith(Message)
        val refresh = post(s"/api/sources/$sourceId/refresh", JsObject())
        refresh.status shouldBe StatusCodes.UnprocessableEntity
        refresh.message should endWith(Message)
        val test = post("/api/sources/test", testBody(connector))
        test.field("ok") shouldBe JsFalse
        test.string("error") shouldBe Message
        val history = runAndAwait(pipelineOver(sourceId))
        history should include("cc source")
        history should include(Message)
        val connectorRead = get(s"/api/connectors/$connector")
        val list          = get("/api/connectors")
        val audit         = await(db.run(sql"SELECT coalesce(string_agg(metadata::text, ' '), '') FROM audit_events".as[String].head))
        Seq(created.text, preview.text, refresh.text, test.text, history, connectorRead.text, list.text, audit)
      }, Level.INFO) // the production default level; DEBUG is Slick's and Pekko's own wire tracing
      (seenText ++ logs).foreach(assertClean(_, Nil))
    }

    "say the token URL is unavailable with 503 and Retry-After" in {
      fakes.reset()
      fakes.tokenReply.set((_, _) => Future.successful(json("{}", 502)))
      val connector = fakeConnector()
      val created   = post("/api/sources", sourceBody(connector))
      val sourceId  = created.field("source").asJsObject.fields("id").asInstanceOf[JsString].value
      asUser(userA, HttpMethods.GET, s"/api/sources/$sourceId/preview") ~> routes ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        header("Retry-After") should not be empty
        responseAs[String] should include("The token URL is unavailable right now")
      }
    }

    "keep a secret and a token that JSON and URLs escape out of everything, however the API spells them" in {
      val secret = "pa\"ss\\word/1+2=<3>&'x"
      val token  = "tok\"AA\\BB/CC+DD==<e>&'f"
      EchoSpellings.all.foreach { case (label, spell) =>
        fakes.reset()
        fakes.tokenReply.set((_, _) => Future.successful(json(JsObject("access_token" -> JsString(token)).compactPrint)))
        val echoed = Seq(token, secret, basicOf(ClientId, secret).stripPrefix("Basic ")).map(spell)
        fakes.apiReply.set(_ => Future.successful(json(s"""{"message":"${echoed.mkString(" ")}"}""", 403)))
        val (seen, logs) = RootLogCapture.during({
          val connector = fakeConnector(secret = secret)
          val created   = post("/api/sources", sourceBody(connector))
          val sourceId  = created.field("source").asJsObject.fields("id").asInstanceOf[JsString].value
          val test      = post("/api/sources/test", testBody(connector))
          val history   = runAndAwait(pipelineOver(sourceId))
          (created.string("fetchError"), Seq(created.text, test.string("error"), test.text, history))
        }, Level.INFO)
        val (fetchError, answers) = seen
        withClue(s"$label: ") {
          fetchError shouldBe """HTTP 403: {"message":"[redacted] [redacted] [redacted]"}"""
          logs.exists(_.contains("REST connection test failed")) shouldBe true
          (answers ++ logs).foreach(text => (echoed ++ Seq(token, secret)).foreach(f => text should not include f))
        }
      }
    }

    "keep the secret and the token out of everything when the API echoes them" in {
      fakes.reset()
      val basic = basicOf(ClientId, Secret)
      fakes.apiReply.set(s => Future.successful(json(JsObject(
        "message" -> JsString(s"bad ${s.authorization.getOrElse("")} $Secret $basic")).compactPrint, 400)))
      val (seenText, logs) = RootLogCapture.during({
        val connector = fakeConnector()
        val created   = post("/api/sources", sourceBody(connector))
        val sourceId  = created.field("source").asJsObject.fields("id").asInstanceOf[JsString].value
        val preview   = get(s"/api/sources/$sourceId/preview")
        val refresh   = post(s"/api/sources/$sourceId/refresh", JsObject())
        val test      = post("/api/sources/test", testBody(connector))
        val history   = runAndAwait(pipelineOver(sourceId))
        val audit     = await(db.run(sql"SELECT coalesce(string_agg(metadata::text, ' '), '') FROM audit_events".as[String].head))
        fakes.tokenRequests should not be empty
        withClue(test.text)(test.json.fields.get("ok") shouldBe Some(JsFalse))
        Seq(created.text, preview.text, refresh.text, test.text, history, audit)
      }, Level.INFO)
      (seenText ++ logs).foreach(assertClean(_, (1 to fakes.tokenRequests.size).map(n => s"access-token-$n")))
    }
  }
}
