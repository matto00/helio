package com.helio.services.sources

import com.helio.api.protocols.sources.{BigQueryCreateSourceRequest, BigQueryInferRequest, BigQuerySourceConfigPayload, PatchDataSourceRequest}
import com.helio.domain.connectors.{BigQueryConnectorDriver, BigQueryStub, PrincipalSlots, SchemaSiblings, SchemaUnit, ServiceAccountKey, SqlRowsClaim, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError
import com.helio.services.auth.{AuthRefusal, EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FeatureFlagTestSupport, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Success

/** HEL-2252: create, infer, test and config edit of a BigQuery source against the `bigquerySource` flag of the CALLER, through the real service
 *  and an embedded Postgres. BigQuery is the loopback stub. */
class BigQueryFlagServiceSpec extends AnyWordSpec with Matchers with BigQueryStub {

  private var pg: EmbeddedPostgres          = _
  private var db: JdbcBackend.Database      = _
  private var sources: DataSourceRepository = _
  private var on: SourceService             = _
  private var off: SourceService            = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2252-svc")))
    val creds = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    // The driver reads for everyone here: what these cases exercise is the SERVICE's own check of the caller.
    val driver = new BigQueryConnectorDriver(creds, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = flagOn)(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    on  = new SourceService(sources, null, bigQuery = driver, featureGate = FeatureFlagTestSupport.bigQueryOnGate)
    off = new SourceService(sources, null, bigQuery = driver, featureGate = FeatureFlagTestSupport.bigQueryOffGate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def stored: (Int, Int) =
    (await(db.run(sql"SELECT count(*) FROM data_sources".as[Int].head)), await(db.run(sql"SELECT count(*) FROM connector_credentials".as[Int].head)))

  private def answer(): Unit = {
    seen.clear()
    script = s =>
      if (s.isDryRun) dryRun(Some("SELECT"), 10)
      else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":${schemaOf(field("name", "STRING"))},"rows":${rowsOf(rowOf(Some("a")))},"totalRows":"1"}""")
  }

  private def payload(key: String) = BigQuerySourceConfigPayload(projectId = "my-project", dataset = None, table = None, query = Some("SELECT name FROM ds.t"), serviceAccountKey = Some(key))
  private val unparseable          = payload("NOT-A-KEY")
  private val refusal              = ServiceError.AuthRefused(AuthRefusal.BigQuerySourceOff)

  private def nothingHappens(call: => Either[ServiceError, Any]): Unit = {
    answer()
    val before = stored
    call.left.toOption shouldBe Some(refusal)
    stored shouldBe before
    seenList shouldBe empty
  }

  "a caller with bigquerySource off" should {
    "be refused create with 403 FEATURE_OFF before the key is parsed, with nothing stored" in {
      AuthRefusal.BigQuerySourceOff.code shouldBe "FEATURE_OFF"
      nothingHappens(await(off.createBigQuery(BigQueryCreateSourceRequest("bq", "bigquery", unparseable), user)))
    }

    "be refused infer with 403 FEATURE_OFF" in {
      nothingHappens(await(off.inferBigQuery(BigQueryInferRequest("bigquery", unparseable), user)))
    }

    "be refused test with 403 FEATURE_OFF" in {
      nothingHappens(await(off.testBigQuery(BigQueryInferRequest("bigquery", unparseable), user)))
    }
  }

  "a config edit of a BigQuery source" should {
    def edit(g: FeatureGate, id: DataSourceId) =
      await(new SourceConfigEditService(sources, null, null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, SqlRowsClaim.default, on.sheetsDerivation, g)
        .patch(id, PatchDataSourceRequest(None, Some(JsObject("projectId" -> JsString("other")))), user,
          new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)))

    def create(): DataSourceId = {
      answer()
      DataSourceId(await(on.createBigQuery(BigQueryCreateSourceRequest("bq-edit", "bigquery", payload(validKeyJson)), user)).toOption.get.source.id)
    }

    "be refused 403 FEATURE_OFF while the flag is off for the caller" in {
      val id = create()
      edit(FeatureFlagTestSupport.bigQueryOffGate, id).left.toOption shouldBe Some(refusal)
    }

    "refuse another project by name while it is on, sending nothing" in {
      val id = create()
      answer()
      edit(FeatureFlagTestSupport.bigQueryOnGate, id).left.toOption shouldBe
        Some(ServiceError.BadRequest("projectId cannot be changed after the source is created; create a new source"))
      seenList shouldBe empty
    }
  }
}
