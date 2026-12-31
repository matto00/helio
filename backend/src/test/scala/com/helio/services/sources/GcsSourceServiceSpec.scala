package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, DataSourceResponse, GcsCreateSourceRequest, GcsInferRequest, GcsSourceConfigPayload, PatchDataSourceRequest}
import com.helio.domain.connectors.{GcsConnectorDriver, GcsStub, PrincipalSlots, SchemaSiblings, SchemaUnit, ServiceAccountKey, SqlRowsClaim, WeightedReadPool}
import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimitException, SourceReadLimits}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.services.ServiceError
import com.helio.services.auth.{AuthRefusal, EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{LateRead, UserSeeding}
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

/** HEL-564: create, flag, redaction, delete and config-edit paths of a `gcs` source through the real service and an embedded Postgres running the
 *  real Flyway chain (so V168 is exercised: a `gcs` row only inserts once the CHECK is widened). Cloud Storage is the loopback stub. */
class GcsSourceServiceSpec extends AnyWordSpec with Matchers with GcsStub with DataSourceProtocol {

  private var pg: EmbeddedPostgres = _
  private var db: JdbcBackend.Database = _
  private var sources: DataSourceRepository = _
  private var creds: ConnectorCredentialRepository = _
  private var on: SourceService = _
  private var off: SourceService = _
  private var driver: GcsConnectorDriver = _
  private var offDriver: GcsConnectorDriver = _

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
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel564-test")))
    creds   = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    val onGate = gate(Some("gcsSource=owner"))
    def mkDriver(g: FeatureGate) = new GcsConnectorDriver(creds, id => g.decide(FeatureFlags.GcsSource, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(gcsSystem) {
      override protected def storageBase: String = storageBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    val offGate = gate(None)
    driver = mkDriver(onGate)
    on  = new SourceService(sources, null, gcs = driver, featureGate = onGate)
    offDriver = mkDriver(offGate)
    off = new SourceService(sources, null, gcs = offDriver, featureGate = offGate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def count(table: String): Int = await(db.run(sql"SELECT count(*) FROM #$table".as[Int].head))

  private def payload(key: String = validKeyJson, bucket: String = "my-bucket", objectKey: String = "data.csv") =
    GcsSourceConfigPayload(bucket = bucket, objectKey = objectKey, serviceAccountKey = Some(key))

  private def create(p: GcsSourceConfigPayload, name: String = "gcs", svc: SourceService = on): Either[ServiceError, CreateSourceResponse] =
    await(svc.createGcs(GcsCreateSourceRequest(name, "gcs", p), user))

  private val csv = "name,n\na,1\nb,2\n"

  private def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  "creating a gcs source with the flag on" should {
    "store the source and its encrypted key together, read the object and store the inferred schema" in {
      reset(objectScript(csv))
      val created = create(payload()).toOption.get
      created.fetchError shouldBe None
      created.inferredSchema.get.fields.map(_.name).toSet shouldBe Set("name", "n")
      await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get shouldBe a[GcsSource]
      count("connector_credentials") should be >= 1
    }

    "carry no key material in the create response, the list projection or a rename response" in {
      reset(objectScript(csv))
      val created = create(payload(), "redact").toOption.get
      val text    = created.toJson.compactPrint
      text should include("sa@my-project.iam.gserviceaccount.com")
      text should include("\"hasServiceAccountKey\":true")
      val stored = await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get
      val listed = await(sources.findAll(owner, Page(0, 100), None)).items.map(ds => DataSourceResponse.fromDomain(ds, ds.inferredSchema).toJson.compactPrint).mkString
      val renamed = DataSourceResponse.fromDomain(stored.asInstanceOf[GcsSource].copy(name = "renamed"), stored.inferredSchema).toJson.compactPrint
      for (t <- Seq(text, listed, renamed)) {
        t should not include "PRIVATE KEY"
        t should not include "private_key"
        t should not include "private_key_id"
        t should not include "credentialId"
        t should not include "serviceAccountKey\":\""
      }
    }

    "answer a fetchError envelope for a missing object and for a forbidden one, with no key text" in {
      reset(_ => status(404))
      create(payload(), "missing").toOption.get.fetchError.get.toLowerCase should include("not found")
      reset(_ => status(403))
      val forbidden = create(payload(), "forbidden").toOption.get
      forbidden.fetchError.get.toLowerCase should include("permission")
      forbidden.toJson.compactPrint should not include "PRIVATE KEY"
    }

    "refuse a bad bucket or an empty object key with a 400 and no request" in {
      reset(objectScript(csv))
      val before = count("data_sources")
      for (p <- Seq(payload(bucket = "My_Bucket!"), payload(objectKey = ""), payload(objectKey = "k" * 1100)))
        create(p).left.toOption.get shouldBe a[ServiceError.BadRequest]
      seenList shouldBe empty
      count("data_sources") shouldBe before
    }

    "refuse a malformed key and a foreign token endpoint without echo, storing nothing" in {
      reset(objectScript(csv))
      val before = (count("data_sources"), count("connector_credentials"))
      create(payload(key = "NOT-A-KEY-SECRET-TEXT")).left.toOption.get.message should not include "SECRET-TEXT"
      create(payload(key = keyJson(extra = Map("token_uri" -> JsString("http://169.254.169.254/token"))))) shouldBe a[Left[_, _]]
      (count("data_sources"), count("connector_credentials")) shouldBe before
      seenList shouldBe empty
    }
  }

  "the gcsSource flag" should {
    "refuse create, infer and test with 403 FEATURE_OFF before any key is parsed or stored" in {
      reset(objectScript(csv))
      val before = (count("data_sources"), count("connector_credentials"))
      val unparseable = payload(key = "NOT-A-KEY")
      create(unparseable, svc = off).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.GcsSourceOff)
      await(off.inferGcs(GcsInferRequest("gcs", unparseable), user)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.GcsSourceOff)
      await(off.testGcs(GcsInferRequest("gcs", unparseable), user)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.GcsSourceOff)
      AuthRefusal.GcsSourceOff.code shouldBe "FEATURE_OFF"
      (count("data_sources"), count("connector_credentials")) shouldBe before
      seenList shouldBe empty
    }

    "refuse a config edit with 403 FEATURE_OFF while off, and a fixed field with a 400 while on" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "edit-me").toOption.get.source.id)
      def edit(g: FeatureGate) =
        await(new SourceConfigEditService(sources, null, null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, SqlRowsClaim.default, on.sheetsDerivation, g)
          .patch(id, PatchDataSourceRequest(None, Some(JsObject("bucket" -> JsString("other-bucket")))), user, unit()))
      edit(gate(None)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.GcsSourceOff)
      edit(gate(Some("gcsSource=owner"))).left.toOption.get shouldBe
        ServiceError.BadRequest("bucket cannot be changed after the source is created; create a new source")
    }

    "keep the source and its data but refuse the reads when it goes off for the owner" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "go-off").toOption.get.source.id)
      seen.clear()
      val r = await(off.preview(id, user))
      r.isLeft shouldBe true
      await(off.refresh(id, user, unit())).isLeft shouldBe true
      seenList shouldBe empty // no outbound request: not a metadata call, not a token, not the object
      await(sources.findByIdOwned(id, user)).isDefined shouldBe true
    }
  }

  "a stored gcs source" should {
    "preview and refresh through the driver" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "pv").toOption.get.source.id)
      await(on.preview(id, user)).toOption.get.rows should have size 2
      await(on.refresh(id, user, unit())).toOption.get shouldBe a[GcsSource]
    }

    "store nothing from a refresh whose object key is edited while the object is read" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "late").toOption.get.source.id)
      LateRead.refusedAfterEdit(sources, id, user) {
        case g: GcsSource => g.copy(config = g.config.copy(objectKey = "other.csv"))
        case other        => other
      } { edit =>
        val answer = script
        script = seen => { edit(); answer(seen) }
      }(on.refresh(id, user, unit()))(ExecutionContext.global)
    }

    "issue only GET requests across create, preview and refresh" in {
      reset(objectScript(csv))
      val id = DataSourceId(create(payload(), "ro").toOption.get.source.id)
      await(on.preview(id, user)); await(on.refresh(id, user, unit()))
      seenList.map(_.method).toSet shouldBe Set("GET")
    }

    "delete its encrypted key in the same transaction as the source" in {
      reset(objectScript(csv))
      val id     = DataSourceId(create(payload(), "to-delete").toOption.get.source.id)
      val credId = await(sources.findByIdOwned(id, user)).get.asInstanceOf[GcsSource].config.credentialId
      await(creds.get(credId, owner)).isDefined shouldBe true
      await(sources.delete(id, user)) shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }

    "delete its key in a tagged workspace teardown" in {
      reset(objectScript(csv))
      val id     = DataSourceId(create(payload(), "to-teardown").toOption.get.source.id)
      val credId = await(sources.findByIdOwned(id, user)).get.asInstanceOf[GcsSource].config.credentialId
      await(db.run(sqlu"UPDATE data_sources SET tag = 'gcs-teardown' WHERE id = ${id.value}"))
      val outcome = await(new WorkspaceTeardownRepository(new DbContext(db, db))(ExecutionContext.global).teardown("gcs-teardown", dryRun = false, user))
      outcome.committed shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }

    "keep a bigquery source's key row named bigquery:<id>, and delete it with the source (the shared prefix and delete map)" in {
      val sid = DataSourceId(UUID.randomUUID().toString)
      val bq = await(sources.insertWithCredential(user, creds, validKeyJson, sid) { cid =>
        val now = Instant.now()
        BigQuerySource(sid, "bq-key-check", owner, now, now, BigQuerySourceConfig("p", None, None, Some("SELECT 1"), None, None, cid, "e@x"))
      })
      val meta = await(creds.get(bq.config.credentialId, owner)).get
      meta.name shouldBe s"bigquery:${sid.value}"
      await(sources.delete(sid, user)) shouldBe true
      await(creds.get(bq.config.credentialId, owner)) shouldBe None
    }
  }

  "a pipeline run over a stored gcs source" should {
    def engine(d: GcsConnectorDriver) = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), gcs = d)(ExecutionContext.global)
    def stored(name: String): DataSource = {
      val id = create(payload(), name).toOption.get.source.id
      await(sources.findByIdInternal(DataSourceId(id))).get
    }

    "read the same rows as preview, with only GET requests" in {
      reset(objectScript(csv))
      val src     = stored("run-same")
      val preview = await(on.preview(DataSourceId(src.id.value), user)).toOption.get.rows
      val (rows, stats) = await(engine(driver).loadRowsWithStats(src, sources))
      rows should have size preview.size.toLong
      rows should have size 2
      stats.truncated shouldBe false
      seenList.map(_.method).toSet shouldBe Set("GET")
    }

    "be refused as a read limit, with no outbound request, once the flag is off for the owner" in {
      reset(objectScript(csv))
      val src = stored("run-off")
      seen.clear()
      val failure = Await.ready(engine(offDriver).loadRowsWithStats(src, sources), 30.seconds).value.get.failed.get
      failure shouldBe a[SourceReadLimitException]
      failure.getMessage should include(FeatureFlags.GcsSourceOffMessage)
      seenList shouldBe empty
    }
  }

  "the V168 migration" should {
    "accept a gcs row and still reject an unknown kind" in {
      val ok = Try(await(db.run(
        sqlu"""INSERT INTO data_sources (id, name, owner_id, source_type, config, created_at, updated_at)
               VALUES (${UUID.randomUUID().toString}, 'v168', ${owner.value}::uuid, 'gcs', '{}', now(), now())""")))
      ok.isSuccess shouldBe true
      val bad = Try(await(db.run(
        sqlu"""INSERT INTO data_sources (id, name, owner_id, source_type, config, created_at, updated_at)
               VALUES (${UUID.randomUUID().toString}, 'v168bad', ${owner.value}::uuid, 'not_a_kind', '{}', now(), now())""")))
      bad.isFailure shouldBe true
    }
  }
}
