package com.helio.services.pipelines

import com.helio.domain.model.{PipelineId, PipelineSchedule, PipelineScheduleId}
import com.helio.infrastructure.persistence.pipelines.{PipelineScheduleRepository, TickCandidate}

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** What [[LiveScheduleEngine]] needs from outside: the schedule rows and the run of a claimed occurrence. */
trait LiveSchedulePort {
  /** The pipeline's schedule if it is enabled and live. */
  def read(pipelineId: PipelineId): Future[Option[TickCandidate]]
  /** Gives a never-computed schedule a first time (unless another backend did), then reads it. */
  def arm(schedule: PipelineSchedule, next: Instant): Future[Option[TickCandidate]]
  /** `idleNext` is stored instead of `next` when nobody is watching the pipeline (D10). */
  def claim(id: PipelineScheduleId, expected: Instant, now: Instant, next: Instant, idleNext: Instant): Future[Option[Option[Instant]]]
  /** Completes when the run has ended. */
  def run(schedule: PipelineSchedule): Future[Unit]
}

final class RepositoryLiveSchedulePort(
    schedules: PipelineScheduleRepository,
    runClaimed: PipelineSchedule => Future[Unit]
)(implicit ec: ExecutionContext) extends LiveSchedulePort {

  def read(pipelineId: PipelineId): Future[Option[TickCandidate]] = schedules.findLiveCandidateInternal(pipelineId)

  def arm(schedule: PipelineSchedule, next: Instant): Future[Option[TickCandidate]] =
    schedules.setNextRunIfUnsetInternal(schedule.id, next).flatMap(_ => read(schedule.pipelineId))

  def claim(id: PipelineScheduleId, expected: Instant, now: Instant, next: Instant, idleNext: Instant): Future[Option[Option[Instant]]] =
    schedules.claimDue(id, expected, now, Some(next), Some(idleNext))

  def run(schedule: PipelineSchedule): Future[Unit] = runClaimed(schedule)
}
