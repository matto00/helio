package com.helio.services.sources

import com.helio.api.JsonProtocols
import com.helio.api.routes.sources.{SourcePreviewRoutes, SourceRoutes}
import com.helio.domain.connectors.{SnowflakeAccount, SnowflakeConnectorDriver, SnowflakeStub, SnowflakeTestKeys}
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{CreateEnvelopeAssertions, JsonSchemaValidation, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.concat
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.net.InetAddress
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.Future
import scala.util.Success

/** HEL-542: the HTTP dispatch of `type: "snowflake"` on `POST /api/sources`, `/infer`, `/test` and the preview route, over the real service, a real
 *  Postgres and the loopback fake: only what the routes can get wrong. */
class SnowflakeSourceRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with SnowflakeStub with JsonProtocols with CreateEnvelopeAssertions {

  private var pg: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database = _
  private var onRoutes: Route          = _
  private var offRoutes: Route         = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx     = new DbContext(db, db)
    val bytes   = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val secrets = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel542-routes")))
    val creds   = new ConnectorCredentialRepository(ctx, secrets)
    val sources = new DataSourceRepository(ctx)

    def routes(spec: Option[String]): Route = {
      val gate   = new FeatureGate(FeatureFlagResolver.build(FeatureFlags.all, spec, log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))
      val driver = new SnowflakeConnectorDriver(creds, id => gate.decide(FeatureFlags.SnowflakeSource, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(sfSystem) {
        override protected def apiBase(a: SnowflakeAccount): String = stubOrigin
      }
      val service = new SourceService(sources, null, snowflake = driver, featureGate = gate)(sfEc)
      concat(new SourceRoutes(service, user)(sfSystem).routes, new SourcePreviewRoutes(service, user)(sfSystem).routes)
    }
    onRoutes = routes(Some("snowflakeSource=owner"))
    offRoutes = routes(None)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private val config = JsObject(
    "account" -> JsString(account), "user" -> JsString(sfUser), "warehouse" -> JsString("WH"), "role" -> JsString("READER"),
    "query" -> JsString("SELECT ID, NAME FROM t"), "privateKey" -> JsString(SnowflakeTestKeys.privatePem)
  )

  private def json(fields: (String, JsValue)*): HttpEntity.Strict = HttpEntity(ContentTypes.`application/json`, JsObject(fields: _*).compactPrint)
  private def createBody = json("name" -> JsString("routes-sf"), "type" -> JsString("snowflake"), "config" -> config)
  private def probeBody  = json("type" -> JsString("snowflake"), "config" -> config)

  private def noKey(text: String): Unit = {
    SnowflakeTestKeys.privateBody.foreach(line => text should not include line)
    text should not include "credentialId"
    ()
  }

  "the snowflake routes with the flag on" should {
    "create over POST /sources with the column list once and preview the stored source, never returning the key" in {
      reset(standard())
      var id = ""
      Post("/sources", createBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.Created
        val text = responseAs[String]
        noKey(text)
        text should include("\"hasPrivateKey\":true")
        assertListOnce(text, responseEntity, Seq("ID", "NAME"))
        val source = text.parseJson.asJsObject.fields("source").asJsObject
        // HEL-2288: the wire says this source bills per read, and the published contract allows it.
        source.fields.get("billedPerRead") shouldBe Some(JsTrue)
        val schema = JsonSchemaValidation.compile("sources/snowflake-source-response.schema.json")
        JsonSchemaValidation.validationErrors(schema, source.compactPrint) shouldBe empty
        id = source.fields("id").convertTo[String]
      }
      Get(s"/sources/$id/preview") ~> onRoutes ~> check {
        status shouldBe StatusCodes.OK
        val text = responseAs[String]
        noKey(text)
        text.parseJson.asJsObject.fields("rows").asInstanceOf[JsArray].elements should have size 2
      }
    }

    "infer a schema and test the connection for a source that does not exist yet" in {
      reset(standard())
      Post("/sources/infer", probeBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.OK
        noKey(responseAs[String])
        responseAs[String] should include("\"NAME\"")
      }
      Post("/sources/test", probeBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("ok") shouldBe JsTrue
      }
    }

    "answer 400 naming a missing field, quoting none of the request" in {
      reset(standard())
      val body = json("name" -> JsString("x"), "type" -> JsString("snowflake"), "config" -> JsObject(config.fields - "warehouse"))
      Post("/sources", body) ~> onRoutes ~> check {
        status shouldBe StatusCodes.BadRequest
        val text = responseAs[String]
        text should include("warehouse")
        noKey(text)
      }
      seenList shouldBe empty
    }
  }

  "the snowflake routes with the flag off" should {
    "answer 403 FEATURE_OFF on create, infer and test, with no outbound request" in {
      reset(standard())
      for ((path, body) <- Seq("/sources" -> createBody, "/sources/infer" -> probeBody, "/sources/test" -> probeBody)) {
        Post(path, body) ~> offRoutes ~> check {
          status shouldBe StatusCodes.Forbidden
          val text = responseAs[String]
          text should include("FEATURE_OFF")
          noKey(text)
        }
      }
      seenList shouldBe empty
    }
  }
}
