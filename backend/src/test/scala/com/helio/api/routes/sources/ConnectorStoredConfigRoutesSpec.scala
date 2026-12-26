package com.helio.api.routes.sources

import com.helio.api.JsonProtocols
import com.helio.domain.connectors.GoogleSheetsApi
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.sources.ConnectorEntityService
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.FeatureFlagTestSupport.sheetsOnGate
import com.helio.testsupport.StorableValues.RawChar
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpRequest, StatusCode, StatusCodes}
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
import scala.util.Success

/** HEL-2270: a Connector config that spray's plain parser cannot read back (U+FFFF, which `jsonb` writes raw, or a number it writes out
 *  past 100 characters), at the HTTP layer: the answers, and the credential decisions made from the stored config (HEL-2274). */
class ConnectorStoredConfigRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres            = _
  private var db: JdbcBackend.Database                      = _
  private var credentialRepo: ConnectorCredentialRepository = _
  private var connectorRepo: ConnectorRepository            = _

  private val Home   = "https://api.example.test/v1"
  private val Away   = "https://other.example.test/v1"
  private val Secret = "made-up-stored-value"
  private val Escape = "\\uffff"

  /** (label, the JSON a request sends, the text stored directly). */
  private val hardValues = Seq(("U+FFFF", "\"a\\uffffb\"", "\"a" + RawChar + "b\""), ("1e150", "1e150", "1e150"))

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
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(key), "CONNECTOR_MASTER_KEY_ID" -> "config-routes-key"))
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

  private def routesFor(user: AuthenticatedUser, gate: FeatureGate): Route = {
    implicit val ec: ExecutionContext = routeEc
    val service = new ConnectorEntityService(
      connectorRepo,
      resolveHost = _ => Success(Array(InetAddress.getByName("93.184.216.34"))),
      featureGate = gate
    )
    new ConnectorEntityRoutes(service, user)(typedSystem).routes
  }

  private def send(request: HttpRequest, user: AuthenticatedUser, gate: FeatureGate = sheetsOnGate): (StatusCode, String) =
    request ~> routesFor(user, gate) ~> check((status, responseAs[String]))

  private def json(text: String) = HttpEntity(ContentTypes.`application/json`, text)

  private def patch(c: Connector, user: AuthenticatedUser, body: String, gate: FeatureGate = sheetsOnGate): (StatusCode, String) =
    send(Patch(s"/connectors/${c.id.value}", json(body)), user, gate)

  private def create(user: AuthenticatedUser, config: String, secret: String = Secret, baseUrl: String = Home): Connector =
    await(connectorRepo.create(user.id, "conn", DataSourceKind.RestApi, baseUrl, config, secret, "cred"))

  private def bearer(user: AuthenticatedUser, value: String): Connector = create(user, s"""{"authType":"bearer","note":$value}""")

  private def sheets(user: AuthenticatedUser, value: String): Connector =
    create(user, s"""{"authType":"oauth2","oauthProvider":"google_sheets","note":$value}""", secret = "", baseUrl = GoogleSheetsApi.BaseUrl)

  private def stored(c: Connector, user: AuthenticatedUser): Connector = await(connectorRepo.findByIdOwned(c.id, user)).get

  private def secretOf(c: Connector, user: AuthenticatedUser): Option[String] =
    await(credentialRepo.decryptForUse(stored(c, user).credentialId.get, user.id))

  private def shouldBeUntouched(c: Connector, user: AuthenticatedUser, secret: String = Secret) = {
    val now = stored(c, user)
    now.baseUrl shouldBe c.baseUrl
    StoredJson.parse(now.config) shouldBe StoredJson.parse(c.config)
    now.credentialId shouldBe c.credentialId
    secretOf(c, user) shouldBe Some(secret)
  }

  private def configOf(body: String): JsObject = StoredJson.parse(body).asJsObject.fields("config").asJsObject

  hardValues.foreach { case (label, sent, raw) =>
    s"a Connector config holding $label" should {
      Seq("in a session" -> false, "with a token" -> true).foreach { case (who, token) =>
        s"answer 200 to a move that sends a none config $who, with the old secret gone" in {
          val user   = freshUser()
          val c      = create(user, """{"authType":"bearer"}""")
          val caller = if (token) withToken(user) else user
          val (code, body) = patch(c, caller, s"""{"baseUrl":"$Away","config":{"authType":"none","note":$sent}}""")
          code shouldBe StatusCodes.OK
          configOf(body).fields("authType") shouldBe JsString("none")
          stored(c, user).baseUrl shouldBe Away
          secretOf(c, user) shouldBe Some("")
          await(credentialRepo.decryptForUse(c.credentialId.get, user.id)) shouldBe None
        }
      }

      "answer 200 to the same edit without a move, retiring the secret" in {
        val user = freshUser()
        val c    = create(user, """{"authType":"bearer"}""")
        patch(c, user, s"""{"config":{"authType":"none","note":$sent}}""")._1 shouldBe StatusCodes.OK
        stored(c, user).baseUrl shouldBe Home
        secretOf(c, user) shouldBe Some("")
      }

      "answer 200 when it is read, listed or renamed" in {
        val user = freshUser()
        val c    = bearer(user, raw)
        val (readCode, readBody) = send(Get(s"/connectors/${c.id.value}"), user)
        readCode shouldBe StatusCodes.OK
        configOf(readBody).fields("note") shouldBe StoredJson.parse(raw)
        send(Get("/connectors"), user)._1 shouldBe StatusCodes.OK
        patch(c, user, """{"name":"renamed"}""")._1 shouldBe StatusCodes.OK
        secretOf(c, user) shouldBe Some(Secret)
      }

      // Guard: both HEL-2274 rules are decided on the locked row in the repository.
      "still not be moved by a token, or by a session without the credential" in {
        val user = freshUser()
        val c    = bearer(user, raw)
        patch(c, withToken(user), s"""{"baseUrl":"$Away"}""")._1 shouldBe StatusCodes.Forbidden
        patch(c, user, s"""{"baseUrl":"$Away"}""")._1 shouldBe StatusCodes.BadRequest
        shouldBeUntouched(c, user)
      }

      "keep an oauth2 Connector oauth2" in {
        val user         = freshUser()
        val c            = sheets(user, raw)
        val (code, body) = patch(c, user, """{"config":{"authType":"bearer"}}""")
        code shouldBe StatusCodes.BadRequest
        body should include("cannot change its authType")
        shouldBeUntouched(c, user, secret = "")
      }

      "keep a Sheets Connector at the Sheets address on an edit of the address alone" in {
        val user = freshUser()
        val c    = sheets(user, raw)
        patch(c, user, s"""{"baseUrl":"$Away"}""")._1 shouldBe StatusCodes.BadRequest
        shouldBeUntouched(c, user, secret = "")
      }

      "still ask the Sheets feature flag before editing a Sheets Connector" in {
        val user         = freshUser()
        val c            = sheets(user, raw)
        val (code, body) = patch(c, user, s"""{"baseUrl":"$Away"}""", FeatureGate.Closed)
        code shouldBe StatusCodes.Forbidden
        body should include("FEATURE_OFF")
        shouldBeUntouched(c, user, secret = "")
      }

      "bind no credential to an oauth2 Connector on rotation" in {
        val user = freshUser()
        val c    = sheets(user, raw)
        val (code, body) = send(
          Put(s"/connectors/${c.id.value}/credential", json(s"""{"credential":"made-up-next-value","expectedBaseUrl":"${c.baseUrl}"}""")),
          user
        )
        code shouldBe StatusCodes.BadRequest
        body should include("no credential to rotate")
        shouldBeUntouched(c, user, secret = "")
      }
    }
  }

  // A sent config is re-printed with U+FFFF raw (a long number is re-printed short, so only the character applies here).
  "a sent config holding U+FFFF" should {
    "be checked against the oauth2 rules, keeping the secret when they refuse it" in {
      val user = freshUser()
      val c    = create(user, """{"authType":"bearer"}""")
      val (code, body) = patch(c, user, s"""{"config":{"authType":"oauth2","note":"$Escape"}}""")
      code shouldBe StatusCodes.BadRequest
      body should include("oauthProvider is required")
      shouldBeUntouched(c, user)
    }

    "not be read as leaving oauth2 when it stays oauth2" in {
      val user = freshUser()
      val c    = sheets(user, "\"plain\"")
      val (code, _) = patch(c, user, s"""{"config":{"authType":"oauth2","oauthProvider":"google_sheets","note":"$Escape"}}""")
      code shouldBe StatusCodes.OK
    }
  }
}
