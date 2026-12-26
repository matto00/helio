package com.helio.services.pipelines

import com.helio.api.routes.pipelines.PipelineRunRegistry
import com.helio.domain.model.{AuditSource, AuthenticatedUser, PipelineId, PipelineSchedule}
import com.helio.domain.util.{Clock, CronSchedule}
import com.helio.services.auth.LoginThrottle
import com.helio.services.insights.InsightTickPass
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.services.sources.StoredObjectDeletionService
import com.helio.services.telemetry.ProductEventRollupService
import org.slf4j.LoggerFactory

import java.time.Instant
import scala.collection.mutable
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

/** HEL-415 — scans due `pipeline_schedules` on every tick and fires runs
 *  through the existing [[PipelineRunService.submit]] path, as the pipeline
 *  owner. Owns the restart-safe catch-up policy and the overlap guard
 *  (design.md Decision 2/3); [[com.helio.app.PipelineSchedulerActor]] is a
 *  thin timer wrapper around [[tick]] with no business logic of its own.
 *
 *  HEL-1093 (design.md Decision 3): this same tick also claims and fires due dataset-write
 *  auto-run debounce rows -- no dedicated second timer. See [[PipelineAutoRunDebounceFirer]]. */
final class PipelineSchedulerService(
    scheduleRepo: PipelineScheduleRepository,
    pipelineRepo: PipelineRepository,
    // HEL-1384 (design.md D6): REQUIRED -- the scheduled fire-time config gate reads the pipeline's
    // steps, so it can never degrade to a silent no-op through a nullable default.
    pipelineStepRepo: PipelineStepRepository,
    runRepo: PipelineRunRepository,
    pipelineRunService: PipelineRunService,
    clock: Clock,
    // HEL-505 (design.md Decision 2, C3): nullable-optional wiring, mirrors this codebase's
    // established nullable-collaborator convention (see ApiRoutes) -- a fixture that doesn't pass
    // one simply skips the rate-window cleanup sweep below. Piggybacked on this service's existing
    // tick cadence (rather than a second timer) since a scheduler tick's own cost already
    // dominates a bounded DELETE by a wide margin.
    pipelineRunGuardRepo: PipelineRunGuardRepository = null,
    // HEL-1093 (design.md Decision 3): nullable-optional wiring mirrors pipelineRunGuardRepo
    // above -- a fixture that doesn't pass a PipelineAutoRunDebounceRepository simply skips the
    // auto-run claim-and-fire pass (PipelineAutoRunDebounceFirer).
    autoRunDebounceRepo: PipelineAutoRunDebounceRepository = null,
    // HEL-1093 (design.md Decision 3, step 1): generous self-healing fallback for a claim whose
    // owning process crashed before reaching `releaseClaim` -- chosen well above any realistic
    // `submit()` duration. Overridable so a test doesn't need to wait 5 real minutes to exercise
    // the stale-reclaim path.
    staleClaimAfterSeconds: Long = 300L,
    // HEL-1208: nullable-optional wiring like pipelineRunGuardRepo above -- a fixture that doesn't
    // pass one simply skips the product-event rollup + retention-purge pass. Piggybacked on this
    // tick rather than a second timer.
    productEventRollupService: ProductEventRollupService = null,
    // HEL-1272: nullable-optional like productEventRollupService -- skipped when not wired.
    outputHistoryRetentionService: OutputHistoryRetentionService = null,
    // HEL-1384 (design.md D2/D6): the fire-time auto-run verdict. Wired exactly when
    // `autoRunDebounceRepo` is (enforced below), so a debounce pass can never run ungated.
    autoRunTriggerService: AutoRunTriggerService = null,
    // HEL-1511 (design.md D3): nullable-optional like the collaborators above -- receives the terminal `failed`
    // event of each reaped run so an open editor stops spinning. A fixture that passes none publishes nothing.
    registry: PipelineRunRegistry = null,
    // HEL-1434: nullable-optional like the collaborators above -- drains the stored-object deletion queue (V128) so the
    // object of a deleted image_uploads / file-backed data_sources row is removed. Skipped when not wired.
    storedObjectDeletionService: StoredObjectDeletionService = null,
    // HEL-1743 D5: nullable-optional like the collaborators above -- the `daily` and `on_run` catch-up insight renders.
    insightTickPass: InsightTickPass = null,
    // HEL-499: nullable-optional like the collaborators above -- sweeps expired `login_attempts` rows. Skipped when not wired.
    loginThrottle: LoginThrottle = null
)(implicit ec: ExecutionContext) {

  require(pipelineStepRepo != null, "PipelineSchedulerService: pipelineStepRepo is required (HEL-1384 fire-time config gate)")
  require(
    (autoRunDebounceRepo == null) == (autoRunTriggerService == null),
    "PipelineSchedulerService: autoRunDebounceRepo and autoRunTriggerService must be wired together (HEL-1384)"
  )

  private val log = LoggerFactory.getLogger(getClass)

  // HEL-1429: the auto-run debounce claim-and-fire pass lives in PipelineAutoRunDebounceFirer.
  // Built only when the debounce repo is wired (the require above guarantees the trigger service
  // is then non-null too), so an unwired fixture keeps skipping the pass.
  private val autoRunFirer: Option[PipelineAutoRunDebounceFirer] =
    Option.when(autoRunDebounceRepo != null)(
      new PipelineAutoRunDebounceFirer(
        autoRunDebounceRepo, staleClaimAfterSeconds, runRepo, pipelineRepo, pipelineRunService, autoRunTriggerService
      )
    )

  /** HEL-1167: the deadline wake's entry point -- claims and fires ONE pipeline's write-armed debounce row if it is due,
   *  returning how many rows it claimed. A no-op (0) when the debounce repo is not wired. Never the tick's pass. */
  def fireDueAutoRun(pipelineId: PipelineId, now: Instant): Future[Int] =
    autoRunFirer.fold(Future.successful(0))(_.processAutoRunDebounceFor(pipelineId, now))

  // HEL-1511: reaps orphaned non-terminal runs at the top of every tick; the bound is the run service's own config.
  private val orphanReaper = new OrphanedRunReaper(runRepo, pipelineRunService.guardConfig.staleRunAfterSeconds, registry)

  /** Same-process in-flight guard (pipeline IDs) — the fast, same-tick half
   *  of the overlap guard (design.md Decision 3). Access is synchronized to
   *  avoid a TOCTOU race between two overlapping `tick()` calls for the same
   *  pipeline (the actor never overlaps ticks in production, but a direct
   *  caller — e.g. a test — legitimately can). */
  private val inFlight = mutable.Set.empty[String]

  private def reserve(pipelineId: String): Boolean =
    inFlight.synchronized {
      if (inFlight.contains(pipelineId)) false
      else { inFlight += pipelineId; true }
    }

  private def release(pipelineId: String): Unit =
    inFlight.synchronized { inFlight -= pipelineId }

  /** One scheduler pass: list every due/needs-recompute schedule and process
   *  each independently (one schedule's failure does not block its
   *  siblings — mirrors `AlertEvaluationService`'s per-rule isolation). */
  def tick(): Future[Unit] = {
    val now = clock.now()
    // HEL-1511 (design.md D3): reap FIRST (it never fails), so everything below sees the orphans' pipelines freed.
    orphanReaper.reap(now).flatMap(_ => runPasses(now))
  }

  private def runPasses(now: Instant): Future[Unit] = {
    val candidatesWork = scheduleRepo.listTickCandidatesInternal(now).flatMap { candidates =>
      Future.traverse(candidates)(candidate => processCandidate(candidate, now)).map(_ => ())
    }
    // HEL-505 (design.md Decision 2, C3): the pipeline-run rate-limit table's bounded cleanup,
    // piggybacked on this existing tick cadence -- run concurrently with candidate processing (an
    // unrelated table, no ordering dependency) and never allowed to fail the tick itself.
    val cleanupWork =
      if (pipelineRunGuardRepo != null)
        pipelineRunGuardRepo.cleanupOldWindows().recover { case ex =>
          log.error("PipelineSchedulerService: pipeline_run_rate_window cleanup failed", ex)
          0
        }
      else Future.successful(0)
    // HEL-1093 (design.md Decision 3): the auto-run debounce claim-and-fire pass, run
    // concurrently with the two existing pieces of work above (an unrelated table, no ordering
    // dependency) and never allowed to fail the tick itself.
    val autoRunWork = autoRunFirer.fold(Future.successful(()))(_.processAutoRunDebounce(now)).recover { case ex =>
      log.error("PipelineSchedulerService: auto-run debounce claim-and-fire pass failed", ex)
      ()
    }
    // HEL-604 D7a: re-arms webhook deliveries whose arming never completed. STARTED, not awaited, like retention below:
    // it must never fail or delay the rest of the tick (one pass at a time per instance).
    if (autoRunTriggerService != null) {
      val _ = Future.delegate(autoRunTriggerService.deliveries.healLost(() => clock.now())).recover { case ex =>
        log.error("PipelineSchedulerService: re-arming lost webhook deliveries failed", ex)
        ()
      }
    }
    // HEL-1208: product-event rollup + purge; tickAt/tick already swallow and log their own failures.
    val telemetryWork =
      if (productEventRollupService != null) productEventRollupService.tickAt(now) else Future.successful(())
    // HEL-1272: Output-history thinning/purge, interval-gated inside the service; never fails the tick.
    // HEL-1477: STARTED here but not awaited -- the actor arms the next tick only when this one completes, so awaiting
    // a pass (up to minutes on a deep backlog) delayed every scheduled fire. The service's in-flight guard keeps at
    // most one pass running; a failure is logged by the recover below and cannot reach the tick.
    if (outputHistoryRetentionService != null) {
      val _ = Future.delegate(outputHistoryRetentionService.purgeIfDue(now)).recover { case ex =>
        log.error("PipelineSchedulerService: output history retention failed", ex)
        None
      }
    }
    // HEL-1434: stored-object deletion drain. STARTED, not awaited (storage deletes over the network must never delay
    // scheduled fires); the service's own in-flight guard keeps one pass per process and the recover only guards a
    // synchronous throw or a surprise failed future -- a failure is logged and can never reach the tick.
    if (storedObjectDeletionService != null) {
      val _ = Future.delegate(storedObjectDeletionService.runPass()).recover { case ex =>
        log.error("PipelineSchedulerService: stored-object deletion drain failed", ex)
        0
      }
    }
    // HEL-1743 D5: insight renders (`daily` at 06:00 UTC, and the `on_run` catch-up). STARTED, not awaited, exactly like
    // retention above: a render is a model call of up to tens of seconds and must never delay a scheduled fire. The pass
    // gates itself (one per aligned 15-minute bucket, one in flight, one instance at a time); a failure is logged here and
    // can never reach the tick.
    if (insightTickPass != null) {
      val _ = Future.delegate(insightTickPass.tickPass(now)).recover { case ex =>
        log.error("PipelineSchedulerService: insight render pass failed", ex)
        ()
      }
    }
    // HEL-499: stale login-attempt rows. Same recover-and-log shape as the rate-window cleanup above; never fails the tick.
    if (loginThrottle != null) {
      val _ = Future.delegate(loginThrottle.cleanupStale()).recover { case ex =>
        log.error("PipelineSchedulerService: login_attempts cleanup failed", ex)
        0
      }
    }
    candidatesWork.zip(cleanupWork).zip(autoRunWork).zip(telemetryWork).map(_ => ())
  }

  private def processCandidate(schedule: PipelineSchedule, now: Instant): Future[Unit] =
    processOne(schedule, now).recover { case ex =>
      log.error(s"PipelineSchedulerService: unexpected failure processing schedule ${schedule.id.value}", ex)
      ()
    }

  private def processOne(schedule: PipelineSchedule, now: Instant): Future[Unit] =
    schedule.nextRunAt match {
      // Never-yet-computed (fresh `put`, or a pre-existing row on first
      // deploy of this change): compute forward from `now` and persist —
      // do not fire. This is the "skip missed, run next due" catch-up
      // policy: only one scalar `nextRunAt` is stored, so there is no
      // backlog to replay (design.md Decision 2).
      case None => recomputeOnly(schedule, now)
      // Actually due (on time, or overdue from downtime) — fire once,
      // guarded against overlap.
      case Some(_) => fireIfNotOverlapping(schedule, now)
    }

  private def recomputeOnly(schedule: PipelineSchedule, now: Instant): Future[Unit] = {
    val next = nextFireTimeLogged(schedule, now)
    scheduleRepo.updateAfterTickInternal(schedule.id, nextRunAt = next, lastRunAt = schedule.lastRunAt)
  }

  private def fireIfNotOverlapping(schedule: PipelineSchedule, now: Instant): Future[Unit] = {
    val pid = schedule.pipelineId.value
    if (!reserve(pid)) {
      log.debug("Skipping schedule {} — pipeline {} already in-flight (same-process guard)", schedule.id.value, pid)
      Future.successful(())
    } else {
      runRepo.hasActiveRunInternal(schedule.pipelineId).flatMap {
        case true =>
          release(pid)
          log.debug("Skipping schedule {} — pipeline {} has an active run (persisted guard)", schedule.id.value, pid)
          Future.successful(())
        case false =>
          fire(schedule, now).andThen { case _ => release(pid) }
      }
    }
  }

  private def fire(schedule: PipelineSchedule, now: Instant): Future[Unit] =
    pipelineRepo.findByIdInternal(schedule.pipelineId).flatMap {
      case None =>
        // Pipeline was deleted after the schedule was created (no FK-cascade
        // race window in practice — V62's FK cascades the delete — but
        // defensive against any future change to that constraint). Recompute
        // forward so a stale row doesn't re-appear as a tick candidate every
        // tick; do not fire.
        log.warn("Scheduled pipeline {} not found — skipping fire and recomputing next_run_at", schedule.pipelineId.value)
        recomputeOnly(schedule, now)
      case Some(pipeline) =>
        // HEL-483 design.md Decision 6: explicit source=System (not the
        // AuthenticatedUser default of Ui) — this is a cron-fired run, not a
        // browser-attributed action.
        val owner = AuthenticatedUser(pipeline.ownerId, source = AuditSource.System, tokenId = None)
        // PipelineRunService.submit's own PipelineRunExecutor.executeRun already records a
        // pipeline-execution failure in run history (its Failure branch
        // returns a successful Future carrying Left(...)) — the `Failure` case of the
        // submit branch's inner `.transform` in `gatedSubmit` (not its outer `transformWith`)
        // only guards tick() against an unexpected exception outside that path (e.g. a failure
        // of submit's own pre-run lookups, `findByIdShared` / `findGrantRole`). It is one guard
        // among several (the outer `transformWith` and the recordUnrunnable branch's `.transform`
        // also return a successful Future), and together they keep the bookkeeping below running.
        gatedSubmit(schedule, owner)
          .flatMap { _ =>
            val next = nextFireTimeLogged(schedule, now)
            scheduleRepo.updateAfterTickInternal(schedule.id, nextRunAt = next, lastRunAt = Some(now))
          }
    }

  /** HEL-1384 (design.md D3/D5): the scheduled fire-time config gate. A misconfigured enabled step
   *  records a failed never-attempted run (no execute, no HEL-505 budget) instead of submitting; an
   *  evaluation or record failure never submits and never throws, so the caller's schedule advance
   *  always runs (bounded: one occurrence lost, never a retry every tick). */
  private def gatedSubmit(schedule: PipelineSchedule, owner: AuthenticatedUser): Future[Unit] = {
    val pid = schedule.pipelineId
    Future.delegate(pipelineStepRepo.listByPipelineInternal(pid).map(RunConfigGate.stepConfigReasons)).transformWith {
      case Success(reasons) if reasons.isEmpty =>
        pipelineRunService
          .submit(pid, isDry = false, owner, triggerSource = TriggerSource.Scheduled)
          .transform {
            case Success(_) => Success(())
            case Failure(ex) =>
              log.error(s"PipelineSchedulerService: submit raised unexpectedly for pipeline ${pid.value}", ex)
              Success(())
          }
      case Success(reasons) =>
        log.info(
          "PipelineSchedulerService: scheduled run of pipeline {} not attempted (schedule {}): {}",
          pid.value, schedule.id.value, reasons.map(r => s"${r.code}: ${r.detail}").mkString("; ")
        )
        pipelineRunService
          .recordUnrunnable(
            pid, RunConfigGate.scheduledSkipReason(reasons), owner,
            triggerSource = TriggerSource.Scheduled, pruneOldRuns = true
          )
          .transform {
            case Success(_) => Success(())
            case Failure(ex) =>
              log.error(s"PipelineSchedulerService: recording the skipped scheduled run failed for pipeline ${pid.value}", ex)
              Success(())
          }
      case Failure(ex) =>
        log.error(s"PipelineSchedulerService: fire-time config evaluation failed for pipeline ${pid.value} (schedule ${schedule.id.value}); not submitting", ex)
        Future.successful(())
    }
  }

  private def nextFireTimeLogged(schedule: PipelineSchedule, after: Instant): Option[Instant] = {
    val next = CronSchedule.nextFireTime(schedule.kind, schedule.expression, schedule.timezone, after)
    if (next.isEmpty)
      log.warn(
        "CronSchedule.nextFireTime returned None for schedule {} (pipeline {}, kind {}, expression '{}') — " +
          "expression is likely infeasible (e.g. a day/month combination that never occurs); " +
          "this schedule will not fire until edited",
        schedule.id.value,
        schedule.pipelineId.value,
        schedule.kind,
        schedule.expression
      )
    next
  }
}
