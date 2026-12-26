package com.helio.api.routes.sources

import com.helio.api.{ConnectorMeta, ErrorResponse, JsonProtocols}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ConnectorEntityService
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.net.InetAddress
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** HEL-2274: ask for the credential again when a Connector moves to another address, at the HTTP layer. */
class ConnectorOriginRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres            = _
  private var db: JdbcBackend.Database                      = _
  private var credentialRepo: ConnectorCredentialRepository = _
  private var connectorRepo: ConnectorRepository            = _

  private val Home   = "https://api.example.test/v1"
  private val Away   = "https://other.example.test/v1"
  private val Secret = "made-up-stored-value"

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)(routeEc)
    val key = new Array[Byte](32)
    new SecureRandom().nextBytes(key)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(key), "CONNECTOR_MASTER_KEY_ID" -> "origin-routes-key"))
    )
    credentialRepo = new ConnectorCredentialRepository(ctx, backend)(routeEc)
    connectorRepo  = new ConnectorRepository(ctx, credentialRepo)(routeEc)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def freshUser(): AuthenticatedUser = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@helio.test"}, now())"""))
    AuthenticatedUser(UserId(id))
  }

  private def withToken(user: AuthenticatedUser): AuthenticatedUser = user.copy(tokenId = Some(ApiTokenId(UUID.randomUUID().toString)))

  private def routesFor(user: AuthenticatedUser): Route = {
    implicit val ec: ExecutionContext = routeEc
    val resolve: String => Try[Array[InetAddress]] =
      host => Success(Array(InetAddress.getByName(if (host == "blocked.example.test") "10.0.0.5" else "93.184.216.34")))
    new ConnectorEntityRoutes(new ConnectorEntityService(connectorRepo, resolveHost = resolve), user)(typedSystem).routes
  }

  private def create(user: AuthenticatedUser, config: String = """{"authType":"bearer"}""", secret: String = Secret, baseUrl: String = Home): Connector =
    await(connectorRepo.create(user.id, "conn", DataSourceKind.RestApi, baseUrl, config, secret, "cred"))

  private def pending(user: AuthenticatedUser): Connector =
    await(connectorRepo.createPending(user.id, "pending", DataSourceKind.RestApi, Home, """{"authType":"bearer"}"""))

  private def stored(c: Connector, user: AuthenticatedUser): Connector = await(connectorRepo.findByIdOwned(c.id, user)).get

  private def secretOf(c: Connector, user: AuthenticatedUser): Option[String] =
    await(credentialRepo.decryptForUse(stored(c, user).credentialId.get, user.id))

  private def move(url: String): JsObject = JsObject("baseUrl" -> JsString(url))
  private val noAuthConfig: JsObject      = JsObject("authType" -> JsString("none"))

  private def shouldBeUntouched(c: Connector, user: AuthenticatedUser) = {
    val now = stored(c, user)
    now.baseUrl shouldBe c.baseUrl
    now.name shouldBe c.name
    now.config.parseJson shouldBe c.config.parseJson
    now.credentialId shouldBe c.credentialId
  }

  private def patchOk(c: Connector, user: AuthenticatedUser, body: JsObject): ConnectorMeta =
    Patch(s"/connectors/${c.id.value}", body) ~> routesFor(user) ~> check {
      status shouldBe StatusCodes.OK
      responseAs[ConnectorMeta]
    }

  private def refused(c: Connector, user: AuthenticatedUser, body: JsObject, code: StatusCodes.ClientError): String =
    Patch(s"/connectors/${c.id.value}", body) ~> routesFor(user) ~> check {
      status shouldBe code
      responseAs[ErrorResponse].message
    }

  private def putCredential(c: Connector, user: AuthenticatedUser, fields: (String, String)*) =
    Put(s"/connectors/${c.id.value}/credential", JsObject(fields.map { case (k, v) => k -> (JsString(v): JsValue) }.toMap)) ~> routesFor(user)

  "PATCH /api/connectors/:id moving to another origin" should {
    Seq("another host" -> Away, "another port" -> "https://api.example.test:8443/v1", "another scheme" -> "http://api.example.test/v1").foreach {
      case (label, url) =>
        s"be refused for $label while a credential is stored, saying how to enter it again, and write nothing" in {
          val user = freshUser()
          val c    = create(user)
          val msg  = refused(c, user, JsObject("baseUrl" -> JsString(url), "name" -> JsString("renamed")), StatusCodes.BadRequest)
          msg should include("https://api.example.test")
          msg should include("enter the credential again")
          msg should include("/credential")
          shouldBeUntouched(c, user)
          secretOf(c, user) shouldBe Some(Secret)
        }
    }

    "keep the credential for a path change, another letter case of the host or the default port written out" in {
      val user = freshUser()
      val c    = create(user)
      Seq("https://api.example.test/v2", "https://API.Example.TEST/v3", "https://api.example.test:443/v4").foreach { url =>
        patchOk(c, user, move(url)).baseUrl shouldBe url
        stored(c, user).credentialId shouldBe c.credentialId
      }
    }

    "treat an unchanged base URL as no move" in {
      val user = freshUser()
      val c    = create(user)
      patchOk(c, user, JsObject("baseUrl" -> JsString(Home), "name" -> JsString("renamed"))).name shouldBe "renamed"
      stored(c, user).credentialId shouldBe c.credentialId
    }

    "move a no-auth Connector freely, by a token too" in {
      val user = freshUser()
      val c    = create(user, """{"authType":"none"}""", secret = "")
      patchOk(c, user, move(Away)).baseUrl shouldBe Away
      patchOk(c, withToken(user), move(Home)).baseUrl shouldBe Home
    }

    "move a Connector whose stored credential is empty under an auth kind that uses one" in {
      val user = freshUser()
      val c    = create(user, """{"authType":"bearer"}""", secret = "")
      patchOk(c, withToken(user), move(Away)).baseUrl shouldBe Away
    }

    for ((label, config) <- Seq("a missing" -> "{}", "a none" -> """{"authType":"none"}""", "an unknown" -> """{"authType":"Bearer"}""")) {
      s"retire a secret held under $label authType when the move sends a none config, and refuse it under an unknown config" in {
        val user = freshUser()
        val c    = create(user, config)
        refused(c, user, JsObject("baseUrl" -> JsString(Away), "config" -> JsObject.empty), StatusCodes.BadRequest)
        secretOf(c, user) shouldBe Some(Secret)
        patchOk(c, user, JsObject("baseUrl" -> JsString(Away), "config" -> noAuthConfig))
        secretOf(c, user) shouldBe Some("")
        await(credentialRepo.decryptForUse(c.credentialId.get, user.id)) shouldBe None
      }
    }

    "retire a secret held under a stored none authType on a move that sends no config" in {
      val user = freshUser()
      val c    = create(user, """{"authType":"none"}""")
      patchOk(c, user, move(Away)).baseUrl shouldBe Away
      secretOf(c, user) shouldBe Some("")
      await(credentialRepo.decryptForUse(c.credentialId.get, user.id)) shouldBe None
    }

    Seq("in a session" -> false, "with a personal access token" -> true).foreach { case (label, token) =>
      s"accept a move that also changes the kind to none $label, removing the old credential" in {
        val user   = freshUser()
        val c      = create(user)
        val caller = if (token) withToken(user) else user
        patchOk(c, caller, JsObject("baseUrl" -> JsString(Away), "config" -> noAuthConfig)).baseUrl shouldBe Away
        secretOf(c, user) shouldBe Some("")
        await(credentialRepo.decryptForUse(c.credentialId.get, user.id)) shouldBe None
      }
    }

    "answer 403 to a personal access token and write nothing" in {
      val user = freshUser()
      val c    = create(user)
      val msg  = refused(c, withToken(user), move(Away), StatusCodes.Forbidden)
      msg should include("signed-in session")
      shouldBeUntouched(c, user)
    }

    "still let a token rename, change the path and replace only the credential" in {
      val user  = freshUser()
      val token = withToken(user)
      val c     = create(user)
      patchOk(c, token, JsObject("name" -> JsString("by token"))).name shouldBe "by token"
      patchOk(c, token, move("https://api.example.test/v9")).baseUrl shouldBe "https://api.example.test/v9"
      putCredential(c, token, "credential" -> "made-up-next-value", "expectedBaseUrl" -> "https://api.example.test/v9") ~> check(status shouldBe StatusCodes.OK)
      secretOf(c, user) shouldBe Some("made-up-next-value")
    }

    Seq("alone" -> JsObject.empty, "with a change of authType to none" -> JsObject("config" -> noAuthConfig)).foreach { case (label, extra) =>
      s"refuse to move a pending Connector, $label, whoever asks" in {
        val user = freshUser()
        val c    = pending(user)
        Seq(user, withToken(user)).foreach { caller =>
          val msg = refused(c, caller, JsObject(extra.fields + ("baseUrl" -> JsString(Away))), StatusCodes.BadRequest)
          msg should include("waiting for its credential")
        }
        val now = stored(c, user)
        now.baseUrl shouldBe Home
        now.isPending shouldBe true
        now.config.parseJson shouldBe c.config.parseJson
      }
    }
  }

  "the 403 for a token's move" should {
    "answer another user's Connector exactly as an absent one, on both routes, in a session and with a token" in {
      val owner    = freshUser()
      val stranger = freshUser()
      val c        = create(owner)
      val absent   = UUID.randomUUID().toString
      val body     = JsObject("credential" -> JsString("made-up-next-value"), "baseUrl" -> JsString(Away))

      def answer(req: HttpRequest, caller: AuthenticatedUser): (StatusCode, String) =
        req ~> routesFor(caller) ~> check((status, responseAs[String]))

      Seq(stranger, withToken(stranger)).foreach { caller =>
        Seq[String => HttpRequest](
          id => Patch(s"/connectors/$id", move(Away)),
          id => Put(s"/connectors/$id/credential", body)
        ).foreach { request =>
          val foreign = answer(request(c.id.value), caller)
          foreign._1 shouldBe StatusCodes.NotFound
          foreign shouldBe answer(request(absent), caller)
        }
      }
      // Control: the same two requests reach the 403 for the owner's own token.
      answer(Patch(s"/connectors/${c.id.value}", move(Away)), withToken(owner))._1 shouldBe StatusCodes.Forbidden
      answer(Put(s"/connectors/${c.id.value}/credential", body), withToken(owner))._1 shouldBe StatusCodes.Forbidden
      shouldBeUntouched(c, owner)
      secretOf(c, owner) shouldBe Some(Secret)
    }
  }

  "PUT /api/connectors/:id/credential with a base URL" should {
    "save the new address and its credential together, and drop the old one" in {
      val user = freshUser()
      val c    = create(user)
      putCredential(c, user, "credential" -> "made-up-next-value", "baseUrl" -> s"  $Away  ") ~> check {
        status shouldBe StatusCodes.OK
        responseAs[ConnectorMeta].baseUrl shouldBe Away
        responseAs[String] should not include "made-up-next-value"
      }
      stored(c, user).baseUrl shouldBe Away
      secretOf(c, user) shouldBe Some("made-up-next-value")
      await(credentialRepo.decryptForUse(c.credentialId.get, user.id)) shouldBe None
    }

    Seq("empty" -> "  ", "not permitted by the egress policy" -> "https://blocked.example.test").foreach { case (label, url) =>
      s"change nothing when the base URL is $label" in {
        val user = freshUser()
        val c    = create(user)
        putCredential(c, user, "credential" -> "made-up-next-value", "baseUrl" -> url) ~> check(status shouldBe StatusCodes.BadRequest)
        shouldBeUntouched(c, user)
        secretOf(c, user) shouldBe Some(Secret)
      }
    }

    "answer 403 to a token that moves a credentialed Connector, and write nothing" in {
      val user = freshUser()
      val c    = create(user)
      putCredential(c, withToken(user), "credential" -> "made-up-next-value", "baseUrl" -> Away) ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[ErrorResponse].message should include("signed-in session")
      }
      shouldBeUntouched(c, user)
      secretOf(c, user) shouldBe Some(Secret)
    }

    "let a token keep the origin, or move a Connector that stores no secret" in {
      val user = freshUser()
      val c    = create(user)
      putCredential(c, withToken(user), "credential" -> "made-up-next-value", "baseUrl" -> "https://api.example.test/v7") ~> check(status shouldBe StatusCodes.OK)
      stored(c, user).baseUrl shouldBe "https://api.example.test/v7"
      val empty = create(user, """{"authType":"none"}""", secret = "")
      putCredential(empty, withToken(user), "credential" -> "made-up-next-value", "baseUrl" -> Away) ~> check(status shouldBe StatusCodes.OK)
    }

    Seq("the credential alone" -> Seq.empty[(String, String)], "a new address" -> Seq("baseUrl" -> Away)).foreach { case (label, extra) =>
      s"answer 409 and write nothing for $label when the stored address is not the one the caller saw" in {
        val user   = freshUser()
        val c      = create(user)
        val fields = Seq("credential" -> "made-up-next-value", "expectedBaseUrl" -> "https://seen.example.test/v1") ++ extra
        putCredential(c, user, fields: _*) ~> check {
          status shouldBe StatusCodes.Conflict
          responseAs[ErrorResponse].message should include("reload")
        }
        shouldBeUntouched(c, user)
        secretOf(c, user) shouldBe Some(Secret)
      }
    }

    "write when the stored address is the one the caller saw" in {
      val user = freshUser()
      val c    = create(user)
      putCredential(c, user, "credential" -> "made-up-next-value", "expectedBaseUrl" -> Home) ~> check(status shouldBe StatusCodes.OK)
      secretOf(c, user) shouldBe Some("made-up-next-value")
      putCredential(c, user, "credential" -> "made-up-last-value", "baseUrl" -> Away, "expectedBaseUrl" -> Home) ~> check(status shouldBe StatusCodes.OK)
      stored(c, user).baseUrl shouldBe Away
    }

    "refuse a request that names no address, in a session and with a token, and write nothing" in {
      val user = freshUser()
      val c    = create(user)
      Seq(user, withToken(user)).foreach { caller =>
        putCredential(c, caller, "credential" -> "made-up-next-value") ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message should include("expectedBaseUrl")
        }
      }
      shouldBeUntouched(c, user)
      secretOf(c, user) shouldBe Some(Secret)
    }

    "answer 403, not 409, to a token that would move the Connector from an address it no longer has" in {
      val user = freshUser()
      val c    = create(user)
      putCredential(c, withToken(user), "credential" -> "made-up-next-value", "baseUrl" -> Away, "expectedBaseUrl" -> "https://seen.example.test/v1") ~> check(
        status shouldBe StatusCodes.Forbidden
      )
      shouldBeUntouched(c, user)
    }

    "still refuse a pending Connector" in {
      val user = freshUser()
      val c    = pending(user)
      putCredential(c, user, "credential" -> "made-up-next-value", "baseUrl" -> Away) ~> check(status shouldBe StatusCodes.BadRequest)
      stored(c, user).baseUrl shouldBe Home
      stored(c, user).isPending shouldBe true
    }
  }
}
