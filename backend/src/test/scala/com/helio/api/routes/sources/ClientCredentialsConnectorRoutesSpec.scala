package com.helio.api.routes.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.model.{AuthenticatedUser, Connector, ConnectorId, UserId}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.ServiceError
import com.helio.services.sources.ConnectorEntityService
import com.helio.testsupport.ClientCredentialsApiHarness
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future}

/** HEL-595: what a client-credentials Connector may hold (D1), where its secret may be sent (D5) and how an agent prepares one (D7),
 *  through the assembled `/api` routes. */
class ClientCredentialsConnectorRoutesSpec extends ClientCredentialsApiHarness {

  private lazy val routes: Route = newRoutes()

  private val Base  = "https://api.example.test/v1"
  private val Token = "https://auth.example.test/oauth/token"

  private def createBody(config: JsValue, baseUrl: String = Base, credential: String = Secret, kind: String = "rest_api"): JsObject =
    JsObject("name" -> JsString("cc"), "kind" -> JsString(kind), "baseUrl" -> JsString(baseUrl), "config" -> config, "credential" -> JsString(credential))

  private def post(body: JsValue): Reply                    = call(routes, HttpMethods.POST, "/api/connectors", Some(body))
  private def patch(id: String, body: JsValue): Reply       = call(routes, HttpMethods.PATCH, s"/api/connectors/$id", Some(body))
  private def rotate(id: String, body: JsValue): Reply      = call(routes, HttpMethods.PUT, s"/api/connectors/$id/credential", Some(body))
  private def read(id: String): Reply                       = call(routes, HttpMethods.GET, s"/api/connectors/$id")

  private def created(): String = {
    val reply = post(createBody(ccConfig(block(Token))))
    reply.status shouldBe StatusCodes.Created
    reply.string("id")
  }

  private def storedRow(id: String): (String, String, Option[String]) =
    await(db.run(sql"SELECT config::text, base_url, credential_id::text FROM connectors WHERE id = $id::uuid".as[(String, String, Option[String])].head))

  private def connectorCount(): Int = await(db.run(sql"SELECT count(*) FROM connectors".as[Int].head))

  private def credentialExists(id: String): Boolean =
    await(db.run(sql"SELECT count(*) FROM connector_credentials WHERE id = $id::uuid".as[Int].head)) == 1

  "creating a client-credentials Connector" should {

    "store the normalised block and answer without any secret" in {
      val config = JsObject("authType" -> JsString("oauth2_client_credentials"),
        "clientCredentials" -> JsObject("tokenUrl" -> JsString(Token), "clientId" -> JsString(ClientId), "scope" -> JsString("  read write ")))
      val reply = post(createBody(config))
      reply.status shouldBe StatusCodes.Created
      reply.field("config").asJsObject.fields("clientCredentials") shouldBe JsObject(
        "tokenUrl" -> JsString(Token), "clientId" -> JsString(ClientId), "scope" -> JsString("read write"), "clientAuth" -> JsString("basic"))
      secretForms().foreach(f => reply.text should not include f)
      storedRow(reply.string("id"))._1 should not include Secret
    }

    val pasted = "PASTED-SECRET-VALUE-42"
    val refusals: Seq[(String, JsObject, String)] = Seq(
      ("a clientSecret key in the block", createBody(ccConfig(block(Token, "clientSecret" -> JsString(pasted)))), "clientSecret"),
      ("a clientSecret key beside the block",
        createBody(JsObject(ccConfig(block(Token)).fields + ("clientSecret" -> JsString(pasted)))), "clientSecret"),
      ("a block under another auth type", createBody(JsObject("authType" -> JsString("bearer"), "clientCredentials" -> block(Token))), "authType"),
      ("a block with no auth type", createBody(JsObject("clientCredentials" -> block(Token))), "authType"),
      ("an http base URL", createBody(ccConfig(block(Token)), baseUrl = "http://api.example.test"), "https"),
      ("an http token URL", createBody(ccConfig(block("http://auth.example.test/token"))), "https"),
      ("a token URL with user-info", createBody(ccConfig(block("https://u:p@auth.example.test/token"))), "tokenUrl"),
      ("a token URL with a query", createBody(ccConfig(block("https://auth.example.test/token?a=1"))), "tokenUrl"),
      ("a token URL with a fragment", createBody(ccConfig(block("https://auth.example.test/token#x"))), "tokenUrl"),
      ("a token URL on a loopback address", createBody(ccConfig(block("https://127.0.0.1/token"))), "disallowed"),
      ("no client secret", createBody(ccConfig(block(Token)), credential = ""), "credential"),
      ("a non-ASCII client id", createBody(ccConfig(block(Token, "clientId" -> JsString("é")))), "clientId"),
      ("a scope with a double space", createBody(ccConfig(block(Token, "scope" -> JsString("a  b")))), "scope"),
      ("an unknown clientAuth", createBody(ccConfig(block(Token, "clientAuth" -> JsString("jwt")))), "clientAuth"),
      ("a non-REST kind", createBody(ccConfig(block(Token)), kind = "sql"), "rest_api")
    )

    refusals.foreach { case (label, body, mention) =>
      s"refuse $label with 400 and store nothing" in {
        val before = connectorCount()
        val reply  = post(body)
        reply.status shouldBe StatusCodes.BadRequest
        reply.message should include(mention)
        reply.text should not include pasted
        connectorCount() shouldBe before
      }
    }
  }

