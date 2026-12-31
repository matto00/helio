package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, DataSourceResponse, PatchDataSourceRequest, SnowflakeCreateSourceRequest, SnowflakeInferRequest, SnowflakeSourceConfigPayload}
import com.helio.domain.connectors.{PrincipalSlots, SchemaSiblings, SchemaUnit, SnowflakeAccount, SnowflakeConnectorDriver, SnowflakePrivateKey, SnowflakeSqlGuard, SnowflakeStub, SnowflakeTestKeys, SqlRowsClaim, WeightedReadPool}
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

/** HEL-542: create, flag, redaction, delete, config-edit and pipeline-run paths of a `snowflake` source through the real service and an embedded
 *  Postgres running the real Flyway chain (so V175 is exercised). Snowflake is the loopback fake; the key is generated in the test. */
class SnowflakeSourceServiceSpec extends AnyWordSpec with Matchers with SnowflakeStub with DataSourceProtocol {

  private var pg: EmbeddedPostgres                 = _
  private var db: JdbcBackend.Database             = _
  private var sources: DataSourceRepository        = _
  private var creds: ConnectorCredentialRepository = _
  private var on: SourceService                    = _
  private var off: SourceService                   = _
  private var driver: SnowflakeConnectorDriver     = _
  private var offDriver: SnowflakeConnectorDriver  = _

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
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel542-test")))
    creds   = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    val onGate  = gate(Some("snowflakeSource=owner"))
    val offGate = gate(None)
    def mkDriver(g: FeatureGate) =
      new SnowflakeConnectorDriver(creds, id => g.decide(FeatureFlags.SnowflakeSource, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(sfSystem) {
        override protected def apiBase(a: SnowflakeAccount): String = stubOrigin
      }
    driver    = mkDriver(onGate)
    on        = new SourceService(sources, null, snowflake = driver, featureGate = onGate)
    offDriver = mkDriver(offGate)
    off       = new SourceService(sources, null, snowflake = offDriver, featureGate = offGate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def count(table: String): Int = await(db.run(sql"SELECT count(*) FROM #$table".as[Int].head))

  private def payload(
      privateKey: Option[String] = Some(SnowflakeTestKeys.privatePem),
      warehouse: Option[String] = Some("WH"),
      role: Option[String] = Some("READER"),
      userName: Option[String] = Some(sfUser),
      query: Option[String] = Some("SELECT ID, NAME FROM t"),
      accountName: Option[String] = Some(account),
      database: Option[String] = None
  ) = SnowflakeSourceConfigPayload(account = accountName, user = userName, warehouse = warehouse, role = role, query = query, database = database, privateKey = privateKey)

  private def create(p: SnowflakeSourceConfigPayload, name: String = "sf", svc: SourceService = on): Either[ServiceError, CreateSourceResponse] =
    await(svc.createSnowflake(SnowflakeCreateSourceRequest(name, "snowflake", p), user))

  private def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  private def created(name: String): DataSourceId = DataSourceId(create(payload(), name).toOption.get.source.id)

  private def noKey(text: String): Unit = {
    SnowflakeTestKeys.privateBody.foreach(line => text should not include line)
    text should not include "PRIVATE KEY"
    text should not include "credentialId"
    text should not include "\"privateKey\""
    ()
  }

  "creating a snowflake source with the flag on" should {
    "store the source and its encrypted key together and save the reported column types" in {
      reset(standard())
      val before = count("connector_credentials")
      val out    = create(payload()).toOption.get
      out.fetchError shouldBe None
      out.inferredSchema.get.fields.map(f => (f.name, f.dataType, f.nullable)) shouldBe Seq(("ID", "integer", false), ("NAME", "string", true))
      count("connector_credentials") shouldBe before + 1
      submits.map(_.statement) shouldBe List("SELECT * FROM (\nSELECT ID, NAME FROM t\n) LIMIT 0")
      val stored = await(sources.findByIdOwned(DataSourceId(out.source.id), user)).get.asInstanceOf[SnowflakeSource]
      stored.config.keyFingerprint shouldBe SnowflakeTestKeys.fingerprint(SnowflakeTestKeys.pair.getPublic)
      await(creds.get(stored.config.credentialId, owner)).get.name shouldBe s"snowflake:${stored.id.value}"
    }

    "carry no key material in the create, list, rename, preview or refresh responses" in {
      reset(standard())
      val out  = create(payload(), "redact").toOption.get
      val id   = DataSourceId(out.source.id)
      val text = out.toJson.compactPrint
      text should include("\"hasPrivateKey\":true")
      text should include("\"authMethod\":\"key_pair\"")
      text should include(SnowflakeTestKeys.fingerprint(SnowflakeTestKeys.pair.getPublic).drop(7).take(10))
      val stored = await(sources.findByIdOwned(id, user)).get.asInstanceOf[SnowflakeSource]
      val listed = await(sources.findAll(owner, Page(0, 100), None)).items
        .map(ds => DataSourceResponse.fromDomain(ds, await(StoredColumns.of(sources, ds.id))).toJson.compactPrint).mkString
      val renamed = DataSourceResponse.fromDomain(stored.copy(name = "renamed"), await(StoredColumns.of(sources, id))).toJson.compactPrint
      val preview = await(on.preview(id, user)).toOption.get
      preview.rows should have size 2
      val refreshed = DataSourceResponse.fromDomain(await(on.refresh(id, user, unit())).toOption.get, Vector.empty).toJson.compactPrint
      Seq(text, listed, renamed, preview.toString, refreshed, stored.toString).foreach(noKey)
    }

    "answer a fetchError envelope for a refused sign-in, without the token" in {
      reset(s => Future.successful(failure(401, "390144", s"JWT ${s.token} is invalid", s.handle)))
      val out = create(payload(), "bad-sign-in").toOption.get
      out.fetchError.get should startWith(SnowflakeConnectorDriver.AuthMessage)
      out.toJson.compactPrint should not include submits.head.token
    }

    "refuse a missing field or an unsuitable key with a 400 naming it, store nothing and send nothing" in {
      reset(standard())
      val before = (count("data_sources"), count("connector_credentials"))
      val missing = Seq(
        payload(accountName = None) -> "account", payload(userName = Some(" ")) -> "user", payload(warehouse = None) -> "warehouse",
        payload(role = None) -> "role", payload(query = None) -> "query", payload(privateKey = None) -> "privateKey"
      )
      for ((p, field) <- missing) {
        val error = create(p).left.toOption.get
        error shouldBe a[ServiceError.BadRequest]
        error.message should include(field)
      }
      val bad = Seq(
        payload(privateKey = Some("SECRETTEXT")) -> SnowflakePrivateKey.Malformed,
        payload(privateKey = Some(SnowflakeTestKeys.pkcs8Pem(SnowflakeTestKeys.ec()))) -> SnowflakePrivateKey.NotRsa,
        payload(accountName = Some("evil.com/")) -> SnowflakeAccount.Malformed,
        payload(query = Some("SELECT SYSTEM$WAIT(1)")) -> SnowflakeSqlGuard.SystemFunctionMessage
      )
      for ((p, message) <- bad) {
        val error = create(p).left.toOption.get
        error shouldBe a[ServiceError.BadRequest]
        error.message should include(message)
        error.message should not include "SECRETTEXT"
      }
      (count("data_sources"), count("connector_credentials")) shouldBe before
      seenList shouldBe empty
    }
  }

  "infer and test" should {
    "read a source that does not exist yet, storing nothing" in {
      reset(standard())
      val before = (count("data_sources"), count("connector_credentials"))
      await(on.inferSnowflake(SnowflakeInferRequest("snowflake", payload()), user)).toOption.get.fields.map(_.name) shouldBe Seq("ID", "NAME")
      await(on.testSnowflake(SnowflakeInferRequest("snowflake", payload()), user)).toOption.get.ok shouldBe true
      submits.map(_.statement.take(7)) shouldBe List("SELECT ", "EXPLAIN")
      (count("data_sources"), count("connector_credentials")) shouldBe before
    }
  }

  "the snowflakeSource flag" should {
    "refuse create, infer and test with 403 FEATURE_OFF before any key is parsed or stored" in {
      reset(standard())
      val before      = (count("data_sources"), count("connector_credentials"))
      val unparseable = payload(privateKey = Some("not a key"))
      create(unparseable, svc = off).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.SnowflakeSourceOff)
      await(off.inferSnowflake(SnowflakeInferRequest("snowflake", unparseable), user)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.SnowflakeSourceOff)
      await(off.testSnowflake(SnowflakeInferRequest("snowflake", unparseable), user)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.SnowflakeSourceOff)
      AuthRefusal.SnowflakeSourceOff.code shouldBe "FEATURE_OFF"
      (count("data_sources"), count("connector_credentials")) shouldBe before
      seenList shouldBe empty
    }

    "refuse a config edit while off (403), and another account while on, the row unchanged" in {
      reset(standard())
      val id     = created("edit-me")
      val before = await(sources.findByIdOwned(id, user)).get
      def edit(g: FeatureGate) =
        await(new SourceConfigEditService(sources, null, null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, SqlRowsClaim.default, on.sheetsDerivation, g)
          .patch(id, PatchDataSourceRequest(None, Some(JsObject("account" -> JsString("other-account")))), user, unit()))
      edit(gate(None)).left.toOption.get shouldBe ServiceError.AuthRefused(AuthRefusal.SnowflakeSourceOff)
      val refused = edit(gate(Some("snowflakeSource=owner"))).left.toOption.get
      refused shouldBe a[ServiceError.BadRequest]
      refused.message shouldBe "account cannot be changed after the source is created; create a new source"
      await(sources.findByIdOwned(id, user)).get shouldBe before
    }

    "store nothing from a refresh whose query is edited while Snowflake answers it" in {
      reset(standard())
      val id = created("late")
      LateRead.refusedAfterEdit(sources, id, user) {
        case s: SnowflakeSource => s.copy(config = s.config.copy(query = "SELECT ID FROM t"))
        case other              => other
      } { edit =>
        val answer = script
        script = request => { edit(); answer(request) }
      }(on.refresh(id, user, unit()))(ExecutionContext.global)
    }

    "keep the source but refuse every read, sending nothing and decrypting no key, when it is off for the owner" in {
      reset(standard())
      val id = created("go-off")
      clearSeen()
      await(off.preview(id, user)).isLeft shouldBe true
      await(off.refresh(id, user, unit())).isLeft shouldBe true
      val src     = await(sources.findByIdInternal(id)).get
      val failure = Await.ready(engine(offDriver).loadRowsWithStats(src, sources), 30.seconds).value.get.failed.get
      failure shouldBe a[SourceReadLimitException]
      failure.getMessage should include(FeatureFlags.SnowflakeSourceOffMessage)
      seenList shouldBe empty
      await(sources.findByIdOwned(id, user)).isDefined shouldBe true
    }
  }

  private def engine(d: SnowflakeConnectorDriver) = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), snowflake = d)(ExecutionContext.global)

