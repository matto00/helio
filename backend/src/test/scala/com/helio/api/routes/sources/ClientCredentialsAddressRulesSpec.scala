package com.helio.api.routes.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.connectors.ClientCredentialsSettings
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.services.sources.ConnectorEntityService
import com.helio.testsupport.{ClientCredentialsApiHarness, FakeOAuthServers}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.Future

/** HEL-595 with HEL-2274: a client-credentials secret is for two addresses, the base URL and the token URL. A rotation names both, an access
 *  token moves neither, and what the handling instance holds for a secret goes with the write that replaces or removes it. */
class ClientCredentialsAddressRulesSpec extends ClientCredentialsApiHarness {

  private lazy val routes: Route = newRoutes()

  private val Base  = "https://api.example.test/v1"
  private val Token = "https://auth.example.test/oauth/token"

  private def rotate(id: String, fields: (String, JsValue)*): Reply =
    call(routes, HttpMethods.PUT, s"/api/connectors/$id/credential", Some(JsObject((Seq[(String, JsValue)]("credential" -> JsString("next-secret")) ++ fields).toMap)))

  private def created(): String = {
    val reply = call(routes, HttpMethods.POST, "/api/connectors", Some(JsObject("name" -> JsString("cc"), "kind" -> JsString("rest_api"),
      "baseUrl" -> JsString(Base), "config" -> ccConfig(block(Token)), "credential" -> JsString(Secret))))
    reply.status shouldBe StatusCodes.Created
    reply.string("id")
  }

  private def storedRow(id: String): (String, String, Option[String]) =
    await(db.run(sql"SELECT config::text, base_url, credential_id::text FROM connectors WHERE id = $id::uuid".as[(String, String, Option[String])].head))

  private val expectedBase  = "expectedBaseUrl"  -> JsString(Base)
  private val expectedToken = "expectedTokenUrl" -> JsString(Token)

  "a rotation of a client-credentials Connector" should {

    val incomplete: Seq[(String, Seq[(String, JsValue)], String)] = Seq(
      ("nothing about either address", Nil, "expectedBaseUrl"),
      ("the expected base URL only", Seq(expectedBase), "expectedTokenUrl"),
      ("the expected token URL only", Seq(expectedToken), "expectedBaseUrl"),
      ("a new base URL only", Seq("baseUrl" -> JsString(Base)), "expectedTokenUrl"),
      ("new sign-in settings only", Seq("clientCredentials" -> block(Token)), "expectedBaseUrl")
    )

    incomplete.foreach { case (label, fields, missing) =>
      s"answer 400 and write nothing when it says $label" in {
        val id     = created()
        val before = storedRow(id)
        val reply  = rotate(id, fields: _*)
        reply.status shouldBe StatusCodes.BadRequest
        reply.message should include(missing)
        storedRow(id) shouldBe before
      }
    }

    "replace the secret when both expected addresses are the stored ones" in {
      val id  = created()
      val old = storedRow(id)._3
      rotate(id, expectedBase, expectedToken).status shouldBe StatusCodes.OK
      storedRow(id)._3 should not be old
    }

    val stale: Seq[(String, Seq[(String, JsValue)])] = Seq(
      "the expected base URL is another path" -> Seq("expectedBaseUrl" -> JsString("https://api.example.test/v0"), expectedToken),
      "the expected token URL is another path" -> Seq(expectedBase, "expectedTokenUrl" -> JsString("https://auth.example.test/old")),
      "a new destination was typed over a stale view" -> Seq("baseUrl" -> JsString("https://other.example.test"), "clientCredentials" -> block(Token),
        "expectedTokenUrl" -> JsString("https://auth.example.test/old"))
    )

    stale.foreach { case (label, fields) =>
      s"answer 409 and write nothing when $label" in {
        val id     = created()
        val before = storedRow(id)
        val reply  = rotate(id, fields: _*)
        reply.status shouldBe StatusCodes.Conflict
        reply.message shouldBe "This connector changed while you were editing it: reload and try again"
        storedRow(id) shouldBe before
      }
    }
  }

  private val Login = "https://login.example.test/token"

  private def pendingBody(tokenUrl: String, baseUrl: String): JsObject = JsObject("name" -> JsString(s"pending ${UUID.randomUUID()}"),
    "kind" -> JsString("rest_api"), "baseUrl" -> JsString(baseUrl), "authType" -> JsString("oauth2_client_credentials"), "clientCredentials" -> block(tokenUrl))

  private def post(path: String, body: JsValue): Reply = call(routes, HttpMethods.POST, path, Some(body))

  private def lookup(token: String): Reply = post("/api/connectors/completion/lookup", JsObject("token" -> JsString(token)))

  private def connectorCount(): Int = await(db.run(sql"SELECT count(*) FROM connectors".as[Int].head))