  "the client-server fixture" should {
    // The frontend builds `createRequest` and reads `lookupResponse` from the same file.
    "be accepted as written and answered as written" in {
      val fixture = Files.readString(Paths.get("../shared-test-fixtures/connectors/client-credentials.json")).parseJson.asJsObject
      val request = fixture.fields("createRequest").asJsObject
      val reply   = post(request)
      reply.status shouldBe StatusCodes.Created
      reply.field("config").asJsObject.fields("clientCredentials") shouldBe request.fields("config").asJsObject.fields("clientCredentials")

      val pending = JsObject(request.fields("config").asJsObject.fields ++
        Seq("name", "kind", "baseUrl").map(k => k -> request.fields(k)))
      val minted = call(routes, HttpMethods.POST, "/api/connectors/pending", Some(pending))
      minted.status shouldBe StatusCodes.OK
      val lookup = call(routes, HttpMethods.POST, "/api/connectors/completion/lookup", Some(JsObject("token" -> JsString(minted.string("token")))))
      lookup.json shouldBe fixture.fields("lookupResponse")
    }
  }

  "PATCH on a client-credentials Connector" should {

    "accept the name, headers, the same block and a path change on the same origin" in {
      val id = created()
      patch(id, JsObject("name" -> JsString("renamed"), "baseUrl" -> JsString("https://api.example.test:443/v2"))).status shouldBe StatusCodes.OK
      patch(id, JsObject("config" -> JsObject(ccConfig(block(Token)).fields + ("defaultHeaders" -> JsObject("X-A" -> JsString("1")))))).status shouldBe StatusCodes.OK
      // A config without the block keeps the stored one.
      patch(id, JsObject("config" -> JsObject("authType" -> JsString("oauth2_client_credentials")))).status shouldBe StatusCodes.OK
      read(id).field("config").asJsObject.fields("clientCredentials").asJsObject.fields("tokenUrl") shouldBe JsString(Token)
    }

    val changes: Seq[(String, JsObject)] = Seq(
      "another token URL"   -> JsObject("config" -> ccConfig(block("https://other.example.test/token"))),
      "another client id"   -> JsObject("config" -> ccConfig(block(Token, "clientId" -> JsString("other")))),
      "a new scope"         -> JsObject("config" -> ccConfig(block(Token, "scope" -> JsString("admin")))),
      "another base host"   -> JsObject("baseUrl" -> JsString("https://other.example.test/v1")),
      "another base port"   -> JsObject("baseUrl" -> JsString("https://api.example.test:8443/v1")),
      "a http base URL"     -> JsObject("baseUrl" -> JsString("http://api.example.test/v1")),
      "no authType"         -> JsObject("config" -> JsObject("defaultHeaders" -> JsObject())),
      "a numeric authType"  -> JsObject("config" -> JsObject("authType" -> JsNumber(1))),
      "a change to bearer"  -> JsObject("config" -> JsObject("authType" -> JsString("bearer"))),
      "none with a block"   -> JsObject("config" -> JsObject("authType" -> JsString("none"), "clientCredentials" -> block(Token))),
      "an unknown key"      -> JsObject("config" -> JsObject(ccConfig(block(Token)).fields + ("clientSecret" -> JsString("PASTED-42"))))
    )

    changes.foreach { case (label, body) =>
      s"refuse $label with 400 and leave the row unchanged" in {
        val id     = created()
        val before = storedRow(id)
        val reply  = patch(id, body)
        reply.status shouldBe StatusCodes.BadRequest
        reply.text should not include "PASTED-42"
        storedRow(id) shouldBe before
      }
    }

    "delete the secret and the block on a change to none, with another origin in the same request" in {
      val id  = created()
      val old = storedRow(id)._3.get
      patch(id, JsObject("baseUrl" -> JsString("https://open.example.test"), "config" -> JsObject("authType" -> JsString("none")))).status shouldBe StatusCodes.OK
      val (config, baseUrl, _) = storedRow(id)
      config should not include "clientCredentials"
      baseUrl shouldBe "https://open.example.test"
      credentialExists(old) shouldBe false
    }

    "refuse a change into client credentials" in {
      val bearer = post(createBody(JsObject("authType" -> JsString("bearer")), credential = "tok")).string("id")
      val before = storedRow(bearer)
      patch(bearer, JsObject("config" -> ccConfig(block(Token)))).status shouldBe StatusCodes.BadRequest
      storedRow(bearer) shouldBe before
    }
  }

