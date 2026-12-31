package com.helio.services.pipelines

import com.helio.domain.engine.LiveScheduleRules
import com.helio.domain.model.{AuditSource, AuthenticatedUser, PipelineSchedule}
import com.helio.domain.util.ScheduleCadence
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

/** Runs one CLAIMED occurrence of a schedule, as the pipeline owner. Used by the scheduler tick and by the live
 *  scheduler; the claim has already advanced the schedule, so nothing here does. Never fails.
 *
 *  Logs under the scheduler's logger name, as its code did before the split. */
private[pipelines] final class ScheduledRunFire(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    pipelineRunService: PipelineRunService,
    liveEnforcer: LiveScheduleEnforcer
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineSchedulerService])

  def run(schedule: PipelineSchedule): Future[Unit] =
    Future.delegate(fire(schedule)).recover { case ex =>
      log.error(s"PipelineSchedulerService: unexpected failure processing schedule ${schedule.id.value}", ex)
    }

  private def fire(schedule: PipelineSchedule): Future[Unit] =
    pipelineRepo.findByIdInternal(schedule.pipelineId).flatMap {
      case None =>
        // Pipeline was deleted after the schedule was created (V62's FK cascades the delete, so this is defensive).
        log.warn("Scheduled pipeline {} not found — not firing", schedule.pipelineId.value)
        Future.successful(())
      case Some(pipeline) =>
        // HEL-483 design.md Decision 6: explicit source=System (not the
        // AuthenticatedUser default of Ui) — this is a cron-fired run, not a
        // browser-attributed action.
        val owner = AuthenticatedUser(pipeline.ownerId, source = AuditSource.System, tokenId = None)
        if (ScheduleCadence.isLive(schedule.kind, schedule.expression)) fireLive(schedule, owner)
        else gatedSubmit(schedule, owner)
    }

  /** HEL-2258 D6/D8: a live schedule is judged BEFORE the config gate and before any submit, because the gate records a
   *  failed run without reaching the executor. A broken rule slows the schedule: no source is read, no model called, no
   *  run recorded. After the run, one that held too many rows slows it too, however it ended. */
  private def fireLive(schedule: PipelineSchedule, owner: AuthenticatedUser): Future[Unit] = {
    val pid = schedule.pipelineId
    liveEnforcer.facts.reasons(pid).flatMap {
      case reasons if reasons.nonEmpty => liveEnforcer.slowForRules(schedule.id, pid, owner.id, schedule.expression, reasons)
      case _ =>
        gatedSubmit(schedule, owner).flatMap(_ => liveEnforcer.facts.recordedMaxRows(pid)).flatMap {
          _.flatMap(LiveScheduleRules.rowReason) match {
            case None         => Future.successful(())
            case Some(reason) => liveEnforcer.slowForRules(schedule.id, pid, owner.id, schedule.expression, Vector(reason))
          }
        }
    }
  }

  /** HEL-1384 (design.md D3/D5): the scheduled fire-time config gate. A misconfigured enabled step
   *  records a failed never-attempted run (no execute, no HEL-505 budget) instead of submitting; an
   *  evaluation or record failure never submits and never throws (bounded: one occurrence lost, never
   *  a retry every tick). HEL-2258: a live schedule's runs carry the `live` trigger source. */
  private def gatedSubmit(schedule: PipelineSchedule, owner: AuthenticatedUser): Future[Unit] = {
    val pid = schedule.pipelineId
    val trigger =
      if (ScheduleCadence.isLive(schedule.kind, schedule.expression)) TriggerSource.Live else TriggerSource.Scheduled
    Future.delegate(pipelineStepRepo.listByPipelineInternal(pid).map(RunConfigGate.stepConfigReasons)).transformWith {
      case Success(reasons) if reasons.isEmpty =>
        // `PipelineRunExecutor.executeRun` already records a pipeline-execution failure in run history (it returns
        // a successful Future carrying Left(...)); the Failure case below only guards an unexpected exception
        // outside that path (e.g. a failure of submit's own pre-run lookups).
        pipelineRunService
          .submit(pid, isDry = false, owner, triggerSource = trigger)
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
            triggerSource = trigger, pruneOldRuns = true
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
}
