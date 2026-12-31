package com.helio.services.sources

import com.helio.api.protocols.sources.{BigQueryCreateSourceRequest, BigQueryInferRequest, BigQuerySourceConfigPayload, DataSourceProtocol, DataSourceResponse}
import com.helio.domain.connectors.{BigQueryConnectorDriver, BigQueryStub, DefaultReadPools, ServiceAccountKey, SourceRowsPool, WeightedReadPool}
import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimits}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FeatureFlagTestSupport, LateRead, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.time.Instant
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** HEL-527: the BigQuery create / redaction / delete / read paths through the real service and an embedded Postgres, the BigQuery API
 *  answered by the stub. The driver's `apiBase`, `accessToken` and (here) nothing else are overridden: key decrypt, validation, the
 *  transactional key insert and the delete cascade all run for real. */
class BigQuerySourceServiceSpec extends AnyWordSpec with Matchers with BigQueryStub with DataSourceProtocol {

  private var pg: EmbeddedPostgres = _
  private var db: JdbcBackend.Database = _
  private var sources: DataSourceRepository = _
  private var creds: ConnectorCredentialRepository = _
  private var service: SourceService = _
  private var driver: BigQueryConnectorDriver = _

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
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel527-test")))
    creds   = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    driver = new BigQueryConnectorDriver(creds, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = flagOn)(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    service = new SourceService(sources, null, bigQuery = driver, featureGate = FeatureFlagTestSupport.bigQueryOnGate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def count(table: String): Int = await(db.run(sql"SELECT count(*) FROM #$table".as[Int].head))

  private val twoRows = rowsOf(rowOf(Some("a"), Some("1")), rowOf(None, Some("2")))
  private val nameN   = schemaOf(field("name", "STRING"), field("n", "INT64", "REQUIRED"))
  private def okScript(): Unit = {
    seen.clear()
    script = s =>
      if (s.isDryRun) dryRun(Some("SELECT"), 10)
      else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":$nameN,"rows":$twoRows,"totalRows":"2"}""")
  }

  private def payload(key: String = validKeyJson, query: Option[String] = Some("SELECT name, n FROM ds.t"), table: Option[String] = None, dataset: Option[String] = None) =
    BigQuerySourceConfigPayload(projectId = "my-project", dataset = dataset, table = table, query = query, serviceAccountKey = Some(key))

  private def create(p: BigQuerySourceConfigPayload, name: String = "bq") =
    await(service.createBigQuery(BigQueryCreateSourceRequest(name, "bigquery", p), user))

  "creating a BigQuery source" should {
    "store the source and its encrypted key together, read rows, and infer a typed schema" in {
      okScript()
      val created = create(payload()).toOption.get
      created.fetchError shouldBe None
      val fields = created.inferredSchema.get.fields
      fields.map(f => (f.name, f.dataType, f.nullable)) shouldBe Vector(("name", "string", true), ("n", "integer", false))
      count("connector_credentials") should be >= 1
    }

    "carry no key material in any response and report clientEmail and hasServiceAccountKey" in {
      okScript()
      val created = create(payload()).toOption.get
      val text    = created.toJson.compactPrint
      text should not include "PRIVATE KEY"
      text should not include "private_key"
      text should include("sa@my-project.iam.gserviceaccount.com")
      text should include("\"hasServiceAccountKey\":true")
      val listed = await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get
      DataSourceResponse.fromDomain(listed, listed.inferredSchema).toJson.compactPrint should not include "PRIVATE KEY"
    }

    "reject both or neither read modes and store nothing" in {
      val before = count("data_sources")
      for (p <- Seq(payload(table = Some("t"), dataset = Some("ds")), payload(query = None))) {
        val r = create(p)
        r.left.toOption.get shouldBe a[ServiceError.BadRequest]
      }
      count("data_sources") shouldBe before
    }

    "reject a malformed key with a 400 that does not echo it, and store nothing" in {
      val before = (count("data_sources"), count("connector_credentials"))
      val r = create(payload(key = "NOT-A-KEY-SECRET-TEXT"))
      r.left.toOption.get.message should not include "SECRET-TEXT"
      (count("data_sources"), count("connector_credentials")) shouldBe before
    }

    "reject a key naming a foreign token endpoint with no outbound request" in {
      okScript()
      val before = count("connector_credentials")
      val r = create(payload(key = keyJson(Map("token_uri" -> JsString("http://169.254.169.254/token")))))
      r.isLeft shouldBe true
      seenList shouldBe empty
      count("connector_credentials") shouldBe before
    }

    "refuse a DML query at create (a 400) before any request reaches BigQuery" in {
      okScript()
      val r = create(payload(query = Some("DELETE FROM ds.t WHERE true")))
      r.isLeft shouldBe true
      seenList shouldBe empty
    }

    "answer with a fetchError envelope when the token exchange is refused" in {
      okScript()
      val failing = new BigQueryConnectorDriver(creds, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = flagOn)(bqSystem) {
        override protected def apiBase: String = apiBaseUrl
        override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] =
          Future.successful(Left("BigQuery authentication failed: Google refused the service-account key"))
      }
      val svc = new SourceService(sources, null, bigQuery = failing, featureGate = FeatureFlagTestSupport.bigQueryOnGate)
      val r = await(svc.createBigQuery(BigQueryCreateSourceRequest("auth-fail", "bigquery", payload()), user)).toOption.get
      r.fetchError.get should include("authentication")
      r.toJson.compactPrint should not include "PRIVATE KEY"
    }
  }