  "PUT /credential on a client-credentials Connector" should {

    "apply a new secret, base URL and settings together and delete the old secret" in {
      val id  = created()
      val old = storedRow(id)._3.get
      patch(id, JsObject("config" -> JsObject(ccConfig(block(Token)).fields + ("defaultHeaders" -> JsObject("X-Keep" -> JsString("1")))))).status shouldBe StatusCodes.OK
      val reply = rotate(id, JsObject("credential" -> JsString("new-secret"), "baseUrl" -> JsString("https://other.example.test"),
        "clientCredentials" -> block("https://auth2.example.test/token")))
      reply.status shouldBe StatusCodes.OK
      reply.text should not include "new-secret"
      val (config, baseUrl, credential) = storedRow(id)
      baseUrl shouldBe "https://other.example.test"
      config should include("auth2.example.test")
      config should include("X-Keep")
      credential should not be Some(old)
      credentialExists(old) shouldBe false
    }

    "accept a new secret for the addresses as they are" in {
      val id = created()
      rotate(id, JsObject("credential" -> JsString("next"), "expectedBaseUrl" -> JsString(Base), "expectedTokenUrl" -> JsString(Token))).status shouldBe StatusCodes.OK
    }

    "validate the new destination as a create does, and write nothing" in {
      val id     = created()
      val before = storedRow(id)
      val expectedBase  = "expectedBaseUrl"  -> JsString(Base)
      val expectedToken = "expectedTokenUrl" -> JsString(Token)
      Seq(
        JsObject("credential" -> JsString("s"), "clientCredentials" -> block("http://auth.example.test/token"), expectedBase),
        JsObject("credential" -> JsString("s"), "clientCredentials" -> block("https://127.0.0.1/token"), expectedBase),
        JsObject("credential" -> JsString("s"), "clientCredentials" -> block(Token, "clientSecret" -> JsString("PASTED-42")), expectedBase),
        JsObject("credential" -> JsString("s"), "baseUrl" -> JsString("http://api.example.test"), expectedToken)
      ).foreach { body =>
        val reply = rotate(id, body)
        reply.status shouldBe StatusCodes.BadRequest
        reply.text should not include "PASTED-42"
      }
      storedRow(id) shouldBe before
    }

    "refuse the two new fields for any other auth type" in {
      val bearer = post(createBody(JsObject("authType" -> JsString("bearer")), credential = "tok")).string("id")
      val before = storedRow(bearer)
      val expectedBase = "expectedBaseUrl" -> JsString(Base)
      rotate(bearer, JsObject("credential" -> JsString("t2"), expectedBase, "expectedTokenUrl" -> JsString(Token))).status shouldBe StatusCodes.BadRequest
      rotate(bearer, JsObject("credential" -> JsString("t2"), expectedBase, "clientCredentials" -> block(Token))).status shouldBe StatusCodes.BadRequest
      storedRow(bearer) shouldBe before
    }
  }

