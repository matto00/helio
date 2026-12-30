package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, PatchDataSourceRequest, SnowflakeCreateSourceRequest, SnowflakeSourceConfigPayload}
import com.helio.domain.connectors.{PrincipalSlots, SchemaSiblings, SchemaUnit, SnowflakeAccount, SnowflakeConnectorDriver, SnowflakeStub, SnowflakeTestKeys, WeightedReadPool}
import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimits}
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{StoredColumns, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.util.Success

/** HEL-2321: the owner's config edit of a saved Snowflake source through the real service and an embedded Postgres, Snowflake being the loopback
 *  fake, which records every request: an edit sends nothing to it at all. */
class SnowflakeSourceConfigEditSpec extends AnyWordSpec with Matchers with SnowflakeStub with DataSourceProtocol {

  private var pg: EmbeddedPostgres             = _
  private var db: JdbcBackend.Database         = _
  private var sources: DataSourceRepository    = _
  private var service: SourceService           = _
  private var driver: SnowflakeConnectorDriver = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)
  private val token = AuthenticatedUser(owner, AuditSource.Mcp, Some(ApiTokenId("tok-1")))

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx     = new DbContext(db, db)
    val bytes   = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2321-test")))
    val creds   = new ConnectorCredentialRepository(ctx, backend)
    sources = new DataSourceRepository(ctx)
    val gate = new FeatureGate(FeatureFlagResolver.build(FeatureFlags.all, Some("snowflakeSource=owner"), log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))
    driver = new SnowflakeConnectorDriver(creds, id => gate.decide(FeatureFlags.SnowflakeSource, id), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(sfSystem) {
      override protected def apiBase(a: SnowflakeAccount): String = stubOrigin
    }
    service = new SourceService(sources, null, snowflake = driver, featureGate = gate)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)
  private def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  private val Query    = "SELECT ID, NAME FROM t"
  private val NewQuery = "SELECT ID, TOTAL FROM t"

  private def answering(names: Seq[String] = Seq("ID", "NAME"), count: Int = 3): Seen => Future[HttpResponse] =
    standard(s => result(s.handle, names.map(column(_, "text")), (1 to count).map(i => names.map(n => Some(s"$n$i")))))

  private def create(name: String, database: Option[String] = None, schema: Option[String] = None): DataSourceId = {
    reset(answering())
    val payload = SnowflakeSourceConfigPayload(account = Some(account), user = Some(sfUser), warehouse = Some("WH"), role = Some("READER"), query = Some(Query),
      database = database, schema = schema, privateKey = Some(SnowflakeTestKeys.privatePem))
    val created = await(service.createSnowflake(SnowflakeCreateSourceRequest(name, "snowflake", payload), user)).toOption.get
    created.fetchError shouldBe None
    clearSeen()
    DataSourceId(created.source.id)
  }

  private def patch(id: DataSourceId, caller: AuthenticatedUser, config: (String, JsValue)*): Either[ServiceError, CreateSourceResponse] =
    await(service.configEdit.patch(id, PatchDataSourceRequest(None, Some(JsObject(config: _*))), caller, unit()))

  private def edited(id: DataSourceId, config: (String, JsValue)*): CreateSourceResponse =
    patch(id, user, config: _*).fold(err => fail(s"edit refused: ${err.message}"), identity)

  private def stored(id: DataSourceId): SnowflakeSource = await(sources.findByIdInternal(id)).get.asInstanceOf[SnowflakeSource]
  private def columns(id: DataSourceId): Seq[String]    = await(StoredColumns.of(sources, id)).map(_.name)

  private def engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), snowflake = driver)(ExecutionContext.global)
  private def runRows(id: DataSourceId) = await(engine.loadRowsWithStats(stored(id), sources))._1

  "an edit of a Snowflake query, database or schema" should {
    "be saved for an access token without contacting Snowflake, keeping the old columns until a refresh reads the new ones" in {
      val id     = create("over-the-api")
      val before = stored(id).config
      val after  = patch(id, token, "query" -> JsString(NewQuery), "database" -> JsString("DB"), "schema" -> JsString("PUBLIC")).toOption.get
      after.fetchError shouldBe None
      after.inferredSchema shouldBe None
      after.source.inferredSchema.map(_.name) shouldBe Vector("ID", "NAME")
      seenList shouldBe empty
      stored(id).config shouldBe before.copy(query = NewQuery, database = Some("DB"), schema = Some("PUBLIC"))
      columns(id) shouldBe Seq("ID", "NAME")

      reset(answering(Seq("ID", "TOTAL")))
      await(service.refresh(id, user, unit())).isRight shouldBe true
      columns(id) shouldBe Seq("ID", "TOTAL")
      submits.map(_.statement) shouldBe List(s"SELECT * FROM (\n$NewQuery\n) LIMIT 0")
      submits.head.body.fields("database") shouldBe JsString("DB")
      submits.head.body.fields("warehouse") shouldBe JsString("WH")
      submits.head.body.fields("role") shouldBe JsString("READER")
      seenList.flatMap(_.problem) shouldBe empty
    }

    "clear database and schema with null" in {
      val id = create("clear", database = Some("DB"), schema = Some("PUBLIC"))
      edited(id, "database" -> JsNull, "schema" -> JsNull)
      (stored(id).config.database, stored(id).config.schema) shouldBe (None, None)
      seenList shouldBe empty
    }

    "refuse a query that writes, with create's message, writing and sending nothing" in {
      val id     = create("writes")
      val before = stored(id).config
      for (query <- Seq("DELETE FROM t", "SELECT 1; DROP TABLE t", "CALL p()"); caller <- Seq(user, token)) withClue(query) {
        val refusal = patch(id, caller, "query" -> JsString(query)).left.toOption.get
        refusal shouldBe a[ServiceError.BadRequest]
        refusal.message should startWith("Snowflake sources are read-only: ")
      }
      patch(id, user, "query" -> JsString("  ")).left.toOption shouldBe Some(ServiceError.BadRequest("query is required"))
      patch(id, user, "query" -> JsNull).left.toOption shouldBe Some(ServiceError.BadRequest("query must not be null"))
      seenList shouldBe empty
      stored(id).config shouldBe before
    }
  }

  "a row cap edit of a Snowflake source" should {
    "send nothing, keep the columns, and cap the next run; null clears it" in {
      val id = create("cap")
      val after = edited(id, "rowCap" -> JsNumber(2))
      after.inferredSchema shouldBe None
      after.source.inferredSchema.map(_.name) shouldBe Vector("ID", "NAME")
      seenList shouldBe empty
      reset(answering())
      runRows(id) should have size 2
      edited(id, "rowCap" -> JsNull)
      stored(id).config.rowCap shouldBe None
      runRows(id) should have size 3
    }
  }

  "a query edited while a run is reading the source" should {
    "leave that read on the old query and give the next one the new query" in {
      val id      = create("held")
      val release = Promise[Unit]()
      val inner   = answering()
      reset(s => if (s.kind == "submit" && s.isExplain) release.future.flatMap(_ => inner(s))(ExecutionContext.global) else inner(s))
      val reading = engine.loadRowsWithStats(stored(id), sources)
      val deadline = 10.seconds.fromNow
      while (submits.isEmpty && deadline.hasTimeLeft()) Thread.sleep(20)
      submits should have size 1
      edited(id, "query" -> JsString(NewQuery))
      release.success(())
      await(reading)
      submits.map(_.statement).foreach(_ should include(Query))
      submits.map(_.isExplain) shouldBe List(true, false)

      reset(answering())
      runRows(id)
      submits.map(_.statement).foreach(_ should include(NewQuery))
      submits should have size 2
    }
  }
}
