package com.helio.services.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.services.ServiceError
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.domain.engine.{NodeKey, PipelineExecutionBackend, PipelineExecutionOutcome, SourceReadStats}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[PipelineRunGuardIntegrationSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineRunGuardIntegrationSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global
  protected implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "pipeline-run-guard-integration-spec")

  protected var embeddedPostgres: EmbeddedPostgres     = _
  protected var db: JdbcBackend.Database               = _
  protected var ctx: DbContext                         = _
  protected var pipelineRepo: PipelineRepository       = _
  protected var stepRepo: PipelineStepRepository       = _
  protected var dataSourceRepo: DataSourceRepository   = _
  protected var pipelineRunRepo: PipelineRunRepository = _
  protected var guardRepo: PipelineRunGuardRepository  = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db              = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx             = new DbContext(db, db)
    dataSourceRepo  = new DataSourceRepository(ctx)
    stepRepo        = new PipelineStepRepository(ctx)
    pipelineRepo    = new PipelineRepository(ctx, dataSourceRepo)
    pipelineRunRepo = new PipelineRunRepository(ctx)
    guardRepo       = new PipelineRunGuardRepository(ctx)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def freshOwner(): AuthenticatedUser = AuthenticatedUser(UserId(UUID.randomUUID().toString))

  /** Grants `role` on `pipelineId` to `grantee` (HEL-279 sharing model) -- mirrors
   *  `PipelineRunServiceSeedSupport.seedGrantee`'s raw-SQL insert, parameterized by an ALREADY-EXISTING
   *  grantee identity (this file's `freshOwner()`) rather than minting a fresh one inline. */
  protected def grantAccess(pipelineId: PipelineId, grantee: UserId, role: String): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${grantee.value}::uuid, ${s"${grantee.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('pipeline', ${pipelineId.value}, ${grantee.value}::uuid, $role, now())"""
    )))
  }

  /** Seeds a minimal, always-succeeding `dataset`-kind source (one row) for `owner`, then a
   *  single-root pipeline over it -- mirrors `PipelineRunServiceSeedSupport`'s own `seedDsWithData`/
   *  `seedPipeline(dsId)` pair, parameterized by owner instead of the shared system user. */
  protected def seedPipelineFor(owner: UserId): PipelineId = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"name","type":"string"}],"rows":[["alice"]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${owner.value}::uuid, ${s"${owner.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds', 'dataset', '{}', ${owner.value}::uuid, now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig),
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${owner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  /** HEL-1471: pins the rate-window clock (`PipelineRunService.guardClock`, the HEL-1374/1439
   *  pattern) to a fixed mid-window instant -- 30 minutes into an hour -- so every submission in a
   *  test lands in ONE epoch-aligned bucket regardless of the real wall clock. A literal is safe
   *  here only because this spec never runs `cleanupOldWindows` (which uses real `Instant.now()`).
   *  Fresh owners per test (`freshOwner()`) mean rate rows never collide across tests. */
  protected val PinnedInstant: Instant = Instant.parse("2026-01-01T00:30:00Z")
  protected object PinnedGuardClock extends Clock {
    override def now(): Instant = PinnedInstant
  }

  protected def newService(guardConfig: PipelineRunGuardConfig): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")),
      pipelineRunGuardRepo = guardRepo,
      guardConfig = guardConfig,
      guardClock = PinnedGuardClock,
      outputRepo = new OutputRepository(ctx)
    )

  /** A `PipelineExecutionBackend` whose `execute` blocks on `gate` before returning an empty
   *  successful outcome -- root cause (systematic-debugging.md): with the REAL engine, a
   *  `dataset`-source pipeline (no steps) executes and reaches a terminal `updateRunTerminal`
   *  write fast enough that, under connection-pool contention (reproduced locally by forcing the
   *  pool down to `Some(3)`; the reported CI failure is the same effect under CI's own real
   *  contention -- MISTAKES.md "gates all run on one machine"), an EARLIER admitted submission in
   *  a "concurrent burst" test can complete and free its slot BEFORE every later submission in the
   *  SAME burst has even reached its OWN concurrency-cap check -- legitimately (and correctly,
   *  per the concurrency cap's own "completing a run frees a slot" contract, exercised by the
   *  sibling test below) admitting MORE than `maxConcurrent` successes across the whole burst. That
   *  is a property of "at most N NON-TERMINAL runs at any instant", not "of N simultaneously-
   *  launched submissions, at most N will ever succeed" -- this test's own prior assertion
   *  conflated the two. Gating `execute` keeps every ADMITTED run's row in `queued` (non-terminal)
   *  for the whole burst, so the admission decisions the guard actually makes are the only ones
   *  under test -- proven correct, deterministically, by `PipelineRunRepositoryConcurrencyCapSpec`'s own
   *  `insertRunIfUnderConcurrencyCap` concurrent-race test, which never completes a run at all. */
  /** HEL-1184: `onAdmitted` fires the instant `execute()` is entered, strictly BEFORE blocking on
   *  `gate` -- `PipelineRunExecutor.executeRun`'s concurrency-cap decision (the guard insert) has
   *  already committed by this point (it fully resolves before `backend.execute()` is ever
   *  called), so this is a faithful "this submission's admission decision has settled: Admitted"
   *  signal. Defaults to a no-op so existing callers are unaffected. */
  protected class GatedExecutionBackend(gate: Future[Unit], onAdmitted: () => Unit = () => ()) extends PipelineExecutionBackend {
    override def execute(
        pipeline: Pipeline,
        roots: Vector[(String, DataSource)],
        steps: Vector[PipelineStep],
        dataSourceRepo: DataSourceRepository,
        assertionSink: AssertionSink,
        truncationSink: TruncationSink,
        retain: Set[NodeKey],
        onNodeProgress: (NodeKey, Long) => Unit = (_, _) => (),
        writeBackSink: WriteBackSink = new WriteBackSink,
        ownerUserId: Option[String] = None
    )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] = {
      onAdmitted()
      gate.map(_ => PipelineExecutionOutcome(Seq.empty, Map.empty, 0L, SourceReadStats(truncated = false, availableRowCount = None)))
    }
  }

  protected def newGatedService(guardConfig: PipelineRunGuardConfig, gate: Future[Unit], onAdmitted: () => Unit = () => ()): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")),
      pipelineRunGuardRepo = guardRepo,
      guardConfig = guardConfig,
      guardClock = PinnedGuardClock,
      executionBackend = new GatedExecutionBackend(gate, onAdmitted),
      outputRepo = new OutputRepository(ctx)
    )

  /** HEL-1184 (root cause -- see `PipelineRunGuardIntegrationSpec` H1 investigation in
   *  files-modified.md/commit body): the coordination this REPLACES (a DB poll for "exactly
   *  `expected` `queued` rows exist") could return once merely `maxConcurrent` rows were visible,
   *  which does NOT prove every one of the `attempts` submissions in the burst has independently
   *  reached its OWN terminal admission decision -- a still-in-flight straggler (still waiting on
   *  the advisory lock, e.g. under connection-pool contention) could settle its own decision AFTER
   *  the gate is released, by which point an already-admitted run's completion may have freed a
   *  slot, letting the straggler be legitimately (and separately-correctly) admitted too --
   *  over-admitting across the whole burst. This blocks until every one of `attempts` submissions
   *  has independently signalled its own settlement (admitted-and-entered-execute, or rejected),
   *  never inferring settlement from a row count. */
  protected def awaitAllSettled(latch: CountDownLatch): Unit =
    withClue(s"${latch.getCount} of the burst's submissions never settled an admission decision") {
      latch.await(5, TimeUnit.SECONDS) shouldBe true
    }

  protected def tooManyRequests(result: Either[ServiceError, _]): ServiceError.TooManyRequests =
    result match {
      case Left(e: ServiceError.TooManyRequests) => e
      case other                                  => fail(s"expected Left(TooManyRequests), got $other")
    }

}
