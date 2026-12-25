package com.helio.services.sources

import com.helio.api.JsonProtocols
import com.helio.api.routes.sources.SourceRoutes
import com.helio.domain.connectors.{BigQueryConnectorDriver, BigQueryStub, ServiceAccountKey}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{CreateEnvelopeAssertions, FeatureFlagTestSupport, UserSeeding}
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

/** HEL-2240: the wire body of a BigQuery create over `POST /sources`, on the real service and an embedded Postgres, BigQuery answered by the stub. */
class BigQueryCreateRouteSpec extends AnyWordSpec with Matchers with HelioRouteTest with BigQueryStub with JsonProtocols with CreateEnvelopeAssertions {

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
    val secrets = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2240-bq")))
    val driver = new BigQueryConnectorDriver(new ConnectorCredentialRepository(ctx, secrets), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = flagOn)(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    val service = new SourceService(new DataSourceRepository(ctx), null, bigQuery = driver, featureGate = FeatureFlagTestSupport.bigQueryOnGate)(bqEc)
    routes = new SourceRoutes(service, AuthenticatedUser(owner))(bqSystem).routes
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  "POST /sources for a BigQuery source" should {
    "answer with the column list once" in {
      val schema = schemaOf(field("name", "STRING"), field("n", "INT64", "REQUIRED"))
      val rows   = rowsOf(rowOf(Some("a"), Some("1")))
      script = s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 10)
        else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":$schema,"rows":$rows,"totalRows":"1"}""")
      val config = JsObject("projectId" -> JsString("my-project"), "query" -> JsString("SELECT name, n FROM ds.t"), "serviceAccountKey" -> JsString(validKeyJson))
      val body   = JsObject("name" -> JsString("once-bq"), "type" -> JsString("bigquery"), "config" -> config).compactPrint
      Post("/sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        assertListOnce(responseAs[String], responseEntity, Seq("name", "n"))
      }
    }
  }
}
