package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, DataSourceResponse, PatchDataSourceRequest, S3CreateSourceRequest, S3InferRequest, S3SourceConfigPayload}
import com.helio.domain.connectors.{PrincipalSlots, S3ConnectorDriver, S3Stub, SchemaSiblings, SchemaUnit, SqlRowsClaim, WeightedReadPool}
import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimitException, SourceReadLimits}
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{AuthRefusal, EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{LateRead, StoredColumns, UserSeeding}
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
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** HEL-568: create, flag, redaction, delete and config-edit paths of an `s3` source through the real service and an embedded Postgres running the
 *  real Flyway chain (so V169 is exercised: an `s3` row only inserts once the CHECK is widened). S3 is the signature-verifying loopback stub. */
class S3SourceServiceSpec extends AnyWordSpec with Matchers with S3Stub with DataSourceProtocol {

  private var pg: EmbeddedPostgres                 = _
  private var db: JdbcBackend.Database             = _
  private var sources: DataSourceRepository        = _
  private var creds: ConnectorCredentialRepository = _
  private var on: SourceService                    = _
  private var off: SourceService                   = _
  private var slow: SourceService                  = _
  private var driver: S3ConnectorDriver            = _
  private var offDriver: S3ConnectorDriver         = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  private def gate(spec: Option[String]): FeatureGate =
    new FeatureGate(FeatureFlagResolver.build(FeatureFlags.all, spec, log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx     = new DbContext(db, db)
    val bytes   = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel568-test")))
    creds   = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    val onGate  = gate(Some("s3Source=owner"))
    val offGate = gate(None)
    def mkDriver(g: FeatureGate, total: FiniteDuration = S3ConnectorDriver.TotalTimeout) =
      new S3ConnectorDriver(creds, id => g.decide(FeatureFlags.S3Source, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, total)(s3System) {
        override protected def endpointBase: Option[String] = Some(stubOrigin)
      }
    driver    = mkDriver(onGate)
    on        = new SourceService(sources, null, s3 = driver, featureGate = onGate)
    offDriver = mkDriver(offGate)
    off       = new SourceService(sources, null, s3 = offDriver, featureGate = offGate)
    slow      = new SourceService(sources, null, s3 = mkDriver(onGate, 1.second), featureGate = onGate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def count(table: String): Int = await(db.run(sql"SELECT count(*) FROM #$table".as[Int].head))

  private def payload(
      id: Option[String] = Some(testKeyId),
      secret: Option[String] = Some(testSecret),
      bucket: String = "my-bucket",
      objectKey: String = "data.csv",
      region: String = "us-east-1",
      endpoint: Option[String] = None
  ) = S3SourceConfigPayload(bucket = bucket, objectKey = objectKey, region = region, endpoint = endpoint, accessKeyId = id, secretAccessKey = secret)

  private def create(p: S3SourceConfigPayload, name: String = "s3", svc: SourceService = on): Either[ServiceError, CreateSourceResponse] =
    await(svc.createS3(S3CreateSourceRequest(name, "s3", p), user))

  private val csv = "name,n\na,1\nb,2\n"

  private def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  "creating an s3 source with the flag on" should {
    "store the source and its encrypted keys together, read the object and store the inferred schema" in {
      reset(objectScript(csv))
      val created = create(payload()).toOption.get
      created.fetchError shouldBe None
      created.inferredSchema.get.fields.map(_.name).toSet shouldBe Set("name", "n")
      await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get shouldBe a[S3Source]
      count("connector_credentials") should be >= 1
      seenList.map(_.credentialId).distinct shouldBe List(testKeyId)
    }

    "carry no key material in the create response, the list projection or a rename response (the surfaces MCP relays)" in {
      reset(objectScript(csv))
      val created = create(payload(), "redact").toOption.get
      val text    = created.toJson.compactPrint
      text should include("\"hasAccessKey\":true")
      val stored  = await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get
      val listed  = await(sources.findAll(owner, Page(0, 100), None)).items
        .map(ds => DataSourceResponse.fromDomain(ds, await(StoredColumns.of(sources, ds.id))).toJson.compactPrint).mkString
      val renamed = DataSourceResponse.fromDomain(stored.asInstanceOf[S3Source].copy(name = "renamed"), await(StoredColumns.of(sources, stored.id))).toJson.compactPrint
      for (t <- Seq(text, listed, renamed)) {
        t should not include testKeyId
        t should not include testSecret
        t should not include "secretAccessKey\":\""
        t should not include "accessKeyId\":\""
        t should not include "credentialId"
      }
    }

    "refuse missing, blank or absent keys with a 400, store nothing and send no request" in {
      reset(objectScript(csv))
      val before = (count("data_sources"), count("connector_credentials"))
      for (p <- Seq(payload(id = None), payload(secret = None), payload(id = Some("  ")), payload(secret = Some("")), payload(id = None, secret = None)))
        create(p).left.toOption.get shouldBe a[ServiceError.BadRequest]
      (count("data_sources"), count("connector_credentials")) shouldBe before
      seenList shouldBe empty
    }

    "refuse a bad bucket, region, key, endpoint or key shape with a 400 that quotes none of the input, and no request" in {
      reset(objectScript(csv))
      val bad = Seq(
        payload(bucket = "BAD-SECRET-BUCKET"), payload(region = "US EAST SECRET"), payload(objectKey = ""), payload(objectKey = "a/../SECRET"),
        payload(endpoint = Some("http://minio.local:9000")), payload(endpoint = Some("https://user:SECRET@minio.example.com")),
        payload(id = Some("a b SECRET")), payload(secret = Some("has space SECRET"))
      )
      for (p <- bad) {
        val msg = create(p).left.toOption.get
        msg shouldBe a[ServiceError.BadRequest]
        msg.message should not include "SECRET"
      }
      seenList shouldBe empty
    }

    "answer a fetchError envelope for a missing object and a forbidden one, with no key or signature text" in {
      reset(_ => status(404))
      create(payload(), "missing").toOption.get.fetchError.get.toLowerCase should include("not found")
      reset(_ => status(403))
      val forbidden = create(payload(), "forbidden").toOption.get
      forbidden.fetchError.get.toLowerCase should include("permission")
      forbidden.toJson.compactPrint should not include testSecret
    }

    "answer within the request timeout with a timeout fetchError when the endpoint is slow, not a 503" in {
      reset(s => { if (s.method == "HEAD") Thread.sleep(3000); objectScript(csv)(s) })
      val started = System.nanoTime()
      val r       = create(payload(), "slow", slow).toOption.get
      r.fetchError.get should include("did not finish within")
      ((System.nanoTime() - started) / 1000000L) should be < 20000L
    }
  }

  "the s3Source flag" should {
    "refuse create, infer and test with 403 FEATURE_OFF before any key is parsed or stored" in {
      reset(objectScript(csv))
      val before      = (count("data_sources"), count("connector_credentials"))
      val unparseable = payload(id = Some("a b"), secret = Some("x y"))
      create(unparseable, svc = off).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.S3SourceOff)
      await(off.inferS3(S3InferRequest("s3", unparseable), user)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.S3SourceOff)
      await(off.testS3(S3InferRequest("s3", unparseable), user)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.S3SourceOff)
      AuthRefusal.S3SourceOff.code shouldBe "FEATURE_OFF"
      (count("data_sources"), count("connector_credentials")) shouldBe before
      seenList shouldBe empty
    }

    "refuse a config edit with 403 FEATURE_OFF while off, and with the create-a-new-source 400 while on" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "edit-me").toOption.get.source.id)
      def edit(g: FeatureGate) =
        await(new SourceConfigEditService(sources, null, null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, SqlRowsClaim.default, on.sheetsDerivation, g)
          .patch(id, PatchDataSourceRequest(None, Some(JsObject("bucket" -> JsString("other-bucket")))), user, unit()))
      edit(gate(None)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.S3SourceOff)
      edit(gate(Some("s3Source=owner"))).left.toOption.get shouldBe a[ServiceError.BadRequest]
    }

    "keep the source and its data but refuse the reads, with zero outbound requests, when it goes off for the owner" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "go-off").toOption.get.source.id)
      seen.clear()
      await(off.preview(id, user)).isLeft shouldBe true
      await(off.refresh(id, user, unit())).isLeft shouldBe true
      seenList shouldBe empty
      await(sources.findByIdOwned(id, user)).isDefined shouldBe true
    }
  }

  "a stored s3 source" should {
    "preview and refresh through the driver" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "pv").toOption.get.source.id)
      await(on.preview(id, user)).toOption.get.rows should have size 2
      await(on.refresh(id, user, unit())).toOption.get shouldBe a[S3Source]
    }

    "store nothing from a refresh whose object key is edited while the object is read" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "late").toOption.get.source.id)
      LateRead.refusedAfterEdit(sources, id, user) {
        case s: S3Source => s.copy(config = s.config.copy(objectKey = "other.csv"))
        case other       => other
      } { edit =>
        val answer = script
        script = seen => { edit(); answer(seen) }
      }(on.refresh(id, user, unit()))(ExecutionContext.global)
    }

    "issue only HEAD and GET requests across create, preview, refresh and a run" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "ro").toOption.get.source.id)
      await(on.preview(id, user)); await(on.refresh(id, user, unit()))
      val src = await(sources.findByIdInternal(id)).get
      await(new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), s3 = driver)(ExecutionContext.global).loadRowsWithStats(src, sources))
      seenList.map(_.method).toSet shouldBe Set("HEAD", "GET")
      seenList.forall(_.verified) shouldBe true
      seenList.map(_.rawTarget).toSet shouldBe Set("/my-bucket/data.csv")
    }

    "delete its encrypted keys in the same transaction as the source" in {
      reset(objectScript(csv))
      val id     = DataSourceId(create(payload(), "to-delete").toOption.get.source.id)
      val credId = await(sources.findByIdOwned(id, user)).get.asInstanceOf[S3Source].config.credentialId
      await(creds.get(credId, owner)).get.name shouldBe s"s3:${id.value}"
      await(sources.delete(id, user)) shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }

    "delete its keys in a tagged workspace teardown" in {
      reset(objectScript(csv))
      val id     = DataSourceId(create(payload(), "to-teardown").toOption.get.source.id)
      val credId = await(sources.findByIdOwned(id, user)).get.asInstanceOf[S3Source].config.credentialId
      await(db.run(sqlu"UPDATE data_sources SET tag = 's3-teardown' WHERE id = ${id.value}"))
      val outcome = await(new WorkspaceTeardownRepository(new DbContext(db, db))(ExecutionContext.global).teardown("s3-teardown", dryRun = false, user))
      outcome.committed shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }
  }

  "a pipeline run over a stored s3 source" should {
    def engine(d: S3ConnectorDriver) = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), s3 = d)(ExecutionContext.global)
    def stored(name: String): DataSource = {
      val id = create(payload(), name).toOption.get.source.id
      await(sources.findByIdInternal(DataSourceId(id))).get
    }

    "read the same rows as preview" in {
      reset(objectScript(csv))
      val src     = stored("run-same")
      val preview = await(on.preview(DataSourceId(src.id.value), user)).toOption.get.rows
      val (rows, stats) = await(engine(driver).loadRowsWithStats(src, sources))
      rows should have size preview.size.toLong
      stats.truncated shouldBe false
    }

    "be refused as a read limit, with no outbound request, once the flag is off for the owner" in {
      reset(objectScript(csv))
      val src = stored("run-off")
      seen.clear()
      val failure = Await.ready(engine(offDriver).loadRowsWithStats(src, sources), 30.seconds).value.get.failed.get
      failure shouldBe a[SourceReadLimitException]
      failure.getMessage should include(FeatureFlags.S3SourceOffMessage)
      seenList shouldBe empty
    }
  }

  "the V169 migration" should {
    "accept an s3 row and still reject an unknown kind, keeping every V168 kind" in {
      def insert(kind: String) = Try(await(db.run(
        sqlu"""INSERT INTO data_sources (id, name, owner_id, source_type, config, created_at, updated_at)
               VALUES (${UUID.randomUUID().toString}, 'v169', ${owner.value}::uuid, $kind, '{}', now(), now())""")))
      insert("s3").isSuccess shouldBe true
      for (k <- Seq("rest_api", "csv", "dataset", "sql", "text", "pdf", "image", "bigquery", "gcs")) withClue(k)(insert(k).isSuccess shouldBe true)
      insert("not_a_kind").isFailure shouldBe true
    }
  }
}
