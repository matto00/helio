package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PutPipelineScheduleRequest
import com.helio.domain.connectors.{OAuthTokenMessages, TwitchMessages}
import com.helio.domain.engine._
import com.helio.domain.model._
import com.helio.domain.steps._
import com.helio.infrastructure.persistence.pipelines.{LiveLimitRow, OutputRepository, PipelineScheduleRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.{LiveScheduleSeeds, LiveScheduleServices}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** HEL-2258 D6/D8: a live schedule that breaks a rule is set to one minute with a notice -- through the real tick, claim
 *  and run path on a real database. The tick has no live scheduler here, so it claims due live schedules itself. */
class LiveScheduleSlowSpec extends AnyWordSpec with Matchers with FireTimeRunConfigGateSupport {

  private def seeds = new LiveScheduleSeeds(db)

  /** Runs the real engine to the end, then applies `andThen`: what happens after the sources were read. */
  private class AfterRead(andThen: PipelineExecutionOutcome => Future[PipelineExecutionOutcome]) extends PipelineExecutionBackend {
    private val real = new InProcessExecutionBackend(new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))), pipelineStepRepo)
    override def execute(
        pipeline: Pipeline, roots: Vector[(String, DataSource)], steps: Vector[PipelineStep], sources: DataSourceRepository,
        assertionSink: AssertionSink, truncationSink: TruncationSink, retain: Set[NodeKey], onNodeProgress: (NodeKey, Long) => Unit,
        writeBackSink: WriteBackSink, ownerUserId: Option[String]
    )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] =
      real.execute(pipeline, roots, steps, sources, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink, ownerUserId)
        .flatMap(andThen)
  }

  /** A run that fails after reading. */
  private final class FailingBackend(failure: Throwable) extends AfterRead(_ => Future.failed(failure))

  private def runService(backend: PipelineExecutionBackend = null): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null,
      new LocalFileSystem(Paths.get("/")), auditService = auditService, pipelineRunGuardRepo = guardRepo,
      guardConfig = bigGuard, outputRepo = new OutputRepository(ctx), executionBackend = backend
    )

  private def scheduler(clock: FakeClock, backend: PipelineExecutionBackend = null): PipelineSchedulerService =
    new PipelineSchedulerService(scheduleRepo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService(backend), clock)

  /** A schedule as it could be stored before this change, or left behind by one: written without any check. */
  private def stored(pid: PipelineId, owner: AuthenticatedUser, expression: String, created: Instant = t0): PipelineId = {
    await(scheduleRepo.upsert(PipelineSchedule(PipelineScheduleId(UUID.randomUUID().toString), pid, ScheduleKind.Interval,
      expression, enabled = true, "UTC", Some(t0), None, created, created), owner))
    pid
  }

  private def live(owner: AuthenticatedUser, rows: Int = 1): PipelineId =
    stored(seeds.pipeline(owner, seeds.dataset(owner, rows)), owner, "5s")

  private def schedule(pid: PipelineId): PipelineSchedule = await(scheduleRepo.findByPipelineIdInternal(pid)).get

  private def runsOf(pid: PipelineId): Vector[String] = await(pipelineRunRepo.listByPipelineInternal(pid)).map(_.triggerSource)

  private def slowEntries(pid: PipelineId): Int = {
    Thread.sleep(200) // the audit write is not awaited
    await(db.run(sql"SELECT count(*) FROM audit_events WHERE action = 'pipeline.schedule.slow' AND resource_id = ${pid.value}".as[Int].head))
  }

  private def tick(s: PipelineSchedulerService): Unit = await(s.tickAndAwaitRuns())

  private def slowed(pid: PipelineId, from: String, reason: String): Unit = {
    val s = schedule(pid)
    (s.expression, s.slowedFrom) shouldBe (("1m", Some(from)))
    s.slowedReason.getOrElse("") should include(reason)
    ()
  }

  "A stored schedule over a limit" should {

    "be set to 1 minute with a notice, then run once a minute" in {
      cleanDb()
      val tooFast = seeds.owner("owner")
      val oneSecond = stored(seeds.pipeline(tooFast, seeds.dataset(tooFast, 1)), tooFast, "1s")
      val free = seeds.owner("free")
      val tenSeconds = stored(seeds.pipeline(free, seeds.dataset(free, 1)), free, "10s")
      val beta = seeds.owner("beta")
      val four = Vector.tabulate(4)(i => stored(seeds.pipeline(beta, seeds.dataset(beta, 1)), beta, "10s", t0.plusSeconds(i.toLong)))
      val clock = new FakeClock(t0)
      val s = scheduler(clock)

      tick(s)

      slowed(oneSecond, "1s", "faster than the fastest allowed interval of 5 seconds")
      slowed(tenSeconds, "10s", "does not include live schedules")
      slowed(four(3), "10s", "allows 3 live schedules")
      four.take(3).foreach(pid => schedule(pid).expression shouldBe "10s")
      val set = Vector(oneSecond, tenSeconds, four(3))
      set.foreach(pid => (runsOf(pid), schedule(pid).nextRunAt) shouldBe ((Vector.empty, Some(t0.plusSeconds(60)))))

      clock.set(t0.plusSeconds(60)); tick(s)
      set.foreach(pid => runsOf(pid) shouldBe Vector("scheduled"))
      clock.set(t0.plusSeconds(90)); tick(s)
      set.foreach(pid => runsOf(pid) should have size 1)
      clock.set(t0.plusSeconds(120)); tick(s)
      set.foreach(pid => runsOf(pid) should have size 2)
      set.foreach(pid => slowEntries(pid) shouldBe 1)
    }

    "be slowed before the live scheduler is told of the live schedules" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val tooFast = stored(seeds.pipeline(owner, seeds.dataset(owner, 1)), owner, "1s")
      val allowed = live(owner)
      var told = Vector.empty[Vector[PipelineId]]
      val sink: LiveScheduleSink = seen => told :+= seen.map(_.schedule.pipelineId)
      val withSink = new PipelineSchedulerService(
        scheduleRepo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService(), new FakeClock(t0), liveSchedules = sink
      )

      tick(withSink)

      told shouldBe Vector(Vector(allowed))
      slowed(tooFast, "1s", "faster than the fastest allowed interval")
    }

    "be slowed when the owner's tier drops" in {
      cleanDb()
      val owner = seeds.owner("beta")
      val three = Vector.fill(3)(live(owner))
      await(db.run(sqlu"UPDATE users SET tier = 'free' WHERE id = ${owner.id.value}::uuid"))

      tick(scheduler(new FakeClock(t0)))

      three.foreach(slowed(_, "5s", "does not include live schedules"))
    }
  }

  "A claimed live schedule that breaks a rule" should {

    /** Ticks once and asserts that nothing was read, run or recorded, and the budget was not touched. */
    def refusedBeforeRunning(pid: PipelineId, owner: AuthenticatedUser, reason: String): Unit = {
      tick(scheduler(new FakeClock(t0)))
      slowed(pid, "5s", reason)
      runsOf(pid) shouldBe empty
      await(db.run(sql"SELECT coalesce(sum(request_count), 0) FROM pipeline_run_rate_window WHERE user_id = ${owner.id.value}::uuid".as[Int].head)) shouldBe 0
      ()
    }

    def step(pid: PipelineId, kind: String, config: Any): Unit = {
      val _ = await(pipelineStepRepo.insertInternal(pid, kind, config, enabled = true, parentStepId = None, explicitRootId = None))
    }

    "be slowed for an AI step, a misconfigured one included" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = live(owner)
      // An empty instruction: the config gate would record a failed run without reaching the executor.
      step(pid, "analyzewithai", AnalyzeWithAiConfig("name", "", Vector.empty))

      refusedBeforeRunning(pid, owner, "analyzewithai")
    }

    "be slowed for a billed source, as a root or read by a step" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val asRoot = stored(seeds.pipeline(owner, seeds.source(owner, "s3")), owner, "5s")
      val asInput = live(owner)
      step(asInput, "union", UnionConfig(SecondaryInput.Source(seeds.source(owner, "bigquery")), "all"))

      refusedBeforeRunning(asRoot, owner, "'s3' source")
      slowed(asInput, "5s", "'bigquery' source")
    }

    "be slowed for more than 1,000 rows without a run" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = live(owner)
      seeds.setMaxRows(pid, 5000)

      refusedBeforeRunning(pid, owner, "5000 rows")
    }
  }

  "A live run over 1,000 rows" should {

    /** Known as small when claimed, then reads 1,500 rows. */
    def grown(owner: AuthenticatedUser): PipelineId = {
      val pid = live(owner, rows = 1500)
      seeds.setMaxRows(pid, 10)
      pid
    }

    def slowedAfterOneRun(pid: PipelineId): Unit = {
      slowed(pid, "5s", "1500 rows")
      runsOf(pid) shouldBe Vector("live")
      seeds.maxRows(pid) shouldBe Some(1500L)
      ()
    }

    "slow its schedule when it succeeds" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = grown(owner)
      tick(scheduler(new FakeClock(t0)))
      slowedAfterOneRun(pid)
    }

    "slow it when it fails after reading" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = grown(owner)
      tick(scheduler(new FakeClock(t0), new FailingBackend(new IllegalStateException("boom"))))
      slowedAfterOneRun(pid)
    }

    "slow it when it is blocked by a rule" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = grown(owner)
      val rule  = AssertRule("notNull", Some("missing"), JsObject.empty, "error")
      val _     = await(pipelineStepRepo.insertInternal(pid, "assert", AssertConfig(Vector(rule)), enabled = true, parentStepId = None, explicitRootId = None))
      tick(scheduler(new FakeClock(t0)))
      slowedAfterOneRun(pid)
    }

    "refuse a new live schedule until a smaller run has succeeded" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val source = seeds.dataset(owner, 1500)
      val pid = stored(seeds.pipeline(owner, source), owner, "5s")
      seeds.setMaxRows(pid, 10)
      tick(scheduler(new FakeClock(t0)))
      val schedules = LiveScheduleServices(ctx, scheduleRepo, pipelineRepo)
      def save() = await(schedules.put(pid, PutPipelineScheduleRequest("interval", "5s", None, "UTC"), owner))
      def manualRun(backend: PipelineExecutionBackend = null) = await(runService(backend).submit(pid, isDry = false, owner))

      save().left.map(_.message).left.getOrElse("") should include("1500 rows")
      // A failure that read little does not lower the figure.
      seeds.setRows(source, 20)
      manualRun(new FailingBackend(new IllegalStateException("boom")))
      seeds.maxRows(pid) shouldBe Some(1500L)
      save().isLeft shouldBe true

      manualRun().isRight shouldBe true
      seeds.maxRows(pid) shouldBe Some(20L)
      save().map(s => (s.expression, s.slowedFrom, s.slowedReason)) shouldBe Right(("5s", None, None))
    }
  }

  "A refused source read" should {

    def liveRunFailingWith(message: String): PipelineId = {
      val owner = seeds.owner("owner")
      val pid   = live(owner)
      // As a joined source fails: inside a step, with the refusal on the cause chain.
      val refusal = new SourceReadLimitException(SourceReadLimits.forSource("orders", message))
      tick(scheduler(new FakeClock(t0), new FailingBackend(StepExecutionException.from("s1", "join", refusal))))
      runsOf(pid) shouldBe Vector("live")
      pid
    }

    "slow the schedule when it was refused for its size, without naming a row count" in {
      cleanDb()
      val pid = liveRunFailingWith(SourceReadLimits.TooManyValuesMessage)

      slowed(pid, "5s", "too large to read")
      schedule(pid).slowedReason.getOrElse("") should not include "rows"
      seeds.maxRows(pid) shouldBe Some(LiveScheduleRules.SourceTooLarge)
    }

    "leave the schedule alone when the refusal is not about size" in {
      cleanDb()
      Vector(OAuthTokenMessages.SignInLost, TwitchMessages.Reconnect, TwitchMessages.Off).foreach { message =>
        val pid = liveRunFailingWith(message)
        withClue(message) {
          schedule(pid).expression shouldBe "5s"
          seeds.maxRows(pid) shouldBe None
        }
      }
    }
  }

  "An owner's save landing between the verdict and the slow-down" should {

    /** The owner sets `10s` on `pid`: allowed, and a different interval from the one being judged. */
    def ownerSaves(pid: PipelineId, owner: AuthenticatedUser): Future[Unit] =
      scheduleRepo.upsert(PipelineSchedule(PipelineScheduleId(UUID.randomUUID().toString), pid, ScheduleKind.Interval,
        "10s", enabled = true, "UTC", Some(t0.plusSeconds(10)), None, t0, t0), owner).map(_ => ())

    def tickWith(repo: PipelineScheduleRepository, backend: PipelineExecutionBackend = null): Unit =
      tick(new PipelineSchedulerService(repo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService(backend), new FakeClock(t0)))

    def kept(pid: PipelineId): Unit = {
      val s = schedule(pid)
      (s.expression, s.slowedFrom, s.slowedReason) shouldBe (("10s", None, None))
      slowEntries(pid) shouldBe 0
      ()
    }

    "keep what was saved, against the tick's limit pass" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = stored(seeds.pipeline(owner, seeds.dataset(owner, 1)), owner, "1s")

      tickWith(new PipelineScheduleRepository(ctx) {
        override def listLiveLimitRowsInternal(minIntervalSeconds: Long): Future[Vector[LiveLimitRow]] =
          super.listLiveLimitRowsInternal(minIntervalSeconds).flatMap(rows => ownerSaves(pid, owner).map(_ => rows))
      })

      kept(pid)
    }

    "keep what was saved, against the check before a claimed run" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = live(owner)
      seeds.setMaxRows(pid, 5000)

      tickWith(new PipelineScheduleRepository(ctx) {
        override def claimDue(id: PipelineScheduleId, expectedNextRunAt: Instant, now: Instant, next: Option[Instant],
            idleNext: Option[Instant], idleAfterSeconds: Long): Future[Option[Option[Instant]]] =
          super.claimDue(id, expectedNextRunAt, now, next, idleNext, idleAfterSeconds)
            .flatMap(claimed => ownerSaves(pid, owner).map(_ => claimed))
      })

      kept(pid)
    }

    "keep what was saved, against the row check after a run" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = live(owner, rows = 1500)
      seeds.setMaxRows(pid, 10)

      tickWith(scheduleRepo, new AfterRead(outcome => ownerSaves(pid, owner).map(_ => outcome)))

      runsOf(pid) shouldBe Vector("live")
      kept(pid)
    }
  }

  "A pipeline that has not run since this change" should {

    "be judged by its newest succeeded run, even after a failed one" in {
      cleanDb()
      val owner = seeds.owner("owner")
      val pid   = seeds.pipeline(owner, seeds.dataset(owner, 1))
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count)
               VALUES (${UUID.randomUUID().toString}, ${pid.value}, 'succeeded', now() - interval '1 hour', now() - interval '1 hour', 50000)""",
        sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at)
               VALUES (${UUID.randomUUID().toString}, ${pid.value}, 'failed', now(), now())"""
      )))

      val result = await(LiveScheduleServices(ctx, scheduleRepo, pipelineRepo).put(pid, PutPipelineScheduleRequest("interval", "5s", None, "UTC"), owner))

      result.left.map(_.message).left.getOrElse("") should include("50000 rows")
    }
  }
}
