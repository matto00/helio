package com.helio.api.routes.sources

import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.CompletionTokenApiFixture
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID

/** HEL-1923: a completion call whose browser holds a stale (unknown/expired/revoked) `helio_session` cookie, or a
 *  revoked `helio_pat_` bearer, is treated as anonymous -- the completion token alone authorizes it -- while every
 *  other route still answers such a credential with `401`, and a VALID session on a completion route is still
 *  checked against ownership. Drives the real `ApiRoutes` tree. Every POST carries the CSRF header (as the web
 *  client's does), so a red here is the auth directive's `401`, never a CSRF `403`. */
class ConnectorCompletionStaleSessionApiSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with CompletionTokenApiFixture
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def apiSystem: ActorSystem[Nothing]          = typedSystem
  protected def harnessEc                                = typedSystem.executionContext

  private var ownerId: String   = _
  private var foreignId: String = _

  override def beforeAll(): Unit = { startInsightApi(); ownerId = seedUser(); foreignId = seedUser() }
  override def afterAll(): Unit  = { stopHarness(); super.afterAll() }

  private def tokenBody(token: String, credential: Option[String] = None): String =
    JsObject((Seq("token" -> JsString(token)) ++ credential.map(c => "credential" -> JsString(c))).toMap).compactPrint

  private def statusAndBody(req: HttpRequest): (Int, String) = {
    var out = (0, "")
    req ~> api ~> check { out = (status.intValue, responseAs[String]) }
    out
  }

  /** A cookie value that was never a session (an expired or revoked session resolves identically: `None`). */
  private def stale(req: HttpRequest): HttpRequest = req.addHeader(Cookie(SessionCookies.Name -> s"stale-${UUID.randomUUID()}"))

  private def revokedPat(req: HttpRequest): HttpRequest = req.addHeader(Authorization(OAuth2BearerToken(s"helio_pat_revoked${UUID.randomUUID()}")))

  private val Unauthorized = """{"message":"Unauthorized"}"""

  "the completion routes with no credential at all" should {
    "answer the lookup 200 and complete a submit 204 anonymously" in {
      val c = pendingConnector(ownerId)
      statusAndBody(postRaw(LookupPath, tokenBody(mintToken(c))))._1 shouldBe 200
      statusAndBody(postRaw(SubmitPath, tokenBody(mintToken(c), Some("cred-1923"))))._1 shouldBe 204
      stillPending(c) shouldBe false
      awaitDb(connectorRepo.findByIdUnscoped(c.id)).flatMap(_.completedBy) shouldBe Some("anonymous")
    }
  }

  "the completion routes with a stale session cookie" should {
    "answer the lookup 200 with the auth shape" in {
      val c = pendingConnector(ownerId, """{"authType":"apiKey","apiKeyName":"X-Key","apiKeyPlacement":"header"}""")
      val (code, body) = statusAndBody(stale(postRaw(LookupPath, tokenBody(mintToken(c)))))
      code shouldBe 200
      body.parseJson.asJsObject.fields("authType") shouldBe JsString("apiKey")
      stillPending(c) shouldBe true
    }

    "complete a submit 204 as anonymous" in {
      val c = pendingConnector(ownerId)
      statusAndBody(stale(postRaw(SubmitPath, tokenBody(mintToken(c), Some("cred-1923")))))._1 shouldBe 204
      stillPending(c) shouldBe false
      awaitDb(connectorRepo.findByIdUnscoped(c.id)).flatMap(_.completedBy) shouldBe Some("anonymous")
    }

    "refuse an invalid token byte-identically to the no-cookie refusal" in {
      val bad     = "unknown-" + UUID.randomUUID()
      val noCooky = statusAndBody(postRaw(LookupPath, tokenBody(bad)))
      val withStale = statusAndBody(stale(postRaw(LookupPath, tokenBody(bad))))
      noCooky._1 shouldBe 400
      withStale shouldBe noCooky
      val noCookySubmit   = statusAndBody(postRaw(SubmitPath, tokenBody(bad, Some("c"))))
      val staleSubmit     = statusAndBody(stale(postRaw(SubmitPath, tokenBody(bad, Some("c")))))
      noCookySubmit._1 shouldBe 400
      staleSubmit shouldBe noCookySubmit
    }
  }

  "the completion lookup with a revoked helio_pat_ bearer" should {
    "answer 200, uniform with a stale cookie" in {
      val c = pendingConnector(ownerId)
      statusAndBody(revokedPat(postRaw(LookupPath, tokenBody(mintToken(c)))))._1 shouldBe 200
    }
  }

  "the completion routes with a VALID session" should {
    "still serve the owner" in {
      val c = pendingConnector(ownerId)
      statusAndBody(authed(postRaw(LookupPath, tokenBody(mintToken(c))), ownerId))._1 shouldBe 200
      statusAndBody(authed(postRaw(SubmitPath, tokenBody(mintToken(c), Some("cred-1923"))), ownerId))._1 shouldBe 204
      awaitDb(connectorRepo.findByIdUnscoped(c.id)).flatMap(_.completedBy) shouldBe Some(ownerId)
    }

    "still refuse a valid session belonging to a different user, identically to an unknown token" in {
      val c       = pendingConnector(ownerId)
      val tok     = mintToken(c)
      val refusal = statusAndBody(postRaw(LookupPath, tokenBody("unknown-" + UUID.randomUUID())))
      refusal._1 shouldBe 400
      statusAndBody(authed(postRaw(LookupPath, tokenBody(tok)), foreignId)) shouldBe refusal
      statusAndBody(authed(postRaw(SubmitPath, tokenBody(tok, Some("cred-1923"))), foreignId))._1 shouldBe 400
      stillPending(c) shouldBe true
    }
  }

  "a stale session cookie on every other route (regression, green before and after)" should {
    "still answer an optional-auth route with 401" in {
      val r = statusAndBody(stale(getReq(s"/api/dashboards/${UUID.randomUUID()}/panels")))
      r shouldBe ((401, Unauthorized))
    }

    "still answer an authenticated route with 401" in {
      statusAndBody(stale(getReq("/api/dashboards"))) shouldBe ((401, Unauthorized))
    }

    "still answer the removed GET .../completion/lookup with 401" in {
      statusAndBody(stale(getReq(LookupPath)))._1 shouldBe 401
    }
  }
}