  "the stored source" should {
    "round-trip DataSourceKind.parseKind(\"bigquery\")" in {
      DataSourceKind.parseKind("bigquery") shouldBe Right("bigquery")
    }

    "preview and refresh without returning the key" in {
      okScript()
      val created = create(payload()).toOption.get
      val id      = DataSourceId(created.source.id)
      val preview = await(service.preview(id, user)).toOption.get
      preview.toJson.compactPrint should not include "PRIVATE KEY"
      preview.rows should have size 2
      val refreshed = await(service.refresh(id, user)).toOption.get
      DataSourceResponse.fromDomain(refreshed, refreshed.inferredSchema).toJson.compactPrint should not include "PRIVATE KEY"
    }

    "store nothing from a refresh whose query is edited while BigQuery answers it" in {
      okScript()
      val id = DataSourceId(create(payload(), "bq-late").toOption.get.source.id)
      LateRead.refusedAfterEdit(sources, id, user) {
        case b: BigQuerySource => b.copy(config = b.config.copy(query = Some("SELECT n FROM ds.t")))
        case other             => other
      } { edit =>
        val answer = script
        script = request => { edit(); answer(request) }
      }(service.refresh(id, user))(ExecutionContext.global)
    }

    "answer a 422 on preview and refresh, and a fetchError on create, for a result with nine column names sharing one hash code" in {
      okScript()
      val created = create(payload()).toOption.get
      val id      = DataSourceId(created.source.id)
      // Nine different names of one hash code: every mix of `Aa` and `BB` in four pairs.
      val names = (0 until 9).map(i => (0 until 4).map(b => if (((i >> b) & 1) == 0) "Aa" else "BB").mkString)
      val clash = schemaOf(names.map(field(_, "STRING")): _*)
      seen.clear()
      script = s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 10)
        else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":$clash,"rows":${rowsOf(rowOf(names.map(n => Some(n)): _*))},"totalRows":"1"}""")
      val preview = await(service.preview(id, user))
      preview.left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]
      preview.left.toOption.get.message should include("share one hash code")
      await(service.refresh(id, user)).left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]
      create(payload(), "bq-clash").toOption.get.fetchError.get should include("share one hash code")
    }

    "decode back from the database as a BigQuerySource" in {
      okScript()
      val created = create(payload()).toOption.get
      val src = await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get
      src shouldBe a[BigQuerySource]
    }
  }

  "deleting a BigQuery source" should {
    "delete its encrypted key in the same transaction (no orphan)" in {
      okScript()
      val created = create(payload(), "to-delete").toOption.get
      val id      = DataSourceId(created.source.id)
      val credId  = await(sources.findByIdOwned(id, user)).get.asInstanceOf[BigQuerySource].config.credentialId
      await(creds.get(credId, owner)).isDefined shouldBe true
      await(sources.delete(id, user)) shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }
  }

  "a workspace teardown of a tagged BigQuery source" should {
    "delete its encrypted key in the same transaction (no orphan)" in {
      okScript()
      val created = create(payload(), "to-teardown").toOption.get
      val id      = DataSourceId(created.source.id)
      val credId  = await(sources.findByIdOwned(id, user)).get.asInstanceOf[BigQuerySource].config.credentialId
      await(db.run(sqlu"UPDATE data_sources SET tag = 'bq-teardown' WHERE id = ${id.value}"))
      await(creds.get(credId, owner)).isDefined shouldBe true
      val teardown = new WorkspaceTeardownRepository(new DbContext(db, db))(ExecutionContext.global)
      val outcome  = await(teardown.teardown("bq-teardown", dryRun = false, user))
      outcome.committed shouldBe true
      await(sources.findByIdOwned(id, user)) shouldBe None
      await(creds.get(credId, owner)) shouldBe None
    }
  }

  "insertWithCredential" should {
    "leave no credential row when the source insert fails" in {
      val before = count("connector_credentials")
      val sid = DataSourceId(UUID.randomUUID().toString)
      val failed = Try(await(sources.insertWithCredential(user, creds, validKeyJson, sid) { cid =>
        val now = Instant.now()
        BigQuerySource(sid, "bad-owner", UserId("not-a-uuid"), now, now,
          BigQuerySourceConfig("p", None, None, Some("SELECT 1"), None, None, cid, "e@x"))
      }))
      failed.isFailure shouldBe true
      count("connector_credentials") shouldBe before
    }
  }

  /** A service on a driver with its own total limit and rows pool, over the same stub, repository and credentials. */
  private def serviceWith(budget: Long = SourceReadLimits.BigQueryReadBudgetBytes, rowsPool: WeightedReadPool = SourceRowsPool.shared): SourceService = {
    val small = new BigQueryConnectorDriver(creds, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, 30.seconds, DefaultReadPools.shared, rowsPool, budget, flagOn)(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    new SourceService(sources, null, bigQuery = small, featureGate = FeatureFlagTestSupport.bigQueryOnGate)
  }

  /** Four rows of 40,000 characters each: about 80 KB estimated per row. */
  private def bigRowsScript(): Unit = {
    seen.clear()
    val rows = rowsOf((1 to 4).map(i => rowOf(Some(s"v$i" + ("x" * 40000)), Some(i.toString))): _*)
    script = s =>
      if (s.isDryRun) dryRun(Some("SELECT"), 10)
      else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":$nameN,"rows":$rows,"totalRows":"4"}""")
  }

  "a BigQuery read that passes the total limit" should {
    "answer a 422 on preview, refresh and infer, and a fetchError on create" in {
      okScript()
      val id    = DataSourceId(create(payload(), "bq-total").toOption.get.source.id)
      val small = serviceWith(budget = 150000L)
      bigRowsScript()
      val preview = await(small.preview(id, user)).left.toOption.get
      preview shouldBe a[ServiceError.UnprocessableEntity]
      preview.message shouldBe s"""Source "bq-total": ${SourceReadLimits.BigQueryTotalMessage}"""
      await(small.refresh(id, user)).left.toOption.get shouldBe ServiceError.UnprocessableEntity(SourceReadLimits.BigQueryTotalMessage)
      await(small.inferBigQuery(BigQueryInferRequest("bigquery", payload()), user)).left.toOption.get shouldBe
        ServiceError.UnprocessableEntity(SourceReadLimits.BigQueryTotalMessage)
      val created = await(small.createBigQuery(BigQueryCreateSourceRequest("bq-total-create", "bigquery", payload()), user)).toOption.get
      created.fetchError shouldBe Some(SourceReadLimits.BigQueryTotalMessage)
    }

    "answer a 503 with a retry-after when the rows pool is full" in {
      okScript()
      val id    = DataSourceId(create(payload(), "bq-busy").toOption.get.source.id)
      val small = serviceWith(rowsPool = new WeightedReadPool(100000L))
      bigRowsScript()
      await(small.preview(id, user)).left.toOption.get shouldBe a[ServiceError.ServiceUnavailable]
    }
  }

  "reading a stored BigQuery source" should {
    "return its rows through the engine's rows-pool claim and the row cap (a pipeline run)" in {
      okScript()
      val created = create(payload(), "run-source").toOption.get
      val src     = await(sources.findByIdInternal(DataSourceId(created.source.id))).get
      val engine  = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), bigQuery = driver)(ExecutionContext.global)
      val (rows, stats) = await(engine.loadRowsWithStats(src, sources))
      rows should have size 2
      stats.truncated shouldBe false
    }

    "serve /sample with its rows" in {
      okScript()
      val created = create(payload(), "sample-source").toOption.get
      val sampler = new SourceSampleService(sources, new LocalFileSystem(Paths.get("/")), null, bqSystem, ContentSourceSupport.defaultResolveHost, (_, _) => false, null, null, bigQuery = driver)(bqEc)
      // HEL-2288: a billed source's sample is read only on request.
      val r = await(sampler.sample(DataSourceId(created.source.id), user, load = true)).toOption.get
      r.rows should have size 2
      r.live shouldBe true
    }
  }
}
