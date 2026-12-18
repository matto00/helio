package com.helio.api.routes.sources

import com.helio.api.{ConnectorMeta, ConnectorsResponse, ErrorResponse, JsonProtocols}
import com.helio.domain.model.{AuthenticatedUser, DataSourceKind, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ConnectorEntityService
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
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
import scala.concurrent.{Await, ExecutionContext}

/** HEL-1717 task 4.2: `POST /api/connectors` and `PATCH /api/connectors/:id` refuse a bad `config.defaultHeaders` with a `400` that
 *  names the header and never echoes its value, writing nothing; valid headers read back through `GET`. */
class ConnectorEntityRoutesHeadersSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var connectorRepo: ConnectorRepository = _

  private val ownerId = UUID.randomUUID().toString
  private val user    = AuthenticatedUser(UserId(ownerId))

  private def randomKeyB64(): String = {
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    Base64.getEncoder.encodeToString(bytes)
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx     = new DbContext(db, db)(routeEc)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> randomKeyB64(), "CONNECTOR_MASTER_KEY_ID" -> "headers-spec-key")))
    connectorRepo = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, backend)(routeEc))(routeEc)
    import PostgresProfile.api._
    Await.result(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"h-$ownerId@helio.test"}, now())"""), 10.seconds)
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close(); super.afterAll() }

  private def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    new ConnectorEntityRoutes(new ConnectorEntityService(connectorRepo), user)(typedSystem).routes
  }

  private def createBody(name: String, config: JsObject, credential: String = "tok-1234567"): JsObject =
    JsObject(
      "name" -> JsString(name), "kind" -> JsString(DataSourceKind.RestApi), "baseUrl" -> JsString("https://api.example.invalid"),
      "config" -> config, "credential" -> JsString(credential)
    )

  private def headers(pairs: (String, String)*): JsObject = JsObject(pairs.map { case (k, v) => k -> JsString(v) }: _*)
  private def withHeaders(pairs: (String, String)*): JsObject =
    JsObject("authType" -> JsString("bearer"), "defaultHeaders" -> headers(pairs: _*))

  private def listed(): Vector[ConnectorMeta] = Get("/connectors") ~> routes ~> check { responseAs[ConnectorsResponse].items.toVector }

  private def storedHeaders(id: String): JsValue =
    Get(s"/connectors/$id") ~> routes ~> check { responseAs[ConnectorMeta].config.asJsObject.fields("defaultHeaders") }

  private def created(name: String, config: JsObject): ConnectorMeta =
    Post("/connectors", createBody(name, config)) ~> routes ~> check { status shouldBe StatusCodes.Created; responseAs[ConnectorMeta] }

  "POST /api/connectors with defaultHeaders" should {
    "refuse CR/LF in a value with a 400 naming the header, never the value, and write no row" in {
      val before = listed().size
      Post("/connectors", createBody("crlf", withHeaders("X-A" -> "ok\r\nX-Evil: 1"))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val msg = responseAs[ErrorResponse].message
        msg should include("X-A")
        msg should not include "X-Evil"
      }
      listed().size shouldBe before
    }

    "refuse a reserved name and write no row" in {
      val before = listed().size
      Post("/connectors", createBody("reserved", withHeaders("Authorization" -> "Bearer sneaky-value"))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("Authorization")
        responseAs[String] should not include "sneaky-value"
      }
      listed().size shouldBe before
    }

    "refuse a non-object defaultHeaders, an invalid name, a duplicate and a Content-Type that does not parse" in {
      List(
        JsObject("defaultHeaders" -> JsString("x")),
        withHeaders("Bad Name" -> "v"),
        JsObject("authType" -> JsString("none"), "defaultHeaders" -> JsObject("X-T" -> JsString("a"), "x-t" -> JsString("b"))),
        withHeaders("Content-Type" -> "garbage")
      ).zipWithIndex.foreach { case (config, i) =>
        Post("/connectors", createBody(s"bad-$i", config)) ~> routes ~> check { withClue(config) { status shouldBe StatusCodes.BadRequest } }
      }
    }

    "store valid headers (values trimmed) and read them back through GET" in {
      val c = created("valid", withHeaders("apollo-require-preflight" -> "true", "X-Pad" -> "  p  "))
      storedHeaders(c.id) shouldBe headers("apollo-require-preflight" -> "true", "X-Pad" -> "p")
    }
  }

  "PATCH /api/connectors/:id with defaultHeaders" should {
    "refuse an Authorization header on a bearer connector with a 400 naming it, leaving the stored config unchanged" in {
      val c = created("patch-reserved", withHeaders("X-Keep" -> "kept"))
      Patch(s"/connectors/${c.id}", JsObject("config" -> withHeaders("authorization" -> "Bearer other"))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("authorization")
        responseAs[String] should not include "Bearer other"
      }
      storedHeaders(c.id) shouldBe headers("X-Keep" -> "kept")
    }

    "refuse CR/LF in a value with a 400 naming the header and never the value, leaving the stored config unchanged (guard: the validator is shared with create)" in {
      val c = created("patch-crlf", withHeaders("X-Keep" -> "kept"))
      Patch(s"/connectors/${c.id}", JsObject("config" -> withHeaders("X-A" -> "ok\r\nX-Evil: 1"))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val msg = responseAs[ErrorResponse].message
        msg should include("X-A")
        msg should not include "X-Evil"
        msg should not include "defaultHeaders"
      }
      storedHeaders(c.id) shouldBe headers("X-Keep" -> "kept")
    }

    "replace the stored headers with a valid list, and clear them with an empty object" in {
      val c = created("patch-valid", withHeaders("X-Old" -> "o"))
      Patch(s"/connectors/${c.id}", JsObject("config" -> withHeaders("X-New" -> "n"))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      storedHeaders(c.id) shouldBe headers("X-New" -> "n")
      Patch(s"/connectors/${c.id}", JsObject("config" -> withHeaders())) ~> routes ~> check { status shouldBe StatusCodes.OK }
      storedHeaders(c.id) shouldBe JsObject.empty
    }

    "leave a rename that carries no config unchanged in headers" in {
      val c = created("patch-rename", withHeaders("X-Keep" -> "kept"))
      Patch(s"/connectors/${c.id}", JsObject("name" -> JsString("renamed"))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      storedHeaders(c.id) shouldBe headers("X-Keep" -> "kept")
    }
  }
}
