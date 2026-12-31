package com.helio.services.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId}
import com.helio.domain.util.ScheduleCadence
import com.helio.infrastructure.persistence.pipelines.{LiveUsage, PipelineScheduleRepository}
import com.helio.domain.model.PipelineSchedule
import com.helio.services.ServiceError

import scala.concurrent.{ExecutionContext, Future}

/** `GET /api/pipeline-schedules/live-limits` (HEL-2258 D7). */
final case class LiveLimits(minIntervalSeconds: Long, maxLive: Int, usedLive: Int)

/** HEL-2258 D7: the checks and the write of an enabled live schedule. The caller has established that the user owns the
 *  pipeline. */
final class LiveScheduleAdmission(
    scheduleRepo: PipelineScheduleRepository,
    facts: LiveScheduleFacts,
    config: LiveScheduleConfig
)(implicit ec: ExecutionContext) {

  def limits(user: AuthenticatedUser): Future[LiveLimits] =
    scheduleRepo.liveUsage(user).map(u => LiveLimits(config.minIntervalSeconds, maxLive(u), u.used))

  /** Writes an enabled live schedule, or says why not: too fast (400), or the account or the pipeline may not have one
   *  (409). The limit is counted again inside the write, under a lock on the owner. */
  def write(schedule: PipelineSchedule, user: AuthenticatedUser): Future[Either[ServiceError, PipelineSchedule]] = {
    val tooFast = !ScheduleCadence.livePeriodSeconds(schedule.kind, schedule.expression).exists(_ >= config.minIntervalSeconds)
    if (tooFast)
      Future.successful(Left(ServiceError.BadRequest(s"The fastest interval is ${config.minIntervalSeconds} seconds.")))
    else
      scheduleRepo.liveUsage(user).flatMap {
        case usage if maxLive(usage) == 0 => Future.successful(Left(limitReached(usage)))
        case _ => checkRules(schedule.pipelineId, schedule, user)
      }
  }

  private def checkRules(pipelineId: PipelineId, schedule: PipelineSchedule, user: AuthenticatedUser): Future[Either[ServiceError, PipelineSchedule]] =
    facts.reasons(pipelineId).flatMap {
      case Vector() => scheduleRepo.upsertWithinLiveLimit(schedule, user, config.maxLiveByTier).map(_.left.map(limitReached))
      case reasons =>
        Future.successful(Left(ServiceError.LiveScheduleNotAllowed(
          s"This pipeline cannot have a live schedule. ${reasons.map(_.detail).mkString(" ")} Use 1 minute or slower."
        )))
    }

  private def maxLive(usage: LiveUsage): Int = config.maxLiveByTier.getOrElse(usage.tier, 0)

  private def limitReached(usage: LiveUsage): ServiceError =
    ServiceError.LiveScheduleNotAllowed(
      if (maxLive(usage) == 0)
        "Live schedules (faster than once a minute) are not included in your plan. Schedules of 1 minute or slower are."
      else
        s"Your plan allows ${maxLive(usage)} live schedules and ${usage.used} are in use. Pause or slow one, or use 1 minute or slower."
    )
}
