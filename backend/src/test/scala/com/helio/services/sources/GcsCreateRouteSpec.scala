package com.helio.services.sources

import com.helio.api.JsonProtocols
import com.helio.api.routes.sources.SourceRoutes
import com.helio.domain.connectors.{FakeObject, GcsConnectorDriver, GcsMultiObjectHarness, ServiceAccountKey}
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

/** HEL-2240: the wire body of a Cloud Storage create over `POST /sources`, on the real service and an embedded Postgres, the bucket answered by the stub. */
class GcsCreateRouteSpec extends AnyWordSpec with Matchers with HelioRouteTest with GcsMultiObjectHarness with JsonProtocols with CreateEnvelopeAssertions {

  private var pg: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database = _
  private var routes: Route            = _

  private val owner = UserId(UUID.randomUUID().toString)

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx     = new DbContext(db, db)
    val bytes   = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val secrets = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2240-gcs")))
    val gate    = new FeatureGate(FeatureFlagResolver.build(FeatureFlags.all, Some("gcsSource=owner"), log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))
    val driver = new GcsConnectorDriver(new ConnectorCredentialRepository(ctx, secrets), id => gate.decide(FeatureFlags.GcsSource, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(gcsSystem) {
      override protected def storageBase: String = storageBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    val service = new SourceService(new DataSourceRepository(ctx), null, gcs = driver, featureGate = gate)(gcsEc)
    routes = new SourceRoutes(service, AuthenticatedUser(owner))(gcsSystem).routes
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  "POST /sources for a Cloud Storage source" should {
    "answer with the column list once" in {
      reset(objectScript("name,n\na,1\nb,2\n"))
      val config = JsObject("bucket" -> JsString("my-bucket"), "objectKey" -> JsString("data.csv"), "serviceAccountKey" -> JsString(validKeyJson))
      val body   = JsObject("name" -> JsString("once-gcs"), "type" -> JsString("gcs"), "config" -> config).compactPrint
      Post("/sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        assertListOnce(responseAs[String], responseEntity, Seq("n", "name"))
      }
    }

    // GUARD (HEL-583): a prefix source's notice travels as `rowCapNotice` in the same envelope.
    "keep the multi-file notice beside the one list (guard)" in {
      serve((1 to 5).map(i => FakeObject(s"p/$i.csv", s"a\n$i\n")), 1000, _ => None, None)
      val config = JsObject("bucket" -> JsString("my-bucket"), "objectKey" -> JsString("p/"), "objectMatch" -> JsString("prefix"),
        "rowCap" -> JsNumber(2), "serviceAccountKey" -> JsString(validKeyJson))
      val body = JsObject("name" -> JsString("once-gcs-prefix"), "type" -> JsString("gcs"), "config" -> config).compactPrint
      Post("/sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val text = responseAs[String]
        assertListOnce(text, responseEntity, Seq("a"))
        text.parseJson.asJsObject.fields("rowCapNotice") shouldBe JsString(
          "The matching objects hold more rows than the 2-row run cap. Pipeline runs over this source will read only the first 2 rows.")
      }
    }
  }
}
