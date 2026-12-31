package com.helio.services.pipelines

import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.steps.{AnalyzeWithAiConfig, AnalyzeWithAiOutputField, ComputeConfig}
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.audit.AuditService
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json.JsString
import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** Shared fixtures and DB lifecycle of [[FireTimeRunConfigGateSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait FireTimeRunConfigGateSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var ctx: DbContext                     = _
  protected var dataSourceRepo: DataSourceRepository       = _
  protected var pipelineStepRepo: PipelineStepRepository   = _
  protected var pipelineRepo: PipelineRepository           = _
  protected var pipelineRootRepo: PipelineRootRepository   = _
  protected var pipelineRunRepo: PipelineRunRepository     = _
  protected var scheduleRepo: PipelineScheduleRepository   = _
  protected var debounceRepo: PipelineAutoRunDebounceRepository = _
  protected var guardRepo: PipelineRunGuardRepository      = _
  protected var auditService: AuditService                 = _

  protected val SkipPrefix = "Step configuration invalid; scheduled run not attempted: "

  override def beforeAll(): Unit = {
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
    debounceRepo     = new PipelineAutoRunDebounceRepository(ctx)
    guardRepo        = new PipelineRunGuardRepository(ctx)
    auditService     = new AuditService(new AuditEventRepository(ctx))
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close() }

  protected def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  protected class FakeClock(@volatile private var instant: Instant) extends Clock {
    def set(i: Instant): Unit   = instant = i
    override def now(): Instant = instant
  }

  protected val t0 = Instant.parse("2026-03-01T00:00:00Z")

  protected val bigGuard = PipelineRunGuardConfig(
    rateLimitPerWindow = 1000, rateWindowSeconds = 60, maxConcurrent = 100,
    concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30
  )

  // The PipelineRunService under test wires a REAL guard repo (HEL-505 budget is observable) and a
  // REAL audit service (a submit audit event is observable).
  protected def newRunService(repo: PipelineRunRepository = pipelineRunRepo, liveSchedules: PipelineScheduleRepository = null): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, repo,
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")),
      auditService = auditService, pipelineRunGuardRepo = guardRepo, guardConfig = bigGuard,
      outputRepo = new OutputRepository(ctx), liveSchedules = liveSchedules
    )

  protected def newTrigger(): AutoRunTriggerService =
    new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo, 1L)

  protected def newScheduler(runService: PipelineRunService, clock: Clock): PipelineSchedulerService =
    new PipelineSchedulerService(
      scheduleRepo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService, clock,
      pipelineRunGuardRepo = guardRepo, autoRunDebounceRepo = debounceRepo,
      autoRunTriggerService = new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo)
    )

  protected def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"DELETE FROM pipeline_run_rate_window",
      sqlu"DELETE FROM pipelines",
      sqlu"DELETE FROM dataset_rows",
      sqlu"DELETE FROM data_sources",
      sqlu"DELETE FROM users"
    )))
  }

  /** A pipeline over a one-row dataset plus its owner. */
  protected final case class Scenario(owner: UserId, dsId: DataSourceId, pid: PipelineId) {
    def user: AuthenticatedUser = AuthenticatedUser(owner)
  }

  protected def seedScenario(): Scenario = {
    import PostgresProfile.api._
    val ownerId = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"$ownerId@test.local"}, now())"""))
    val owner  = UserId(ownerId)
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "ds", owner, now, now)
    val declared = Vector(DatasetFieldDeclaration("name", DataFieldType.StringType))
    val schema = declared.map(f => SchemaField(f.name, DataFieldType.asString(f.fieldType)))
    await(dataSourceRepo.insertDatasetSource(source, declared, Vector(Vector(JsString("seed"))), schema, AuthenticatedUser(owner)))
    val pid = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES (${UUID.randomUUID().toString}, $pid, ${source.id.value}, 0)"""
    )))
    Scenario(owner, source.id, PipelineId(pid))
  }

  /** A `compute` step with an EMPTY required `column` -- certain to fail `STEP_CONFIG_INVALID`. */
  protected def seedMisconfiguredStep(s: Scenario, enabled: Boolean): PipelineStep =
    await(pipelineStepRepo.insertInternal(s.pid, "compute", ComputeConfig("", "1 + 1", None), enabled = enabled, parentStepId = None, explicitRootId = None))

  /** An `analyzewithai` step: valid config, but the cost verdict denies auto-run for it (`ai-step`). */
  protected def seedAiStep(s: Scenario, enabled: Boolean): PipelineStep = {
    val cfg = AnalyzeWithAiConfig("name", "go", Vector(AnalyzeWithAiOutputField("sentiment", "string")))
    await(pipelineStepRepo.insertInternal(s.pid, "analyzewithai", cfg, enabled = enabled, parentStepId = None, explicitRootId = None))
  }

  protected def setStepEnabled(step: PipelineStep, enabled: Boolean): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE pipeline_steps SET enabled = $enabled WHERE id = ${step.id.value}"))
  }

  /** Persist a step config that cannot be decoded -- `listByPipelineInternal` throws on every call. */
  protected def corruptStepConfig(step: PipelineStep): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE pipeline_steps SET config = 'not json' WHERE id = ${step.id.value}"))
  }

  protected def seedDueSchedule(s: Scenario, due: Instant): PipelineScheduleId = {
    val now = Instant.now()
    val sched = PipelineSchedule(
      PipelineScheduleId(UUID.randomUUID().toString), s.pid, ScheduleKind.Interval, "30m", enabled = true,
      timezone = "UTC", nextRunAt = Some(due), lastRunAt = None, createdAt = now, updatedAt = now
    )
    await(scheduleRepo.upsert(sched, s.user))
    sched.id
  }

  protected def runs(s: Scenario): Vector[PipelineRunRepository.PipelineRunRow] = await(pipelineRunRepo.listByPipelineInternal(s.pid))

  protected def rateWindowCount(s: Scenario): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT coalesce(sum(request_count), 0) FROM pipeline_run_rate_window WHERE user_id = ${s.owner.value}::uuid".as[Int].head))
  }

  protected def submitAuditCount(s: Scenario): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM audit_events WHERE action = 'pipeline.run.submit' AND resource_id = ${s.pid.value}".as[Int].head))
  }

  /** True when `submit` was ever entered for the pipeline. The audit event is written before the
   *  run starts, so unlike the rate window it is also written when the engine then throws on an
   *  undecodable step config (the rate window is only touched past the step listing). The audit
   *  write is asynchronous, hence the short settle. */
  protected def submitAttempted(s: Scenario): Boolean = { Thread.sleep(300); submitAuditCount(s) > 0 }

  protected def debounceRowExists(s: Scenario): Boolean = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT 1 FROM pipeline_auto_run_debounce WHERE pipeline_id = ${s.pid.value}".as[Int])).nonEmpty
  }

  protected def nextRunAt(s: Scenario): Option[Instant] = await(scheduleRepo.findByPipelineId(s.pid, s.user)).get.nextRunAt

  /** Captures the scheduler's log output for the duration of `body`. */
  protected def captureSchedulerLog[T](body: => T): (T, Vector[String]) = {
    val logger   = LoggerFactory.getLogger(classOf[PipelineSchedulerService]).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    val prior    = logger.getLevel
    logger.setLevel(Level.INFO)
    appender.start(); logger.addAppender(appender)
    try {
      val r = body
      (r, appender.list.asScala.toVector.map(_.getFormattedMessage))
    } finally { logger.detachAppender(appender); logger.setLevel(prior) }
  }
}