  "a pending client-credentials Connector" should {

    def pendingBody(fields: (String, JsValue)*): JsObject = JsObject(Map[String, JsValue](
      "name" -> JsString("pending cc"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString(Base),
      "authType" -> JsString("oauth2_client_credentials"), "clientCredentials" -> block(Token)) ++ fields)

    def mint(body: JsObject = pendingBody()): Reply = call(routes, HttpMethods.POST, "/api/connectors/pending", Some(body))

    "be minted without a secret, show the token URL and client id to the link holder, and take the secret on completion" in {
      val minted = mint()
      minted.status shouldBe StatusCodes.OK
      val id     = minted.string("connectorId")
      val lookup = call(routes, HttpMethods.POST, "/api/connectors/completion/lookup", Some(JsObject("token" -> JsString(minted.string("token")))))
      // One address: where the secret typed on the page goes.
      lookup.string("destination") shouldBe "https://auth.example.test"
      lookup.json.fields.keySet should not contain "tokenUrl"
      lookup.string("clientId") shouldBe ClientId

      // lookup, then patch, then submit: every patch is refused and the secret binds to what the page showed
      val before = storedRow(id)
      patch(id, JsObject("config" -> JsObject("authType" -> JsString("none")))).status shouldBe StatusCodes.BadRequest
      patch(id, JsObject("config" -> ccConfig(block("https://other.example.test/token")))).status shouldBe StatusCodes.BadRequest
      patch(id, JsObject("baseUrl" -> JsString("https://other.example.test"))).status shouldBe StatusCodes.BadRequest
      patch(id, JsObject("config" -> JsObject("defaultHeaders" -> JsObject()))).status shouldBe StatusCodes.BadRequest
      storedRow(id) shouldBe before

      call(routes, HttpMethods.POST, "/api/connectors/completion",
        Some(JsObject("token" -> JsString(minted.string("token")), "credential" -> JsString(Secret)))).status shouldBe StatusCodes.NoContent
      storedRow(id)._1 shouldBe before._1
      storedRow(id)._3 should not be empty
    }

    "refuse an unknown key inside or beside the block, and a secret" in {
      val before = connectorCount()
      Seq(
        pendingBody("clientCredentials" -> block(Token, "clientSecret" -> JsString("PASTED-42"))),
        pendingBody("clientSecret" -> JsString("PASTED-42")),
        pendingBody("apiKeyName" -> JsString("k")),
        pendingBody("authType" -> JsString("bearer"))
      ).foreach { body =>
        val reply = mint(body)
        reply.status shouldBe StatusCodes.BadRequest
        reply.text should not include "PASTED-42"
      }
      connectorCount() shouldBe before
    }

    "re-mint onto the same row, and fork on another token URL" in {
      val first = mint().string("connectorId")
      mint().string("connectorId") shouldBe first
      mint(pendingBody("clientCredentials" -> block("https://auth3.example.test/token"))).string("connectorId") should not be first
    }
  }

  "a rotation that first read the connector as pending, completed before its write" should {
    "be refused, leaving the completed secret and both addresses as they were" in {
      val ec: ExecutionContext = typedSystem.executionContext
      val owner   = AuthenticatedUser(UserId(userA))
      val pending = await(connectors.createPending(owner.id, "p", "rest_api", Base, ccConfig(block(Token)).compactPrint))
      val typed   = await(connectors.encryptCredential(owner.id, "completed", "first-secret"))
      val reads   = new AtomicInteger(0)
      val racing = new ConnectorRepository(ctx, credentials)(ec) {
        // The completion lands right after the service's first read.
        override def findByIdOwned(id: ConnectorId, u: AuthenticatedUser): Future[Option[Connector]] = {
          val first = reads.getAndIncrement() == 0
          super.findByIdOwned(id, u).flatMap { found =>
            if (!first) Future.successful(found)
            else db.run(sqlu"UPDATE connectors SET credential_id = ${typed.id.value}::uuid WHERE id = ${id.value}::uuid").map(_ => found)(ec)
          }(ec)
        }
      }
      val before = storedRow(pending.id.value)
      val result = await(new ConnectorEntityService(racing)(ec).rotateCredential(pending.id, "secret-for-another-host", owner,
        Some("https://other.example.test"), Some(Base), Some(block("https://auth2.example.test/token")), Some(Token)))
      result.left.map(_.getClass) shouldBe Left(classOf[ServiceError.BadRequest])
      storedRow(pending.id.value) shouldBe before.copy(_3 = Some(typed.id.value))
    }
  }

  "a write that loses a race" should {

    /** Holds the row, applies `concurrent`, lets `op` block on the lock, then commits. */
    def racing[A](id: String, concurrent: String)(op: => Future[A]): A = {
      val connection = db.source.createConnection()
      try {
        connection.setAutoCommit(false)
        val statement = connection.createStatement()
        statement.execute(s"SELECT 1 FROM connectors WHERE id = '$id' FOR UPDATE")
        statement.execute(s"UPDATE connectors SET $concurrent WHERE id = '$id'")
        val running  = op
        val deadline = System.nanoTime() + 10000000000L
        while (!running.isCompleted && System.nanoTime() < deadline &&
               await(db.run(sql"SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'".as[Int].head)) == 0) Thread.sleep(20)
        connection.commit()
        await(running)
      } finally connection.close()
    }

    lazy val service = new ConnectorEntityService(connectors)(typedSystem.executionContext)
    val rekeyed      = "config = jsonb_set(config, '{clientCredentials,clientId}', '\"other\"')"
    val toNone       = "config = '{\"authType\":\"none\"}'::jsonb"
    def user         = AuthenticatedUser(UserId(userA))

    Seq("a concurrent re-key" -> rekeyed, "a concurrent change to none" -> toNone).foreach { case (label, concurrent) =>
      s"answer 409 and write nothing: a PATCH against $label" in {
        val id = created()
        val result = racing(id, concurrent)(service.update(ConnectorId(id), UpdateConnectorRequest(Some("late"), None, None), user))
        result.left.map(_.getClass) shouldBe Left(classOf[ServiceError.Conflict])
        await(db.run(sql"SELECT name FROM connectors WHERE id = $id::uuid".as[String].head)) shouldBe "cc"
      }

      s"answer 409 and keep the old secret: a secret-only rotation against $label" in {
        val id  = created()
        val old = storedRow(id)._3
        val result = racing(id, concurrent)(service.rotateCredential(ConnectorId(id), "late-secret", user,
          expectedBaseUrl = Some(Base), expectedTokenUrl = Some(Token)))
        result.left.map(_.getClass) shouldBe Left(classOf[ServiceError.Conflict])
        storedRow(id)._3 shouldBe old
      }
    }
  }
}
