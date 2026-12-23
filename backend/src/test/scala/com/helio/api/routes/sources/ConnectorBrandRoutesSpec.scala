package com.helio.api.routes.sources

import com.helio.api.{ConnectorMeta, ErrorResponse, JsonProtocols}
import com.helio.domain.connectors.{BrandIcon, ConnectorAuthType, ConnectorBrand, ConnectorBrandRegistry, ConnectorTransport, LogoUsage}
import com.helio.domain.model.{AuthenticatedUser, DataSourceKind, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ConnectorEntityService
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

/** HEL-514 D1: the stored `config.brand` through the real `/api/connectors` routes: create validation (unknown brand, kind mismatch, provider
 *  mismatch), the brand echoed in the response, a generic brand normalized away, and PATCH carrying the stored brand. The service is built
 *  with an injected brand list holding one OAuth brand, so the test does not depend on which brands the registry ships. */
class ConnectorBrandRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var connectorRepo: ConnectorRepository = _

  private val ownerId = UUID.randomUUID().toString
  private val user    = AuthenticatedUser(UserId(ownerId))
  private val Sheets  = "https://sheets.googleapis.com/v4"

  private val oauthBrand = ConnectorBrand(
    "acme_sheets", "Acme Sheets", "rest_api", ConnectorTransport.Http, Vector(ConnectorAuthType.OAuth2), BrandIcon.Generic("globe"),
    Some(Sheets), LogoUsage.NoThirdPartyMark, oauthProvider = Some("google_sheets")
  )
  private val brands = ConnectorBrandRegistry.all :+ oauthBrand

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx   = new DbContext(db, db)(routeEc)
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel514-brand-key"))
    )
    connectorRepo = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, backend)(routeEc))(routeEc)
    import PostgresProfile.api._
    Await.result(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"$ownerId@hel514.test"}, now())"""), 20.seconds)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  private def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    // HEL-2216 D2b: the injected brand carries the google_sheets provider, so these creates need Sheets on; passed as set-up.
    new ConnectorEntityRoutes(new ConnectorEntityService(connectorRepo, brands = brands, featureGate = FeatureFlagTestSupport.sheetsOnGate), user)(typedSystem).routes
  }

  private def oauthConfig(brand: Option[String], provider: String = "google_sheets"): JsObject =
    JsObject(Map("authType" -> JsString("oauth2"), "oauthProvider" -> JsString(provider)) ++ brand.map("brand" -> JsString(_)))

  private def body(name: String, config: JsValue, kind: String = DataSourceKind.RestApi, baseUrl: String = Sheets, credential: String = ""): JsObject =
    JsObject("name" -> JsString(name), "kind" -> JsString(kind), "baseUrl" -> JsString(baseUrl), "config" -> config, "credential" -> JsString(credential))

  private def configOf(c: ConnectorMeta): Map[String, JsValue] = c.config.asJsObject.fields

  private def create(name: String, config: JsValue): ConnectorMeta =
    Post("/connectors", body(name, config)) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[ConnectorMeta]
    }

  "POST /api/connectors with config.brand" should {
    "store a registry brand and expose it as config.brand in the response and the list" in {
      val created = create("Branded", oauthConfig(Some("acme_sheets")))
      configOf(created)("brand") shouldBe JsString("acme_sheets")
      Get(s"/connectors/${created.id}") ~> routes ~> check { configOf(responseAs[ConnectorMeta])("brand") shouldBe JsString("acme_sheets") }
    }

    "not store a generic brand id" in {
      val created = Post("/connectors", body("Generic", JsObject("authType" -> JsString("none"), "brand" -> JsString("rest_api")), baseUrl = "https://api.example.com")) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[ConnectorMeta]
      }
      configOf(created).contains("brand") shouldBe false
    }

    def refused(label: String, request: JsObject, mention: String): Unit =
      s"refuse $label with 400 and write nothing" in {
        val before = await(connectorRepo.findAll(user)).size
        Post("/connectors", request) ~> routes ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message should include(mention)
        }
        await(connectorRepo.findAll(user)).size shouldBe before
      }

    refused("an unknown brand", body("Unknown", oauthConfig(Some("nope"))), "brand")
    refused("a brand of another kind", body("Kind", JsObject("authType" -> JsString("none"), "brand" -> JsString("sql")), baseUrl = "https://api.example.com"), "brand")
    // HEL-527: BigQuery is a brand over its own kind and keeps its key on the source, so no connector carries it.
    refused("the BigQuery brand on a REST connector", body("BQ", JsObject("authType" -> JsString("none"), "brand" -> JsString("bigquery")), baseUrl = "https://api.example.com"), "brand")
    refused("a brand that is not a string", body("Not string", JsObject("authType" -> JsString("none"), "brand" -> JsNumber(3)), baseUrl = "https://api.example.com"), "brand")
    refused("an OAuth brand with another auth type", body("Auth", JsObject("authType" -> JsString("none"), "brand" -> JsString("acme_sheets")), baseUrl = Sheets), "oauth2")
    refused("an OAuth brand with another provider", body("Provider", oauthConfig(Some("acme_sheets"), provider = "github")), "google_sheets")
  }

  "PATCH /api/connectors/:id on a branded connector" should {
    "keep the stored brand across a rename" in {
      val created = create("Keep on rename", oauthConfig(Some("acme_sheets")))
      Patch(s"/connectors/${created.id}", JsObject("name" -> JsString("Renamed"))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      Get(s"/connectors/${created.id}") ~> routes ~> check { configOf(responseAs[ConnectorMeta])("brand") shouldBe JsString("acme_sheets") }
    }

    "keep the stored brand when a replacement config omits it" in {
      val created = create("Keep on config", oauthConfig(Some("acme_sheets")))
      Patch(s"/connectors/${created.id}", JsObject("config" -> oauthConfig(None))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      Get(s"/connectors/${created.id}") ~> routes ~> check { configOf(responseAs[ConnectorMeta])("brand") shouldBe JsString("acme_sheets") }
    }

    "validate a different brand sent in the replacement config" in {
      val created = create("Change brand", oauthConfig(Some("acme_sheets")))
      Patch(s"/connectors/${created.id}", JsObject("config" -> oauthConfig(Some("nope")))) ~> routes ~> check { status shouldBe StatusCodes.BadRequest }
      Get(s"/connectors/${created.id}") ~> routes ~> check { configOf(responseAs[ConnectorMeta])("brand") shouldBe JsString("acme_sheets") }
    }
  }
}
