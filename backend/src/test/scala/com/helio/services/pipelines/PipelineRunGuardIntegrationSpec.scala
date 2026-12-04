package com.helio.services.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.testkit.TempDirectorySupport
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
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.util.Success

/** HEL-505 tasks.md 8.1/8.2/8.3 -- END-TO-END coverage of the pipeline-run guard through
 *  `PipelineRunService.submit`, the single choke point every trigger path (manual, hook/external,
 *  scheduled) reaches (design.md Decision 1). Uses a minimal `dataset`-kind source (no REST/SQL
 *  stubbing needed) so every submission actually runs to a real terminal state, exactly like
 *  `PipelineRunRepositoryConcurrencyCapSpec`'s `insertRunIfUnderConcurrencyCap` coverage but through the FULL
 *  service path (rate limit + concurrency cap both wired, `ServiceError.TooManyRequests` mapped
 *  correctly) rather than the repository method directly.
 *
 *  Each owner is FRESH per test (`freshOwner()`), never shared -- see
 *  `PipelineRunRepositoryConcurrencyCapSpec`'s own "concurrent submissions" describe block comment for why a
 *  shared owner across many sequential tests silently accumulates non-terminal `pipeline_runs`
 *  rows that would otherwise corrupt this file's own cap assertions. */
class PipelineRunGuardIntegrationSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "pipeline-run-guard-integration-spec")

  private var embeddedPostgres: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database               = _
  private var ctx: DbContext                         = _
  private var pipelineRepo: PipelineRepository       = _
  private var stepRepo: PipelineStepRepository       = _
  private var dataSourceRepo: DataSourceRepository   = _
  private var pipelineRunRepo: PipelineRunRepository = _
  private var guardRepo: PipelineRunGuardRepository  = _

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

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def freshOwner(): AuthenticatedUser = AuthenticatedUser(UserId(UUID.randomUUID().toString))

  /** Grants `role` on `pipelineId` to `grantee` (HEL-279 sharing model) -- mirrors
   *  `PipelineRunServiceSpec.seedGrantee`'s raw-SQL insert, parameterized by an ALREADY-EXISTING
   *  grantee identity (this file's `freshOwner()`) rather than minting a fresh one inline. */
  private def grantAccess(pipelineId: PipelineId, grantee: UserId, role: String): Unit = {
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
   *  single-root pipeline over it -- mirrors `PipelineRunServiceSpec`'s own `seedDsWithData`/
   *  `seedPipeline(dsId)` pair, parameterized by owner instead of the shared system user. */
  private def seedPipelineFor(owner: UserId): PipelineId = {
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
  private val PinnedInstant: Instant = Instant.parse("2026-01-01T00:30:00Z")
  private object PinnedGuardClock extends Clock {
    override def now(): Instant = PinnedInstant
  }

  private def newService(guardConfig: PipelineRunGuardConfig): PipelineRunService =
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
  private class GatedExecutionBackend(gate: Future[Unit], onAdmitted: () => Unit = () => ()) extends PipelineExecutionBackend {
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

  private def newGatedService(guardConfig: PipelineRunGuardConfig, gate: Future[Unit], onAdmitted: () => Unit = () => ()): PipelineRunService =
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
  private def awaitAllSettled(latch: CountDownLatch): Unit =
    withClue(s"${latch.getCount} of the burst's submissions never settled an admission decision") {
      latch.await(5, TimeUnit.SECONDS) shouldBe true
    }

  private def tooManyRequests(result: Either[ServiceError, _]): ServiceError.TooManyRequests =
    result match {
      case Left(e: ServiceError.TooManyRequests) => e
      case other                                  => fail(s"expected Left(TooManyRequests), got $other")
    }

  /** HEL-1195 (root cause -- see `repro-findings.md`): every test below issues 2-3 sequential,
   *  `await`-blocking `service.submit` calls and expects a LATER one to be rejected by the rate
   *  limiter. `PipelineRunGuardRepository.incrementRateIfUnderLimit`'s window bucketing
   *  (`bucketStart`) is an ABSOLUTE, epoch-aligned fixed window, so with the real clock a real
   *  window boundary falling between two of a test's submissions put the later one in a fresh
   *  bucket and wrongly admitted it. HEL-1471 removes that exposure entirely: `newService` and
   *  `newGatedService` pass `guardClock = PinnedGuardClock` (a fixed mid-window instant), so all
   *  submissions share one bucket whatever the wall clock does. */
  "PipelineRunService pipeline-run guard: rate limit (HEL-505 tasks.md 8.2)" should {

    "rejects the (limit+1)th submission within a window with TooManyRequests + the exact retryAfterSeconds of the pinned window" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 2, rateWindowSeconds = 3600, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      await(service.submit(pid, isDry = false, user)) shouldBe a[Right[_, _]]
      await(service.submit(pid, isDry = false, user)) shouldBe a[Right[_, _]]

      val rejected = await(service.submit(pid, isDry = false, user))
      val err = tooManyRequests(rejected)
      // Exact value (windowStart + w - now = 1800 for a pinned instant 30 min into a 3600s window):
      // also a permanent wiring guard -- it fails on SystemClock ~3599/3600 of the time.
      err.retryAfterSeconds shouldBe 1800L
    }

    "a different owner's rate-limit budget is unaffected by another owner's submissions" in {
      val userA = freshOwner()
      val userB = freshOwner()
      val pidA  = seedPipelineFor(userA.id)
      val pidB  = seedPipelineFor(userB.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 1, rateWindowSeconds = 3600, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      await(service.submit(pidA, isDry = false, userA)) shouldBe a[Right[_, _]]
      tooManyRequests(await(service.submit(pidA, isDry = false, userA)))

      // userB's own budget starts fresh.
      await(service.submit(pidB, isDry = false, userB)) shouldBe a[Right[_, _]]
    }

    "dry runs ARE subject to the rate limit, identically to real runs (design.md Decision 2)" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 1, rateWindowSeconds = 3600, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      await(service.submit(pid, isDry = true, user)) shouldBe a[Right[_, _]]
      tooManyRequests(await(service.submit(pid, isDry = true, user)))
    }

    "a mix of dry and real submissions share ONE rate-limit budget" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 2, rateWindowSeconds = 3600, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      await(service.submit(pid, isDry = true, user)) shouldBe a[Right[_, _]]
      await(service.submit(pid, isDry = false, user)) shouldBe a[Right[_, _]]
      tooManyRequests(await(service.submit(pid, isDry = true, user)))
    }

    // HEL-505 tasks.md 8.3 -- "applies uniformly regardless of trigger source": submit's own
    // `triggerSource` parameter is what HookTriggerService/PipelineSchedulerService pass; exercised
    // directly here (rather than constructing those two collaborator classes) since both reach
    // `executeRun` via the identical `submit` -> `runPipeline` -> `executeRun` path with no
        // trigger-source-specific branching anywhere in the guard itself (design.md Decision 1).
    "a hook-triggered (External) submission is rejected exactly like a manual one" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 1, rateWindowSeconds = 3600, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      await(service.submit(pid, isDry = false, user, triggerSource = TriggerSource.External)) shouldBe a[Right[_, _]]
      tooManyRequests(await(service.submit(pid, isDry = false, user, triggerSource = TriggerSource.External)))
    }

    "a scheduled submission is rejected exactly like a manual one" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 1, rateWindowSeconds = 3600, maxConcurrent = 100, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      await(service.submit(pid, isDry = false, user, triggerSource = TriggerSource.Scheduled)) shouldBe a[Right[_, _]]
      tooManyRequests(await(service.submit(pid, isDry = false, user, triggerSource = TriggerSource.Scheduled)))
    }
  }

  "PipelineRunService pipeline-run guard: concurrency cap (HEL-505 tasks.md 8.1)" should {

    "rejects more than maxConcurrent REAL concurrent submissions with TooManyRequests" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val maxConcurrent = 3
      // Gated execution (see GatedExecutionBackend's doc): keeps every ADMITTED run's row in
      // `queued` for the whole burst, so "completing a run frees a slot" (correct, separately
      // tested below) can never confound this test's admission-count assertion -- root-caused via
      // a forced-small-pool local repro of the CI failure this test previously had (see PR review
      // cycle 2: 4/8, then repro'd 6/20 under a pool of 3; the SAME dataset-source pipeline
      // completing early under contention, not a guard defect).
      val gate = Promise[Unit]()
      val attempts = 8
      // HEL-1184: settlement latch REPLACES the prior DB-poll (`awaitQueuedCount`) coordination --
      // see `awaitAllSettled`'s doc for why the poll could return before every submission's own
      // admission decision had actually settled. `onAdmitted` (wired below) counts down for every
      // ADMITTED submission; a rejected submission's own `submit()` Future counts down itself,
      // via the `andThen` below, the instant it resolves.
      val settled = new CountDownLatch(attempts)
      val service = newGatedService(
        PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = maxConcurrent, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30),
        gate.future,
        onAdmitted = () => settled.countDown()
      )

      val resultsF = Future.sequence(Vector.fill(attempts) {
        service.submit(pid, isDry = false, user).andThen {
          case Success(Left(_: ServiceError.TooManyRequests)) => settled.countDown()
          case _                                               => () // admitted case already counted down by `onAdmitted`
        }
      })
      awaitAllSettled(settled)
      gate.success(())
      val results = await(resultsF)

      // HEL-1195 (design.md Decision 4): a future failure here self-describes the actual
      // admitted/rejected breakdown observed, rather than requiring a human to have watched the
      // run live -- mirrors `awaitAllSettled`'s own `withClue` pattern above.
      val admitted  = results.count(_.isRight)
      val rejections = results.collect { case Left(e: ServiceError.TooManyRequests) => e }
      withClue(s"admitted=$admitted, rejected=${rejections.size}, attempts=$attempts, maxConcurrent=$maxConcurrent -- ") {
        admitted shouldBe maxConcurrent
        rejections should have size (attempts - maxConcurrent)
      }
      rejections.foreach(_.retryAfterSeconds should be > 0L)
    }

    "completing a run frees a slot for a subsequent submission (AC's own integration-test requirement)" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = 1, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      // First submission is awaited to full completion -- reaches a terminal status before this
      // call returns (executeRun's success/failure branch always writes updateRunTerminal before
      // resolving submit's own Future), so the slot is already free by the time the NEXT
      // submission below runs.
      await(service.submit(pid, isDry = false, user)) shouldBe a[Right[_, _]]
      await(service.submit(pid, isDry = false, user)) shouldBe a[Right[_, _]]
    }

    // HEL-505 C7 (design.md Decision 3, Resolution 2) -- a POSITIVE assertion of the documented
    // exclusion, not silence: dry runs proceed to execution even while the owner is already at
    // their REAL-run concurrency cap.
    "dry runs are NOT subject to the concurrency cap even when the owner is already at the real-run cap (C7)" in {
      val user = freshOwner()
      val pid  = seedPipelineFor(user.id)
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = 1, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))

      // Fill the real-run concurrency cap by submitting many REAL runs concurrently -- at least
      // one of them is guaranteed to still be in-flight (non-terminal) at the moment the dry run
      // below is issued, since they all race the SAME advisory lock.
      val realSubmissions = Future.sequence(Vector.fill(5)(service.submit(pid, isDry = false, user)))
      val dryResult = await(service.submit(pid, isDry = true, user))
      dryResult shouldBe a[Right[_, _]]

      await(realSubmissions) // drain, so this test doesn't leak a dangling Future
    }

    // HEL-1492 (inverts HEL-505's "NEVER as a 429" regression guard): an editor's real run is counted against the
    // pipeline OWNER's budget, so it IS rejected 429 when the owner's slot is genuinely held. `submit` resolves only
    // once a run is terminal, so a sequential owner submit never fills a cap -- the slot is held by a run gated
    // in-flight (`queued`) instead.
    "an editor grantee's real run is rejected 429 (Retry-After, no execution) while the OWNER's slot is held by an in-flight run" in {
      val owner   = freshOwner()
      val grantee = freshOwner()
      val pid     = seedPipelineFor(owner.id)
      grantAccess(pid, grantee.id, "editor")
      val cfg      = PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = 1, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30)
      val gate     = Promise[Unit]()
      val admitted = Promise[Unit]()
      val holder   = newGatedService(cfg, gate.future, () => { admitted.trySuccess(()); () }).submit(pid, isDry = false, owner)
      await(admitted.future)

      val editorBackendEntered = new AtomicBoolean(false)
      val editorService = newGatedService(cfg, Future.unit, () => editorBackendEntered.set(true))
      val rejected = tooManyRequests(await(editorService.submit(pid, isDry = false, grantee)))
      rejected.retryAfterSeconds shouldBe 15L
      editorBackendEntered.get shouldBe false

      gate.success(())
      await(holder) shouldBe a[Right[_, _]]
    }

    "an editor grantee's real run is admitted (and recorded) once the OWNER's slot is free again" in {
      val owner   = freshOwner()
      val grantee = freshOwner()
      val pid     = seedPipelineFor(owner.id)
      grantAccess(pid, grantee.id, "editor")
      val service = newService(PipelineRunGuardConfig(rateLimitPerWindow = 100, rateWindowSeconds = 60, maxConcurrent = 1, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 30))
      await(service.submit(pid, isDry = false, owner)) shouldBe a[Right[_, _]]
      await(service.submit(pid, isDry = false, grantee)) shouldBe a[Right[_, _]]
      await(pipelineRunRepo.listByPipelineInternal(pid)).map(_.status) shouldBe Vector("succeeded", "succeeded")
    }
  }
}
