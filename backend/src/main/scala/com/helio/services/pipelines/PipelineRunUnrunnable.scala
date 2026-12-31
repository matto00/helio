package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.RunResultResponse
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository}
import org.slf4j.LoggerFactory

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Records a run that is never attempted. Split out of `PipelineRunService` (HEL-2258); see
 *  `PipelineRunService.recordUnrunnable` for the callers. */
private[pipelines] final class PipelineRunUnrunnable(
    pipelineRepo: PipelineRepository,
    pipelineRunRepo: PipelineRunRepository,
    liveConfig: LiveScheduleConfig
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineRunService])

  def record(
      pipelineId: PipelineId,
      reason: String,
      user: AuthenticatedUser,
      triggerSource: String,
      pruneOldRuns: Boolean
  ): Future[RunResultResponse] = {
    val runId = PipelineRunId(UUID.randomUUID().toString)
    val now   = Instant.now()
    // HEL-861 (design D4/task 3.5): no source read occurred here -- the run was never attempted -- so leaving
    // sourceTruncated/etc. on their defaulted `false`/`None` is factually correct, not an oversight.
    val response = RunResultResponse(
      rows = Vector.empty, rowCount = 0, runId = Some(runId.value), blocked = true, blockedReason = Some(reason)
    )
    // HEL-2258 D5/D11: a live run's row goes through the live bounds and is trimmed by the live retention. When the
    // bounds refuse it, nothing is recorded.
    val inserted: Future[Boolean] =
      if (pipelineRunRepo == null) Future.successful(true)
      else if (triggerSource == TriggerSource.Live)
        pipelineRunRepo.insertLiveRun(runId, pipelineId, now, user, liveConfig.minIntervalSeconds, liveConfig.maxLiveByTier)
          .map(_ == PipelineRunRepository.ConcurrencyCapResult.Inserted)
      else
        pipelineRunRepo.insertRun(runId, pipelineId, now, user, triggerSource = triggerSource, triggeredByUserId = Some(user.id.value))
          .recoverWith { case ex =>
            log.warn(s"PipelineRunService.recordUnrunnable: insertRun failed for pipeline ${pipelineId.value}; continuing", ex)
            Future.successful(())
          }
          .map(_ => true)
    inserted.flatMap {
      case false => Future.successful(response.copy(runId = None))
      case true  => finish(runId, pipelineId, reason, user, triggerSource, pruneOldRuns, now).map(_ => response)
    }
  }

  private def finish(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      reason: String,
      user: AuthenticatedUser,
      triggerSource: String,
      pruneOldRuns: Boolean,
      now: Instant
  ): Future[Unit] = {
    val prune: Future[Unit] =
      if (!pruneOldRuns || pipelineRunRepo == null) Future.successful(())
      else {
        val retention =
          if (triggerSource == TriggerSource.Live) pipelineRunRepo.deleteOldLiveRunsInternal(pipelineId)
          else pipelineRunRepo.deleteOldRuns(pipelineId, user, keepN = 10)
        retention.recoverWith { case _ => Future.successful(()) }
      }
    prune
      .flatMap { _ =>
        if (pipelineRunRepo != null)
          // HEL-873 (design.md Decision 2a): a failed/never-attempted run records `[]`, never NULL.
          pipelineRunRepo.updateRunTerminal(runId, "failed", now, rowCount = None, errorLog = Some(reason), user, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson))
        else Future.successful(())
      }
      .flatMap(_ => pipelineRepo.updateLastRun(pipelineId, "failed", now, rowCount = None, user, truncated = Some(false)))
      .map(_ => ())
  }
}
