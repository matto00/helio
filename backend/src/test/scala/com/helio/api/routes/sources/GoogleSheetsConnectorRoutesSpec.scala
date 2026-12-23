package com.helio.api.routes.sources

import com.helio.api.{ConnectorMeta, ConnectorsResponse, ErrorResponse, JsonProtocols}
import com.helio.domain.connectors.ConnectorAuthShape
import com.helio.domain.model.{AuthenticatedUser, DataSourceKind, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepository}
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.{ConnectorCompletionService, ConnectorEntityService}
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.FeatureFlagTestSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-504 5.2: the Google Sheets connector shape through the real `/api/connectors` routes: create, the refusals, the merged check of an
 *  update, a rotation refusal, the survival of `oauthProvider` across an update, and the pending-connector refusal. */
class GoogleSheetsConnectorRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var connectorRepo: ConnectorRepository = _
  private var completion: ConnectorCompletionService = _

  private val ownerId = UUID.randomUUID().toString
  private val user    = AuthenticatedUser(UserId(ownerId))
  private val Sheets  = "https://sheets.googleapis.com/v4"

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx   = new DbContext(db, db)(routeEc)
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel504-routes-key"))
    )
    connectorRepo = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, backend)(routeEc))(routeEc)
    completion    = new ConnectorCompletionService(connectorRepo, new ConnectorCompletionTokenRepository(ctx)(routeEc))(routeEc)
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"$ownerId@hel504.test"}, now())"""))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  private def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    // HEL-2216 D2b: Sheets is off by default; this spec exercises Sheets connectors, so it passes an explicit Sheets-on gate as set-up.
    new ConnectorEntityRoutes(new ConnectorEntityService(connectorRepo, featureGate = FeatureFlagTestSupport.sheetsOnGate), user)(typedSystem).routes
  }

  private val sheetsConfig = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))

  private def body(name: String, config: JsValue = sheetsConfig, baseUrl: String = Sheets, kind: String = DataSourceKind.RestApi, credential: String = ""): JsObject =
    JsObject("name" -> JsString(name), "kind" -> JsString(kind), "baseUrl" -> JsString(baseUrl), "config" -> config, "credential" -> JsString(credential))

  private def connectorCount(): Int = await(connectorRepo.findAll(user)).size

  private def createSheets(name: String): ConnectorMeta =
    Post("/connectors", body(name)) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[ConnectorMeta]
    }

  "POST /api/connectors with oauth2 + google_sheets" should {
    "create a connector that is not pending and lists its provider" in {
      val created = createSheets("Sheets A")
      created.pending shouldBe false
      created.config.asJsObject.fields("oauthProvider") shouldBe JsString("google_sheets")
      Get("/connectors") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val listed = responseAs[ConnectorsResponse].items.find(_.id == created.id).get
        listed.config.asJsObject.fields("authType") shouldBe JsString("oauth2")
        listed.config.asJsObject.fields("oauthProvider") shouldBe JsString("google_sheets")
      }
    }

    "store the shipped google_sheets brand (HEL-514) and refuse it on a non-Sheets shape" in {
      val withBrand = JsObject(sheetsConfig.fields + ("brand" -> JsString("google_sheets")))
      Post("/connectors", body("Branded Sheets", config = withBrand)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[ConnectorMeta].config.asJsObject.fields("brand") shouldBe JsString("google_sheets")
      }
      val before = connectorCount()
      val bearerWithSheetsBrand = JsObject("authType" -> JsString("none"), "brand" -> JsString("google_sheets"))
      Post("/connectors", body("Wrong shape", config = bearerWithSheetsBrand, baseUrl = "https://api.example.com")) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      connectorCount() shouldBe before
    }

    "accept the base URL with a trailing slash" in {
      Post("/connectors", body("Sheets slash", baseUrl = Sheets + "/")) ~> routes ~> check { status shouldBe StatusCodes.Created }
    }

    def refused(label: String, request: JsObject, mention: String): Unit =
      s"refuse $label with 400 and write nothing" in {
        val before = connectorCount()
        Post("/connectors", request) ~> routes ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message should include(mention)
        }
        connectorCount() shouldBe before
      }

    refused("no provider", body("No provider", config = JsObject("authType" -> JsString("oauth2"))), "oauthProvider")
    refused("another provider", body("Other", config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("github"))), "google_sheets")
    refused("a credential", body("Cred", credential = "sk-1"), "credential")
    refused("another base URL", body("Evil", baseUrl = "https://evil.example.com/v4"), Sheets)
    refused("oauth2 on a sql connector", body("Sql", kind = "sql"), "rest_api")
  }

  "PATCH /api/connectors/:id on a Sheets connector" should {
    "keep authType and oauthProvider across a rename" in {
      val created = createSheets("Before rename")
      Patch(s"/connectors/${created.id}", JsObject("name" -> JsString("After rename"))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
      Get(s"/connectors/${created.id}") ~> routes ~> check {
        val fields = responseAs[ConnectorMeta].config.asJsObject.fields
        fields("authType") shouldBe JsString("oauth2")
        fields("oauthProvider") shouldBe JsString("google_sheets")
      }
      ConnectorAuthShape.parse(await(connectorRepo.findAll(user)).find(_.id.value == created.id).get.config).oauthProvider shouldBe Some("google_sheets")
    }

    "check a base-URL-only patch on the merged connector" in {
      val created = createSheets("Patch base")
      Patch(s"/connectors/${created.id}", JsObject("baseUrl" -> JsString("https://evil.example.com/v4"))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get(s"/connectors/${created.id}") ~> routes ~> check { responseAs[ConnectorMeta].baseUrl shouldBe Sheets }
    }

    "refuse a replacement config that drops or changes the provider" in {
      val created = createSheets("Patch config")
      Patch(s"/connectors/${created.id}", JsObject("config" -> JsObject("authType" -> JsString("oauth2")))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Patch(s"/connectors/${created.id}", JsObject("config" -> JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("github")))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "refuse a patch that changes the authType away from oauth2, and write nothing" in {
      val created = createSheets("Patch authType")
      Seq("none", "bearer").foreach { authType =>
        Patch(s"/connectors/${created.id}", JsObject("config" -> JsObject("authType" -> JsString(authType)))) ~> routes ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message should include("cannot change its authType")
        }
      }
      Get(s"/connectors/${created.id}") ~> routes ~> check {
        val fields = responseAs[ConnectorMeta].config.asJsObject.fields
        fields("authType") shouldBe JsString("oauth2")
        fields("oauthProvider") shouldBe JsString("google_sheets")
      }
    }

    "refuse a credential rotation" in {
      val created = createSheets("Rotate")
      Put(s"/connectors/${created.id}/credential", JsObject("credential" -> JsString("new-secret"))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "the pending-connector create path" should {
    "refuse oauth2" in {
      val shape  = ConnectorAuthShape(authType = "oauth2", oauthProvider = Some("google_sheets"))
      val before = connectorCount()
      val result = await(completion.createOrRemintPending("Pending sheets", DataSourceKind.RestApi, Sheets, shape, user))
      result.left.toOption.get shouldBe a[ServiceError.BadRequest]
      connectorCount() shouldBe before
    }
  }
}