  "a pipeline run over a stored snowflake source" should {
    "read the rows with the stored key, EXPLAIN first" in {
      reset(standard(s => result(s.handle, rows = someRows(0, 25))))
      val id = created("run")
      clearSeen()
      val src           = await(sources.findByIdInternal(id)).get
      val (rows, stats) = await(engine(driver).loadRowsWithStats(src, sources))
      rows should have size 25
      stats.truncated shouldBe false
      submits.map(_.statement.take(7)) shouldBe List("EXPLAIN", "SELECT ")
      seenList.flatMap(_.problem) shouldBe empty
    }
  }

  "deleting a snowflake source" should {
    "delete its key with it" in {
      reset(standard())
      val id     = created("to-delete")
      val credId = await(sources.findByIdOwned(id, user)).get.asInstanceOf[SnowflakeSource].config.credentialId
      await(sources.delete(id, user)) shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }

    "delete its key in a tagged workspace teardown" in {
      reset(standard())
      val id     = created("to-teardown")
      val credId = await(sources.findByIdOwned(id, user)).get.asInstanceOf[SnowflakeSource].config.credentialId
      await(db.run(sqlu"UPDATE data_sources SET tag = 'sf-teardown' WHERE id = ${id.value}"))
      await(new WorkspaceTeardownRepository(new DbContext(db, db))(ExecutionContext.global).teardown("sf-teardown", dryRun = false, user)).committed shouldBe true
      await(creds.get(credId, owner)) shouldBe None
    }
  }

  "the V175 migration" should {
    "accept a snowflake row and still reject an unknown kind, keeping every earlier kind" in {
      def insert(kind: String) = Try(await(db.run(
        sqlu"""INSERT INTO data_sources (id, name, owner_id, source_type, config, created_at, updated_at)
               VALUES (${UUID.randomUUID().toString}, 'v175', ${owner.value}::uuid, $kind, '{}', now(), now())""")))
      insert("snowflake").isSuccess shouldBe true
      for (k <- Seq("rest_api", "csv", "dataset", "sql", "text", "pdf", "image", "bigquery", "gcs", "s3", "webhook")) withClue(k)(insert(k).isSuccess shouldBe true)
      insert("not_a_kind").isFailure shouldBe true
    }
  }
}