  "the completion lookup" should {

    "name the token URL's origin and the base URL's for this type" in {
      val minted = post("/api/connectors/pending", pendingBody(Login, Base))
      minted.status shouldBe StatusCodes.OK
      val reply = lookup(minted.string("token"))
      reply.string("destination") shouldBe "https://login.example.test"
      reply.string("apiDestination") shouldBe "https://api.example.test"
    }

    "name both when the two origins are equal" in {
      val reply = lookup(post("/api/connectors/pending", pendingBody("https://api.example.test/token", Base)).string("token"))
      reply.string("destination") shouldBe "https://api.example.test"
      reply.string("apiDestination") shouldBe "https://api.example.test"
    }

    "carry no second address for another type" in {
      val minted = post("/api/connectors/pending", JsObject("name" -> JsString("pending bearer"), "kind" -> JsString("rest_api"),
        "baseUrl" -> JsString(Base), "authType" -> JsString("bearer")))
      lookup(minted.string("token")).json.fields.keySet should not contain "apiDestination"
    }
  }

  "a base URL with user-info" should {

    val disguised = "https://api.vendor.example@other.example.test/v1"

    "be refused when a Connector of this type is created, complete or pending, and nothing is stored" in {
      val before = connectorCount()
      val replies = Seq(
        post("/api/connectors", JsObject("name" -> JsString("cc"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString(disguised),
          "config" -> ccConfig(block(Token)), "credential" -> JsString(Secret))),
        post("/api/connectors/pending", pendingBody(Token, disguised)))
      replies.foreach { reply =>
        reply.status shouldBe StatusCodes.BadRequest
        reply.message should include("user-info")
      }
      connectorCount() shouldBe before
    }

    "be refused by a rotation and by a PATCH, and nothing is written" in {
      val id     = created()
      val before = storedRow(id)
      rotate(id, "baseUrl" -> JsString(disguised), expectedToken).status shouldBe StatusCodes.BadRequest
      val patched = call(routes, HttpMethods.PATCH, s"/api/connectors/$id",
        Some(JsObject("baseUrl" -> JsString("https://someone@api.example.test/v1"))))
      patched.status shouldBe StatusCodes.BadRequest
      patched.message should include("user-info")
      storedRow(id) shouldBe before
    }
  }

  "what the completion page showed" should {

    "be where the secret and the access token go" in {
      val pending = await(connectors.createPending(UserId(userA), "shown", "rest_api", fakes.apiBase, ccConfig(block(fakes.tokenUrl)).compactPrint))
      val id      = pending.id.value
      val token   = post(s"/api/connectors/$id/completion-token", JsObject()).string("token")
      val shown   = lookup(token)
      shown.string("destination") shouldBe fakes.tokenUrl.stripSuffix("/oauth/token")
      shown.string("apiDestination") shouldBe fakes.apiBase

      val before = storedRow(id)
      Seq(
        JsObject("baseUrl" -> JsString("https://other.example.test")),
        JsObject("config" -> ccConfig(block("https://other.example.test/token"))),
        JsObject("config" -> JsObject("authType" -> JsString("none")))
      ).foreach(body => call(routes, HttpMethods.PATCH, s"/api/connectors/$id", Some(body)).status shouldBe StatusCodes.BadRequest)
      storedRow(id) shouldBe before

      post("/api/connectors/completion", JsObject("token" -> JsString(token), "credential" -> JsString(Secret))).status shouldBe StatusCodes.NoContent
      fakes.reset()
      val read = post("/api/sources/test", JsObject("connectorId" -> JsString(id), "endpoint" -> JsString("/items")))
      read.field("ok") shouldBe JsTrue
      fakes.tokenRequests.map(_.authorization) shouldBe Vector(Some(basicOf(ClientId, Secret)))
      fakes.apiRequests.map(_.authorization) shouldBe Vector(Some("Bearer access-token-1"))
    }
  }

  "a stored config holding a U+FFFF" should {

    "still be read as client credentials, and keep the character through a rotation" in {
      val marked = 0xffff.toChar.toString
      val config = JsObject(ccConfig(block(Token)).fields + ("defaultHeaders" -> JsObject("X-Mark" -> JsString(s"a${marked}b"))))
      val id     = await(connectors.create(UserId(userA), "marked", DataSourceKind.RestApi, Base, config.compactPrint, Secret, "marked secret")).id.value
      rotate(id, expectedBase, expectedToken).status shouldBe StatusCodes.OK
      // The response holds the character raw, which only the stored-JSON parse reads.
      StoredJson.parse(call(routes, HttpMethods.GET, s"/api/connectors/$id").text).asJsObject.fields("config").asJsObject.fields("defaultHeaders") shouldBe
        JsObject("X-Mark" -> JsString(s"a${marked}b"))
    }
  }

  private def owner: AuthenticatedUser     =AuthenticatedUser(UserId(userA))
  private def withToken: AuthenticatedUser = owner.copy(tokenId = Some(ApiTokenId(UUID.randomUUID().toString)))
  private lazy val service                 = new ConnectorEntityService(connectors)(typedSystem.executionContext)

  private def patchAs(user: AuthenticatedUser, id: String, baseUrl: Option[String] = None, config: Option[JsObject] = None) =
    await(service.update(ConnectorId(id), UpdateConnectorRequest(None, baseUrl, config), user))

  private def rotateAs(user: AuthenticatedUser, id: String, baseUrl: Option[String] = None, settings: Option[JsObject] = None) =
    await(service.rotateCredential(ConnectorId(id), "next-secret", user, baseUrl, Some(Base), settings, Some(Token)))

  private val Forbidden = Left(classOf[ServiceError.Forbidden])

  "an access token" should {

    val moves: Seq[(String, String => Either[ServiceError, Any])] = Seq(
      "moving the base URL by PATCH"      -> (id => patchAs(withToken, id, baseUrl = Some("https://other.example.test"))),
      "moving the token URL by PATCH"     -> (id => patchAs(withToken, id, config = Some(ccConfig(block("https://other.example.test/token"))))),
      "moving the base URL by rotation"   -> (id => rotateAs(withToken, id, baseUrl = Some("https://other.example.test"))),
      "moving the token URL by rotation"  -> (id => rotateAs(withToken, id, settings = Some(block("https://other.example.test/token"))))
    )

    moves.foreach { case (label, move) =>
      s"get 403 for $label, and nothing is written" in {
        val id     = created()
        val before = storedRow(id)
        move(id).left.map(_.getClass) shouldBe Forbidden
        storedRow(id) shouldBe before
      }
    }

    "replace the secret for the addresses as they are, and for new paths on their origins" in {
      val id = created()
      rotateAs(withToken, id).isRight shouldBe true
      rotateAs(withToken, id, baseUrl = Some("https://api.example.test/v2"), settings = Some(block("https://auth.example.test/oauth/v2"))).isRight shouldBe true
    }

    "change a Connector to none and move it, as for every other type, with the secret deleted" in {
      val id  = created()
      val old = storedRow(id)._3.get
      patchAs(withToken, id, baseUrl = Some("https://open.example.test"), config = Some(JsObject("authType" -> JsString("none")))).isRight shouldBe true
      storedRow(id)._2 shouldBe "https://open.example.test"
      await(db.run(sql"SELECT count(*) FROM connector_credentials WHERE id = $old::uuid".as[Int].head)) shouldBe 0
    }
  }

  /** A stored Connector with a token in the cache of the assembled API. */
  private def cached(): String = {
    val id        = fakeConnector()
    val connector = await(connectors.findByIdOwned(ConnectorId(id), owner)).get
    val settings  = ClientCredentialsSettings(fakes.tokenUrl, ClientId, None, "basic")
    await(signInTokens.token(connector, settings, () => Future.successful(Right(Secret)))).isRight shouldBe true
    id
  }

  private def held(): Int = signInTokens.size

  "the handling instance" should {

    "drop the cached secret after a change to none" in {
      val before = held()
      val id     = cached()
      held() shouldBe before + 1
      call(routes, HttpMethods.PATCH, s"/api/connectors/$id", Some(JsObject("config" -> JsObject("authType" -> JsString("none"))))).status shouldBe StatusCodes.OK
      held() shouldBe before
    }

    "drop the cached secret after a delete" in {
      val before = held()
      val id     = cached()
      call(routes, HttpMethods.DELETE, s"/api/connectors/$id").status shouldBe StatusCodes.NoContent
      held() shouldBe before
    }

    "drop the cached secret after a committed rotation, and keep it after a refused one" in {
      val rotating = new ConnectorEntityService(connectors, resolveHost = FakeOAuthServers.Loopback, isBlocked = FakeOAuthServers.Unblocked,
        oauthSchemes = Set("http"), forgetSignIn = signInTokens.forget)(typedSystem.executionContext)
      val before = held()
      val id     = cached()
      await(rotating.rotateCredential(ConnectorId(id), "next-secret", owner, expectedBaseUrl = Some("http://stale.fake.test"),
        expectedTokenUrl = Some(fakes.tokenUrl))).isLeft shouldBe true
      held() shouldBe before + 1
      await(rotating.rotateCredential(ConnectorId(id), "next-secret", owner, expectedBaseUrl = Some(fakes.apiBase),
        expectedTokenUrl = Some(fakes.tokenUrl))).isRight shouldBe true
      held() shouldBe before
    }
  }
}
