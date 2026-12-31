package com.helio.services.sources

import com.helio.domain.connectors.{BigQueryConnectorDriver, BigQueryStub, ServiceAccountKey}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.pipelines.{PipelineRunService, PipelineSchedulerService}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.UserSeeding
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
import scala.util.Success

/** HEL-2252: manual and scheduled runs over a stored BigQuery source through the real run service and scheduler, with the flag on for a first good
 *  run and then off for the owner. The refused run fails with the turned-off message, sends nothing, and leaves the stored rows as they were. The
 *  stub answers DIFFERENT rows once the flag is off, so a read that got through would overwrite them. */
class BigQueryFlagRunSpec extends AnyWordSpec with Matchers with BigQueryStub {

  private var pg: EmbeddedPostgres             = _
  private var db: JdbcBackend.Database         = _
  private var sources: DataSourceRepository    = _
  private var creds: ConnectorCredentialRepository = _
  private var runs: PipelineRunService         = _
  private var scheduler: PipelineSchedulerService = _
  private var schedules: PipelineScheduleRepository = _
  private var snapshots: NodeSnapshotRepository = _

  @volatile private var enabled = true

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)
  private val clock = new Clock { override def now(): Instant = Instant.now() }

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2252-run")))
    creds     = new ConnectorCredentialRepository(ctx, backend)
    sources   = new DataSourceRepository(ctx)
    schedules = new PipelineScheduleRepository(ctx)
    snapshots = new NodeSnapshotRepository(ctx)
    val driver = new BigQueryConnectorDriver(creds, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false,
      ownerGate = id => Future.successful(Some(enabled && id == owner)))(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    val pipelines = new PipelineRepository(ctx, sources)
    val steps     = new PipelineStepRepository(ctx)
    val runRepo   = new PipelineRunRepository(ctx)
    runs = new PipelineRunService(
      pipelines, steps, sources, runRepo, new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")),
      outputRepo = new OutputRepository(ctx), nodeSnapshotRepo = snapshots, bigQuery = driver
    )
    scheduler = new PipelineSchedulerService(schedules, pipelines, steps, runRepo, runs, clock)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 60.seconds)

  private def answer(value: String): Unit = {
    seen.clear()
    script = s =>
      if (s.isDryRun) dryRun(Some("SELECT"), 10)
      else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":${schemaOf(field("name", "STRING"))},"rows":${rowsOf(rowOf(Some(value)))},"totalRows":"1"}""")
  }

  /** A stored BigQuery source with a real encrypted key, and a pipeline over it with one Output on its root, after one good run. */
  private def pipelineWithStoredRows(): String = {
    enabled = true
    answer("kept")
    val sid = DataSourceId(UUID.randomUUID().toString)
    await(sources.insertWithCredential(user, creds, validKeyJson, sid) { cid =>
      val now = Instant.now()
      BigQuerySource(sid, "events", owner, now, now, BigQuerySourceConfig("my-project", None, None, Some("SELECT name FROM ds.t"), None, None, cid, "sa@my-project.iam.gserviceaccount.com"))
    })
    val pid = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${owner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, ${sid.value}, 0)""",
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
             VALUES (${UUID.randomUUID().toString}, $pid, NULL, ${owner.value}::uuid, 'out', 'table', '{}'::jsonb, '[]'::jsonb, 0, now(), now(), $pid)"""
    )))
    await(runs.submit(PipelineId(pid), isDry = false, user)).fold(e => fail(s"the good run was refused: $e"), identity)
    storedRows(pid) shouldBe Vector(JsObject("name" -> JsString("kept")))
    pid
  }

  private def storedRows(pid: String): Vector[JsObject] = await(snapshots.listRows(pid, None, explicitRootId = Some(pid)))

  private def runLog(pid: String): Vector[(String, Option[String])] =
    await(db.run(sql"""SELECT status, error_log FROM pipeline_runs WHERE pipeline_id = $pid ORDER BY started_at""".as[(String, Option[String])]))

  private def turnOff(): Unit = { enabled = false; answer("overwritten") }

  private def assertRefusedAndKept(pid: String): Unit = {
    val last = runLog(pid).last
    last._1 shouldBe "failed"
    last._2.getOrElse("") should include(FeatureFlags.BigQuerySourceOffMessage)
    seenList shouldBe empty
    storedRows(pid) shouldBe Vector(JsObject("name" -> JsString("kept")))
  }

  "a run over a BigQuery source whose owner has the flag off" should {
    "fail as a manual run with the turned-off message, send nothing and keep the stored rows" in {
      val pid = pipelineWithStoredRows()
      turnOff()
      val result = await(runs.submit(PipelineId(pid), isDry = false, user))
      val err = result.left.toOption.getOrElse(fail(s"the run was not refused: $result"))
      err shouldBe a[ServiceError.UnprocessableEntity]
      err.message should include(FeatureFlags.BigQuerySourceOffMessage)
      assertRefusedAndKept(pid)
    }

    "fail as a scheduled run with the turned-off message, send nothing and keep the stored rows" in {
      val pid = pipelineWithStoredRows()
      turnOff()
      val past = Instant.now().minusSeconds(60)
      await(schedules.upsert(PipelineSchedule(PipelineScheduleId(UUID.randomUUID().toString), PipelineId(pid), ScheduleKind.Interval, "30m",
        enabled = true, timezone = "UTC", nextRunAt = Some(past), lastRunAt = None, createdAt = past, updatedAt = past), user))
      await(scheduler.tickAndAwaitRuns())
      runLog(pid) should have size 2
      assertRefusedAndKept(pid)
    }
  }
}
