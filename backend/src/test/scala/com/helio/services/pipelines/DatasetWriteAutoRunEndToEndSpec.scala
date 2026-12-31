package com.helio.services.pipelines

import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.util.{Clock, SystemClock}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.DataSourceService
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.DatasetRowsTestSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json.JsString

import java.nio.file.Paths
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.duration.{DurationInt, DurationLong, FiniteDuration}
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1093 tasks.md 2.2/3.6/3.7/3.9 -- the write-time wiring (`DataSourceService`'s five
 *  row-mutation methods actually call `AutoRunTriggerService`), owner-attribution (a non-owning
 *  writer's auto-run counts against the pipeline OWNER's rate limit, not the writer's -- proven by
 *  a mutation-sensitive test: if attribution were wrong, the negative case below would flip to a
 *  false positive), a guard-rejected auto-run is recorded and never crashes the tick (3.7), and a
 *  real measured write-to-run latency (3.9, design.md Decision 5). */
class DatasetWriteAutoRunEndToEndSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "dataset-write-auto-run-e2e-spec")
  private implicit val mat: Materializer = SystemMaterializer(typedSystem).materializer

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var ctx: DbContext                     = _
  private var dataSourceRepo: DataSourceRepository       = _
  private var pipelineStepRepo: PipelineStepRepository   = _
  private var pipelineRepo: PipelineRepository           = _
  private var pipelineRootRepo: PipelineRootRepository   = _
  private var pipelineRunRepo: PipelineRunRepository     = _
  private var scheduleRepo: PipelineScheduleRepository   = _
  private var debounceRepo: PipelineAutoRunDebounceRepository = _
  private var guardRepo: PipelineRunGuardRepository      = _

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
    pipelineRepo      = new PipelineRepository(ctx, dataSourceRepo)
    pipelineRootRepo  = new PipelineRootRepository(ctx)
    pipelineRunRepo   = new PipelineRunRepository(ctx)
    scheduleRepo      = new PipelineScheduleRepository(ctx)
    debounceRepo      = new PipelineAutoRunDebounceRepository(ctx)
    guardRepo         = new PipelineRunGuardRepository(ctx)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  private def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"DELETE FROM pipeline_run_rate_window",
      sqlu"DELETE FROM pipelines",
      sqlu"DELETE FROM dataset_rows",
      sqlu"DELETE FROM data_sources",
      sqlu"DELETE FROM users"
    )))
  }

  private def seedUser(id: String = UUID.randomUUID().toString): UserId = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@test.local"}, now())
                          ON CONFLICT DO NOTHING"""))
    UserId(id)
  }

  /** HEL-1093: seeded with ONE row, not zero -- `PipelineCostEstimator`'s `estimateRows` sums
   *  `datasetRowCount` per root ONLY when `DataSourceRepository.countDatasetRows` (a `GROUP BY`)
   *  has an entry for that data source, which a genuinely EMPTY dataset never produces; a pipeline
   *  that has also never run (`lastRunRowCount = None`) then denies with `row-estimate-unavailable`
   *  -- irrelevant to this file's own auto-run-eligibility scenarios, so every fixture here avoids
   *  it by seeding a non-empty dataset. */
  private def seedDataset(owner: UserId, declared: Vector[DatasetFieldDeclaration]): DataSourceId = {
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "ds", owner, now, now)
    val schema = declared.map(f => SchemaField(f.name, DataFieldType.asString(f.fieldType)))
    await(dataSourceRepo.insertDatasetSource(source, declared, Vector(Vector(JsString("seed"))), schema, AuthenticatedUser(owner)))
    source.id
  }

  /** A single-root pipeline owned by `pipelineOwner`, whose root is `rootDsId` -- deliberately NOT
   *  required to be owned by `pipelineOwner` (design.md Context: a pipeline root's data source is
   *  only required to be owned by whoever ADDED it, an editor grantee in the general case). Raw
   *  SQL, bypassing any ACL check -- this test only needs the RESULTING row shape, not a
   *  realistic add-root flow. */
  private def seedPipeline(pipelineOwner: UserId, rootDsId: DataSourceId): PipelineId = {
    import PostgresProfile.api._
    val pid = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${pipelineOwner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES (${UUID.randomUUID().toString}, $pid, ${rootDsId.value}, 0)"""
    )))
    PipelineId(pid)
  }

  private def runCount(pid: PipelineId): Int = {
    import PostgresProfile.api._
    await(db.run(sql"""SELECT count(*) FROM pipeline_runs WHERE pipeline_id = ${pid.value}""".as[Int].head))
  }

  private def newDataSourceService(triggerService: AutoRunTriggerService): DataSourceService =
    new DataSourceService(dataSourceRepo, new LocalFileSystem(Paths.get("/")), autoRunTriggerService = triggerService)

  private def newTriggerService(debounceSeconds: Long): AutoRunTriggerService =
    new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo, debounceSeconds)

  private def newRunService(guardConfig: PipelineRunGuardConfig, guardClock: Clock = SystemClock): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo,
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")),
      pipelineRunGuardRepo = guardRepo, guardConfig = guardConfig,
      outputRepo = new OutputRepository(ctx), guardClock = guardClock
    )

  private class FakeClock(@volatile private var instant: Instant) extends Clock {
    def set(i: Instant): Unit   = instant = i
    override def now(): Instant = instant
  }

  private def newScheduler(runService: PipelineRunService, clock: Clock = SystemClock): PipelineSchedulerService =
    new PipelineSchedulerService(
      scheduleRepo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService, clock,
      autoRunDebounceRepo = debounceRepo,
      autoRunTriggerService = new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo), staleClaimAfterSeconds = 300L
    )

  /** Polls `tick()` on `scheduler` every 50ms until `predicate` holds or `timeout` elapses. */
  private def pollUntil(scheduler: PipelineSchedulerService, timeout: FiniteDuration)(predicate: => Boolean): Unit = {
    val deadline = System.nanoTime() + timeout.toNanos
    while (System.nanoTime() < deadline && !predicate) {
      await(scheduler.tickAndAwaitRuns())
      if (!predicate) Thread.sleep(50)
    }
  }

  "write-time wiring (HEL-1093 tasks.md 2.2)" should {

    "DataSourceService.appendRows schedules a debounce row for a downstream pipeline after a " +
      "successful write" in {
      cleanDb()
      val owner = seedUser()
      val declared = Vector(DatasetFieldDeclaration("name", DataFieldType.StringType))
      val dsId = seedDataset(owner, declared)
      val pid  = seedPipeline(owner, dsId)
      val triggerService = newTriggerService(debounceSeconds = 5L)
      val dataSourceService = newDataSourceService(triggerService)

      val result = await(dataSourceService.appendRows(dsId, Vector(Vector(JsString("alice"))), AuthenticatedUser(owner)))
      result shouldBe a[Right[_, _]]

      // The write path never submits synchronously -- the debounce UPSERT is fire-and-forget, so
      // poll (rather than a fixed sleep) for the row to appear, bounded well above any realistic
      // local-DB round trip.
      import PostgresProfile.api._
      def debounceRowExists: Boolean =
        await(db.run(sql"""SELECT 1 FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pid.value}""".as[Int])).nonEmpty
      val deadline = System.nanoTime() + 5.seconds.toNanos
      while (System.nanoTime() < deadline && !debounceRowExists) Thread.sleep(20)
      debounceRowExists shouldBe true
    }
  }

  "owner attribution (HEL-1093 tasks.md 3.6)" should {

    "a dataset write by a NON-OWNING writer schedules an auto-run that, once fired, counts " +
      "against the PIPELINE OWNER's rate limit -- NOT the writer's (mutation-sensitive: if " +
      "attribution were wrong, this negative case would flip to a false positive)" in {
      cleanDb()
      val pipelineOwner = seedUser()
      val writer         = seedUser()
      val writerDsId = seedDataset(writer, Vector(DatasetFieldDeclaration("name", DataFieldType.StringType)))
      val pid = seedPipeline(pipelineOwner, writerDsId)

      // Exhaust the PIPELINE OWNER's own rate-limit budget (limit = 1) via one direct submission
      // as the owner -- unrelated to the write below.
      val tightGuard = PipelineRunGuardConfig(rateLimitPerWindow = 1, rateWindowSeconds = 60, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30)
      // HEL-1374: pin the rate-window clock mid-window so the owner's direct submit and the
      // scheduler-fired auto-run bucket into the SAME 60s window however long this case takes on
      // the wall clock (epoch-aligned buckets: a real clock lets a minute boundary between the two
      // checks hand the owner a fresh bucket, admitting the auto-run -> runCount 2). Only the
      // guard consults it; the scheduler keeps SystemClock.
      val pinnedGuardClock = new FakeClock(Instant.now().truncatedTo(ChronoUnit.MINUTES).plusSeconds(30))
      val runService = newRunService(tightGuard, pinnedGuardClock)
      await(runService.submit(pid, isDry = false, AuthenticatedUser(pipelineOwner))) shouldBe a[Right[_, _]]
      runCount(pid) shouldBe 1

      // The WRITER (whose own budget has never been touched) writes to their own dataset.
      val triggerService = newTriggerService(debounceSeconds = 0L)
      await(triggerService.triggerAutoRun(writerDsId, AuthenticatedUser(writer), Instant.now()))

      val scheduler = newScheduler(runService)
      // If the auto-run were (incorrectly) attributed to the WRITER, it would succeed here
      // (writer's budget is fresh) and runCount would become 2. Attributed correctly to the
      // ALREADY-AT-CAP owner, it is rejected -- runCount stays at 1.
      pollUntil(scheduler, 5.seconds)(runCount(pid) >= 2)
      runCount(pid) shouldBe 1
    }
  }

  "guard-rejection is recorded, not silently dropped (HEL-1093 tasks.md 3.7)" should {

    "a rate-limited auto-run fire does not throw/crash the tick, and no run row is inserted for " +
      "the rejected attempt" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner, Vector(DatasetFieldDeclaration("name", DataFieldType.StringType)))
      val pid   = seedPipeline(owner, dsId)

      val zeroGuard = PipelineRunGuardConfig(rateLimitPerWindow = 0, rateWindowSeconds = 60, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30)
      val runService = newRunService(zeroGuard)
      val triggerService = newTriggerService(debounceSeconds = 0L)
      await(triggerService.triggerAutoRun(dsId, AuthenticatedUser(owner), Instant.now()))

      val scheduler = newScheduler(runService)
      // tick() must complete normally (not fail the returned Future) even though the fire it
      // attempts internally is guard-rejected.
      await(scheduler.tickAndAwaitRuns())

      runCount(pid) shouldBe 0
      // HEL-1504: the claim was handed back (not stuck) and the write re-armed for the guard's
      // Retry-After, not dropped -- guard_retry_count records the one re-attempt.
      import PostgresProfile.api._
      val (claimedAt, retries) = await(db.run(
        sql"""SELECT claimed_at, guard_retry_count FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pid.value}"""
          .as[(Option[Timestamp], Int)].head))
      claimedAt shouldBe None
      retries shouldBe 1
    }
  }

  "write-to-run latency (HEL-1093 tasks.md 3.9, design.md Decision 5; HEL-1341 D1)" should {

    // HEL-1341 D1: the debounce boundary is proven on an injected clock, so no wall-clock window
    // exists for a slow DB round trip to overrun. t0 is a whole second because fire_at is stored
    // at microsecond precision.
    "fires nothing 1ms before the debounce elapses and exactly once when it elapses (FakeClock)" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner, Vector(DatasetFieldDeclaration("name", DataFieldType.StringType)))
      val pid   = seedPipeline(owner, dsId)

      val t0    = Instant.now().truncatedTo(ChronoUnit.SECONDS)
      val clock = new FakeClock(t0)
      val triggerService = newTriggerService(debounceSeconds = 1L)
      val runService = newRunService(PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))
      val scheduler = newScheduler(runService, clock)

      await(triggerService.triggerAutoRun(dsId, AuthenticatedUser(owner), t0))

      clock.set(t0.plusMillis(999))
      await(scheduler.tickAndAwaitRuns())
      runCount(pid) shouldBe 0

      clock.set(t0.plusMillis(1000))
      await(scheduler.tickAndAwaitRuns())
      runCount(pid) shouldBe 1
    }

    "fire a debounced auto-run through the real system clock, creating exactly one run" in {
      cleanDb()
      val owner = seedUser()
      val dsId  = seedDataset(owner, Vector(DatasetFieldDeclaration("name", DataFieldType.StringType)))
      val pid   = seedPipeline(owner, dsId)

      // A short-but-real debounce window (1s) -- the actual configured production default is 5s
      // (DATASET_WRITE_DEBOUNCE_SECONDS); this exercises the SAME mechanism (debounce elapse +
      // next scheduler tick observing it) with the real SystemClock, polling tick() the way
      // PipelineSchedulerActor's real timer would, every 50ms. It is CI's only end-to-end proof
      // that the production clock wiring fires a debounced auto-run, so it stays unconditional --
      // as a state wait (pollUntil with a 10s give-up bound), NOT a wall-clock assertion.
      val triggerService = newTriggerService(debounceSeconds = 1L)
      val runService = newRunService(PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))
      val scheduler = newScheduler(runService)

      val lastWriteAt = Instant.now()
      await(triggerService.triggerAutoRun(dsId, AuthenticatedUser(owner), lastWriteAt))

      val startNanos = System.nanoTime()
      pollUntil(scheduler, 10.seconds)(runCount(pid) >= 1)
      val elapsed = (System.nanoTime() - startNanos).nanos

      runCount(pid) shouldBe 1
      // HEL-1341 D1: the elapsed time is report-only (HELIO_MEASURE=1), never asserted -- it is
      // ~1s minus the trigger's own DB round trip, so a lower bound is a race under contention.
      if (sys.env.get("HELIO_MEASURE").contains("1"))
        println(s"HEL-1093 tasks.md 3.9: observed debounce-to-fire latency (1s configured debounce, " +
          s"fast local polling) = ${elapsed.toMillis}ms. Production worst case with the real " +
          s"defaults is DATASET_WRITE_DEBOUNCE_SECONDS (5s) + up to SCHEDULER_TICK_INTERVAL_SECONDS " +
          s"(30s) ~= 35s from the last write to submission.")
    }
  }
}
