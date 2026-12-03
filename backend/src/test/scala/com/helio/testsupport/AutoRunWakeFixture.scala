package com.helio.testsupport

import com.helio.app.{AutoRunDeadlineWake, AutoRunWakeActor}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.pipelines._
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.scaladsl.AskPattern._
import org.apache.pekko.actor.typed.{ActorRef, ActorSystem, Props, SpawnProtocol}
import org.apache.pekko.util.Timeout
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, Suite}
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json.JsString

import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1167: shared fixture for the deadline-wake specs -- an embedded Postgres plus a way to build several independent
 *  "instances" (own repository, trigger service, scheduler service, wake holder and wake actor) over the ONE database,
 *  each standing in for a separate backend process. The scheduler TICK is never started: a spec calls `tick()` itself. */
trait AutoRunWakeFixture extends BeforeAndAfterAll { this: Suite =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global
  protected val wakeSystem: ActorSystem[SpawnProtocol.Command] = ActorSystem(SpawnProtocol(), "auto-run-wake-spec")

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var ctx: DbContext                     = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var pipelineRepo: PipelineRepository     = _
  protected var pipelineStepRepo: PipelineStepRepository = _
  protected var pipelineRootRepo: PipelineRootRepository = _
  protected var pipelineRunRepo: PipelineRunRepository   = _
  protected var scheduleRepo: PipelineScheduleRepository = _
  protected var guardRepo: PipelineRunGuardRepository    = _

  /** One simulated backend process. */
  protected final class WakeInstance(
      val repo: PipelineAutoRunDebounceRepository,
      val trigger: AutoRunTriggerService,
      val scheduler: PipelineSchedulerService,
      val actor: ActorRef[AutoRunWakeActor.Command]
  )

  /** A repository with NO armed-row listener, for arming rows without waking anything (a listener-equipped repo would wake
   *  its instance and race the spec's own claim). */
  protected def plainRepo: PipelineAutoRunDebounceRepository = new PipelineAutoRunDebounceRepository(ctx)

  override def beforeAll(): Unit = {
    super.beforeAll()
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(20))
    ctx = new DbContext(db, db)
    dataSourceRepo   = new DataSourceRepository(ctx)
    pipelineStepRepo = new PipelineStepRepository(ctx)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)
    pipelineRootRepo = new PipelineRootRepository(ctx)
    pipelineRunRepo  = new PipelineRunRepository(ctx)
    scheduleRepo     = new PipelineScheduleRepository(ctx)
    guardRepo        = new PipelineRunGuardRepository(ctx)
  }

  override def afterAll(): Unit = {
    try { db.close(); embeddedPostgres.close(); wakeSystem.terminate() }
    finally super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  /** A full instance. `onArmed = None` wires the real holder (the production path); `Some(f)` replaces the listener. */
  protected def newInstance(debounceSeconds: Long, onArmed: Option[(PipelineId, Instant) => Unit] = None): WakeInstance = {
    val wake = new AutoRunDeadlineWake
    val repo = new PipelineAutoRunDebounceRepository(ctx, onArmed.getOrElse(wake.notifyArmed _))
    val trigger = new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, repo, debounceSeconds)
    val guard = PipelineRunGuardConfig(rateLimitPerWindow = 1000, rateWindowSeconds = 60, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30)
    val runService = new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo,
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")),
      pipelineRunGuardRepo = guardRepo, guardConfig = guard, outputRepo = new OutputRepository(ctx)
    )
    val scheduler = new PipelineSchedulerService(
      scheduleRepo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService, SystemClock,
      autoRunDebounceRepo = repo, autoRunTriggerService = trigger, staleClaimAfterSeconds = 300L
    )
    val actor = spawnWake(scheduler.fireDueAutoRun _)
    wake.set(actor)
    new WakeInstance(repo, trigger, scheduler, actor)
  }

  protected def spawnWake(fire: (PipelineId, Instant) => Future[Int]): ActorRef[AutoRunWakeActor.Command] = {
    implicit val timeout: Timeout = 5.seconds
    implicit val sched = wakeSystem.scheduler
    Await.result(
      wakeSystem.ask[ActorRef[AutoRunWakeActor.Command]](reply =>
        SpawnProtocol.Spawn(AutoRunWakeActor(fire, SystemClock), "", Props.empty, reply)),
      10.seconds
    )
  }

  protected def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"DELETE FROM pipeline_run_rate_window", sqlu"DELETE FROM pipelines", sqlu"DELETE FROM dataset_rows",
      sqlu"DELETE FROM data_sources", sqlu"DELETE FROM users"
    )))
  }

  protected def seedUser(): UserId = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@test.local"}, now())"))
    UserId(id)
  }

  /** A non-empty dataset (an empty one denies the auto-run verdict with `row-estimate-unavailable`). */
  protected def seedDataset(owner: UserId): DataSourceId = {
    val declared = Vector(DatasetFieldDeclaration("name", DataFieldType.StringType))
    val now      = Instant.now()
    val source   = DatasetSource(DataSourceId(UUID.randomUUID().toString), "ds", owner, now, now)
    val schema   = declared.map(f => SchemaField(f.name, DataFieldType.asString(f.fieldType)))
    await(dataSourceRepo.insertDatasetSource(source, declared, Vector(Vector(JsString("seed"))), schema, AuthenticatedUser(owner)))
    source.id
  }

  protected def seedPipeline(owner: UserId, rootDsId: DataSourceId): PipelineId = {
    import PostgresProfile.api._
    val pid = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${owner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES (${UUID.randomUUID().toString}, $pid, ${rootDsId.value}, 0)"""
    )))
    PipelineId(pid)
  }

  protected def runCount(pid: PipelineId): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM pipeline_runs WHERE pipeline_id = ${pid.value}".as[Int].head))
  }

  protected def debounceRowCount(pid: PipelineId): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pid.value}".as[Int].head))
  }

  /** Polls every 20 ms until `pred` holds or `until` (wall clock) passes; returns whether it held. */
  protected def pollUntil(until: Instant)(pred: => Boolean): Boolean = {
    while (Instant.now().isBefore(until) && !pred) Thread.sleep(20)
    pred
  }
}
