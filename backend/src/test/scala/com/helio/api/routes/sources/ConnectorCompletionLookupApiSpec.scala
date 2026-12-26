package com.helio.api.routes.sources

import com.helio.api.JsonProtocols
import com.helio.services.sources.ConnectorCompletionService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.CompletionTokenApiFixture
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import java.time.Instant
import java.util.UUID

/** HEL-1010: `POST /api/connectors/completion/lookup` (body `{token}`) through the real `ApiRoutes` tree. Re-verifies
 *  HEL-955's properties on the moved route: every refusal (unknown / expired / consumed / superseded / never-existed)
 *  is byte-identical in status and body, the 200 body is exactly the narrow auth shape (never `defaultHeaders`), and
 *  the shared seam fixture is decoded and answered with the TOKEN-refusal body (not the malformed-body `400`). The
 *  single-query-per-refusal property is the service's, pinned in `ConnectorCompletionServiceSpec`; the route adds no
 *  query. */
class ConnectorCompletionLookupApiSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with CompletionTokenApiFixture
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def apiSystem: ActorSystem[Nothing]          = typedSystem
  protected def harnessEc                                = typedSystem.executionContext

  private var ownerId: String = _

  override def beforeAll(): Unit = { startInsightApi(); ownerId = seedUser() }
  override def afterAll(): Unit  = { stopHarness(); super.afterAll() }

  private def lookupBody(token: String): String = JsObject("token" -> JsString(token)).compactPrint

  private def statusAndBody(req: HttpRequest): (Int, String) = {
    var out = (0, "")
    req ~> api ~> check { out = (status.intValue, responseAs[String]) }
    out
  }

  "POST /api/connectors/completion/lookup" should {
    "return exactly the auth shape and the destination origin for a live token, never defaultHeaders or credential material" in {
      val c   = pendingConnector(
        ownerId,
        """{"authType":"apiKey","apiKeyName":"X-Key","apiKeyPlacement":"header","defaultHeaders":{"X-Internal-Secret":"hdr-secret-1010"}}""",
        "https://someone:made-up@API.example.test:8443/v1/things?tenant=made-up-tenant"
      )
      val tok = mintToken(c)
      val (code, body) = statusAndBody(postRaw(LookupPath, lookupBody(tok)))
      code shouldBe 200
      body should not include "hdr-secret-1010"
      body should not include "defaultHeaders"
      body.parseJson.asJsObject.fields.keySet shouldBe Set("authType", "apiKeyName", "apiKeyPlacement", "destination")
      body.parseJson.asJsObject.fields("authType") shouldBe JsString("apiKey")
      body.parseJson.asJsObject.fields("destination") shouldBe JsString("https://api.example.test:8443")
      Seq("someone", "/v1", "tenant").foreach(part => body should not include part)
      stillPending(c) shouldBe true // a lookup mutates nothing
    }

    "leave the destination out when the stored address does not parse" in {
      val (code, body) = statusAndBody(postRaw(LookupPath, lookupBody(mintToken(pendingConnector(ownerId, baseUrl = "not a url")))))
      code shouldBe 200
      body.parseJson.asJsObject.fields.keySet shouldBe Set("authType")
    }

    "answer unknown, expired, consumed, superseded and never-existed tokens with one byte-identical status and body" in {
      val expired = mintToken(pendingConnector(ownerId), Instant.now().minusSeconds(60))
      val done    = pendingConnector(ownerId)
      val doneTok = mintToken(done)
      completeDirectly(done)
      val sup       = pendingConnector(ownerId)
      val supTok    = mintToken(sup)
      mintToken(sup) // supersedes supTok
      val unknown   = "unknown-" + UUID.randomUUID()
      val never     = ConnectorCompletionService.generateRawToken()
      // Positive controls: the live case really is distinguishable from the refusals.
      statusAndBody(postRaw(LookupPath, lookupBody(mintToken(pendingConnector(ownerId)))))._1 shouldBe 200
      val answers = Seq("expired" -> expired, "consumed" -> doneTok, "superseded" -> supTok, "unknown" -> unknown, "never-existed" -> never, "empty" -> "")
        .map { case (label, t) => label -> statusAndBody(postRaw(LookupPath, lookupBody(t))) }
      answers.map(_._2._1).toSet shouldBe Set(400)
      withClue(answers.map { case (l, (c, b)) => s"$l=$c:$b" }.mkString(" | ")) {
        answers.map(_._2).distinct should have size 1
      }
      answers.head._2._2 should not include "unknown-"
      answers.head._2._2 should not include "example.invalid"
    }

    "decode the shared seam fixture and answer it with the token-refusal body, not the malformed-body 400" in {
      val fx     = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/connectors/completion-lookup-request.json"))).asJsObject
      val path   = fx.fields("path").convertTo[String]
      val fxBody = fx.fields("body").compactPrint
      path shouldBe LookupPath
      val fixtureAnswer = statusAndBody(postRaw(path, fxBody))
      val refusal       = statusAndBody(postRaw(LookupPath, lookupBody("unknown-" + UUID.randomUUID())))
      val malformed     = statusAndBody(postRaw(LookupPath, """{"token":"x""""))
      fixtureAnswer shouldBe refusal
      fixtureAnswer should not be malformed
      malformed._1 shouldBe 400
    }
  }
}
