package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.domain.steps.ComputeConfig
import com.helio.infrastructure.persistence.pipelines._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** HEL-1384 -- the run-config gate is evaluated at FIRE time on both scheduler paths.
 *
 *  Gap 1 (debounced auto-run, config + cost verdict flipped after the write), gap 2 (scheduled cron
 *  runs not config-gated at all), gap 3 (a pending debounce row survives a later denial).
 *
 *  Red-first (assertion failures on unmodified main): the "gap" tests below, and the two
 *  undecodable-step-config tests (HEL-1429: re-run against 1bf11f55, the parent of HEL-1384's merge,
 *  both fail on `submitAttempted(s) shouldBe false`, not on a compile or uncaught-exception error).
 *  GUARDS (green on main by design; each is shown failing against a deliberate mutation in the
 *  delivery evidence): the "negative controls" group, the 2.4a failed-run-recording test, and the
 *  run-history cap test's prune assertion.
 *
 *  Literals (not symbols) are used for the skip prefix and log wording so the spec compiles and
 *  fails on assertions against main. */
class FireTimeRunConfigGateSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with FireTimeRunConfigGateSupport {


  "a scheduled fire of a pipeline with a misconfigured enabled step (gap 2)" should {

    "record a failed never-attempted run: no HEL-505 budget, no submit audit, scheduled trigger, schedule advances" in {
      cleanDb()
      val s = seedScenario()
      val step = seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      seedDueSchedule(s, t0.minusSeconds(60))
      setStepEnabled(step, enabled = true) // "turning a step on is not re-checked"
      val scheduler = newScheduler(newRunService(), clock)

      await(scheduler.tickAndAwaitRuns())

      // Red on main: the submit increments the owner's rate window and writes a submit audit event.
      rateWindowCount(s) shouldBe 0
      submitAuditCount(s) shouldBe 0
      val rs = runs(s)
      rs should have size 1
      // Red on main: the engine's StepExecutionException text, not the gate's fixed prefix.
      rs.head.errorLog.getOrElse("") should startWith(SkipPrefix)
      // Regression checks, green on both branches.
      rs.head.status shouldBe "failed"
      rs.head.triggerSource shouldBe "scheduled"
      await(pipelineRepo.findByIdInternal(s.pid)).get.lastRunStatus shouldBe Some("failed")
      nextRunAt(s) shouldBe Some(t0.plus(30, ChronoUnit.MINUTES))
    }

    "prune runs older than 24h on every scheduled skip, and keep every fire of the last day (1.1a; HEL-1578 keep-24h; guard for the prune call)" in {
      import PostgresProfile.api._
      cleanDb()
      val s = seedScenario()
      // More than 10 real runs started 3 days ago: only a prune (pruneOldRuns = true) can remove them, because the
      // 12 fires below all start inside the 24h window and are spared by it.
      (1 to 14).foreach { i =>
        await(db.run(
          sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count)
                 VALUES (${UUID.randomUUID().toString}, ${s.pid.value}, 'succeeded', now() - interval '3 days' + ${i} * interval '1 minute',
                         now() - interval '3 days' + ${i} * interval '1 minute', 1)"""
        ))
      }
      runs(s).size shouldBe 14
      val step = seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      seedDueSchedule(s, t0.minusSeconds(60))
      setStepEnabled(step, enabled = true)
      val scheduler = newScheduler(newRunService(), clock)

      (1 to 12).foreach { i =>
        clock.set(t0.plus(31L * i, ChronoUnit.MINUTES))
        await(scheduler.tickAndAwaitRuns())
        Thread.sleep(5)
      }

      val rs     = runs(s)
      val cutoff = Instant.now().minusSeconds(24L * 3600L)
      // Every old run is gone (the 10 newest overall are the fires themselves) ...
      rs.count(_.startedAt.isBefore(cutoff)) shouldBe 0
      // ... and all 12 fires of the last day survive, the newest being the recorded skip.
      rs.size shouldBe 12
      rs.maxBy(_.startedAt).errorLog.getOrElse("") should startWith(SkipPrefix)
    }
  }

  "a debounced auto-run fire" should {

    "skip, log and release the claim when a step is made misconfigured after the allowed write (gap 1, config)" in {
      cleanDb()
      val s = seedScenario()
      val step = seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      await(newTrigger().triggerAutoRun(s.dsId, s.user, t0)) // allowed: the bad step is disabled
      debounceRowExists(s) shouldBe true
      setStepEnabled(step, enabled = true)
      clock.set(t0.plusSeconds(2))
      val scheduler = newScheduler(newRunService(), clock)

      val (_, logs) = captureSchedulerLog(await(scheduler.tickAndAwaitRuns()))

      runs(s) shouldBe empty
      debounceRowExists(s) shouldBe false
      logs.exists(l => l.contains(s.pid.value) && l.contains("step-config-invalid")) shouldBe true
    }

    "skip, log and release the claim when the cost verdict flips to denied before fire, with no dataset write (gap 1, cost)" in {
      cleanDb()
      val s = seedScenario()
      // Flip mechanism: a disabled analyzewithai step is ENABLED directly in the DB after the allowed
      // write -- PipelineCostEstimator then denies the pipeline with `ai-step` (no write re-evaluates).
      val ai = seedAiStep(s, enabled = false)
      val clock = new FakeClock(t0)
      await(newTrigger().triggerAutoRun(s.dsId, s.user, t0))
      debounceRowExists(s) shouldBe true
      setStepEnabled(ai, enabled = true)
      clock.set(t0.plusSeconds(2))
      val scheduler = newScheduler(newRunService(), clock)

      val (_, logs) = captureSchedulerLog(await(scheduler.tickAndAwaitRuns()))

      runs(s) shouldBe empty
      debounceRowExists(s) shouldBe false
      logs.exists(l => l.contains(s.pid.value) && l.contains("ai-step")) shouldBe true
    }

    "not fire a row left pending by an allowed write once a second write is denied at write time (gap 3)" in {
      cleanDb()
      val s = seedScenario()
      val step = seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      val trigger = newTrigger()
      await(trigger.triggerAutoRun(s.dsId, s.user, t0))
      debounceRowExists(s) shouldBe true
      setStepEnabled(step, enabled = true)
      val second = await(trigger.triggerAutoRun(s.dsId, s.user, t0.plusMillis(500)))
      second.exists(_.isInstanceOf[EvaluatedPipeline.Denied]) shouldBe true // denied at write time
      debounceRowExists(s) shouldBe true // a write-time denial leaves the pending row in place
      clock.set(t0.plusSeconds(2))
      val scheduler = newScheduler(newRunService(), clock)

      await(scheduler.tickAndAwaitRuns())

      runs(s) shouldBe empty
      debounceRowExists(s) shouldBe false
    }
  }

  "fire-time evaluation error: undecodable step config (red-first)" should {

    "never submit, advance the schedule and not re-attempt, for an undecodable step config" in {
      cleanDb()
      val s = seedScenario()
      val step = seedMisconfiguredStep(s, enabled = true)
      corruptStepConfig(step)
      val clock = new FakeClock(t0)
      seedDueSchedule(s, t0.minusSeconds(60))
      val scheduler = newScheduler(newRunService(), clock)

      await(scheduler.tickAndAwaitRuns())
      submitAttempted(s) shouldBe false // never submitted
      val advanced = nextRunAt(s)
      advanced shouldBe Some(t0.plus(30, ChronoUnit.MINUTES))

      clock.set(t0.plusSeconds(60))
      await(scheduler.tickAndAwaitRuns())
      submitAttempted(s) shouldBe false
      nextRunAt(s) shouldBe advanced // not retried every tick
    }

    "never submit and release the claim for an undecodable step config on the auto-run path" in {
      cleanDb()
      val s = seedScenario()
      val step = seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      await(newTrigger().triggerAutoRun(s.dsId, s.user, t0))
      setStepEnabled(step, enabled = true)
      corruptStepConfig(step)
      clock.set(t0.plusSeconds(2))
      val scheduler = newScheduler(newRunService(), clock)

      await(scheduler.tickAndAwaitRuns())
      submitAttempted(s) shouldBe false
      debounceRowExists(s) shouldBe false // claim released, not stuck
      await(scheduler.tickAndAwaitRuns())
      submitAttempted(s) shouldBe false
    }
  }

  "negative controls (GUARD)" should {

    "not gate a schedule or an auto-run on a schema-derived-only analyze error (HEL-1280 class)" in {
      cleanDb()
      val s = seedScenario()
      // Config is complete; the expression references a column absent from the stored schema, which
      // only analyze's schema-derived pass flags.
      await(pipelineStepRepo.insertInternal(s.pid, "compute", ComputeConfig("c", "$missing_col + 1", Some("string")), enabled = true, parentStepId = None, explicitRootId = None))
      val clock = new FakeClock(t0)
      seedDueSchedule(s, t0.minusSeconds(60))
      val scheduler = newScheduler(newRunService(), clock)
      await(scheduler.tickAndAwaitRuns())
      rateWindowCount(s) shouldBe 1 // submitted
      runs(s).head.errorLog.getOrElse("") should not startWith SkipPrefix

      await(newTrigger().triggerAutoRun(s.dsId, s.user, t0))
      clock.set(t0.plusSeconds(2))
      await(scheduler.tickAndAwaitRuns())
      rateWindowCount(s) shouldBe 2 // the auto-run submitted too
    }

    "not gate on a disabled misconfigured step; a valid pipeline still fires on both paths" in {
      cleanDb()
      val s = seedScenario()
      seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      seedDueSchedule(s, t0.minusSeconds(60))
      val scheduler = newScheduler(newRunService(), clock)
      await(scheduler.tickAndAwaitRuns())
      runs(s).map(_.status) shouldBe Vector("succeeded")

      await(newTrigger().triggerAutoRun(s.dsId, s.user, t0))
      clock.set(t0.plusSeconds(2))
      await(scheduler.tickAndAwaitRuns())
      runs(s).map(_.triggerSource).sorted shouldBe Vector("auto-run", "scheduled")
      runs(s).map(_.status).distinct shouldBe Vector("succeeded")
    }
  }

  "fire-time evaluation error (GUARD)" should {

    "still advance the schedule when recording the failed run itself fails (2.4a)" in {
      cleanDb()
      val s = seedScenario()
      val step = seedMisconfiguredStep(s, enabled = false)
      val clock = new FakeClock(t0)
      seedDueSchedule(s, t0.minusSeconds(60))
      setStepEnabled(step, enabled = true)
      val failingRepo = new PipelineRunRepository(ctx) {
        override def updateRunTerminal(
            runId: PipelineRunId, status: String, completedAt: Instant, rowCount: Option[Int],
            errorLog: Option[String], user: AuthenticatedUser, truncatedReadsJson: Option[String], stepRowCountsJson: Option[String]
        ): Future[Boolean] = Future.failed(new RuntimeException("boom: updateRunTerminal"))
      }
      val scheduler = newScheduler(newRunService(failingRepo), clock)

      await(scheduler.tickAndAwaitRuns())

      nextRunAt(s) shouldBe Some(t0.plus(30, ChronoUnit.MINUTES))
      clock.set(t0.plusSeconds(60))
      await(scheduler.tickAndAwaitRuns())
      nextRunAt(s) shouldBe Some(t0.plus(30, ChronoUnit.MINUTES)) // not re-fired
    }
  }
}
