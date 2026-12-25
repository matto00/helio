package com.helio.services.sources

import com.helio.api.JsonProtocols
import com.helio.api.routes.sources.{SourcePreviewRoutes, SourceRoutes}
import com.helio.domain.connectors.{FakeObject, S3ConnectorDriver, S3MultiObjectHarness}
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{CreateEnvelopeAssertions, UserSeeding}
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

/** HEL-568: the HTTP dispatch of `type: "s3"` on `POST /api/sources`, `/infer`, `/test` and the preview route, over the real service, a real
 *  Postgres and the signature-verifying loopback stub. `S3SourceServiceSpec` covers the service; this covers what only the routes can get wrong. */
class S3SourceRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with S3MultiObjectHarness with JsonProtocols with CreateEnvelopeAssertions {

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
    val secrets = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel568-routes")))
    val creds   = new ConnectorCredentialRepository(ctx, secrets)
    val sources = new DataSourceRepository(ctx)

    def routes(spec: Option[String]): Route = {
      val gate   = new FeatureGate(FeatureFlagResolver.build(FeatureFlags.all, spec, log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))
      val driver = new S3ConnectorDriver(creds, id => gate.decide(FeatureFlags.S3Source, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(s3System) {
        override protected def endpointBase: Option[String] = Some(stubOrigin)
      }
      val service = new SourceService(sources, null, s3 = driver, featureGate = gate)(s3Ec)
      concat(new SourceRoutes(service, user)(s3System).routes, new SourcePreviewRoutes(service, user)(s3System).routes)
    }
    onRoutes = routes(Some("s3Source=owner"))
    offRoutes = routes(None)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private val config = JsObject(
    "bucket" -> JsString("my-bucket"), "objectKey" -> JsString("data.csv"), "region" -> JsString("us-east-1"),
    "accessKeyId" -> JsString(testKeyId), "secretAccessKey" -> JsString(testSecret)
  )

  private def json(fields: (String, JsValue)*): HttpEntity.Strict = HttpEntity(ContentTypes.`application/json`, JsObject(fields: _*).compactPrint)
  private def createBody = json("name" -> JsString("routes-s3"), "type" -> JsString("s3"), "config" -> config)
  private def probeBody  = json("type" -> JsString("s3"), "config" -> config)

  private def noKeys(text: String): Unit = {
    text should not include testKeyId
    text should not include testSecret
    text should not include "credentialId"
    ()
  }

  "the s3 routes with the flag on" should {
    "create over POST /sources and preview the stored source, never returning a key" in {
      reset(objectScript("name,n\na,1\nb,2\n"))
      var id = ""
      Post("/sources", createBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.Created
        val text = responseAs[String]
        noKeys(text)
        text should include("\"hasAccessKey\":true")
        id = text.parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
      }
      Get(s"/sources/$id/preview") ~> onRoutes ~> check {
        status shouldBe StatusCodes.OK
        val text = responseAs[String]
        noKeys(text)
        text.parseJson.asJsObject.fields("rows").asInstanceOf[JsArray].elements should have size 2
      }
    }

    "answer a create with the column list once" in {
      reset(objectScript("name,n\na,1\nb,2\n"))
      Post("/sources", createBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.Created
        assertListOnce(responseAs[String], responseEntity, Seq("n", "name"))
      }
    }

    // GUARD (HEL-583): a prefix source's notice travels as `rowCapNotice` in the same envelope.
    "keep the multi-file notice beside the one list (guard)" in {
      serve((1 to 5).map(i => FakeObject(s"p/$i.csv", s"a\n$i\n")), 1000, _ => None, None)
      val prefix = JsObject(config.fields ++ Map("objectKey" -> JsString("p/"), "objectMatch" -> JsString("prefix"), "rowCap" -> JsNumber(2)))
      Post("/sources", json("name" -> JsString("routes-s3-prefix"), "type" -> JsString("s3"), "config" -> prefix)) ~> onRoutes ~> check {
        status shouldBe StatusCodes.Created
        val text = responseAs[String]
        noKeys(text)
        assertListOnce(text, responseEntity, Seq("a"))
        text.parseJson.asJsObject.fields("rowCapNotice") shouldBe JsString(
          "The matching objects hold more rows than the 2-row run cap. Pipeline runs over this source will read only the first 2 rows.")
      }
    }

    "infer a schema and test the connection for a source that does not exist yet" in {
      reset(objectScript("name,n\na,1\n"))
      Post("/sources/infer", probeBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.OK
        val text = responseAs[String]
        noKeys(text)
        text should include("\"name\"")
      }
      Post("/sources/test", probeBody) ~> onRoutes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("ok") shouldBe JsTrue
      }
      seenList.map(_.credentialId).distinct shouldBe List(testKeyId)
    }
  }

  "the s3 routes with the flag off" should {
    "answer 403 FEATURE_OFF on create, infer and test, with no outbound request" in {
      reset(objectScript("a\n1\n"))
      for ((path, body) <- Seq("/sources" -> createBody, "/sources/infer" -> probeBody, "/sources/test" -> probeBody)) {
        Post(path, body) ~> offRoutes ~> check {
          status shouldBe StatusCodes.Forbidden
          val text = responseAs[String]
          text should include("FEATURE_OFF")
          noKeys(text)
        }
      }
      seenList shouldBe empty
    }
  }
}
