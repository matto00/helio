package com.helio.services.pipelines

import com.helio.domain.engine.LiveScheduleRules
import com.helio.domain.model.{AuditSource, PipelineId, PipelineScheduleId, UserId}
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.pipelines.{LiveLimitRow, PipelineScheduleRepository}
import com.helio.services.audit.AuditService
import org.slf4j.LoggerFactory
import spray.json.{JsObject, JsString}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2258 D8: sets a live schedule that breaks a rule to one minute, keeping its former value and why. One audit entry
 *  per slow-down (the row only matches while it is still live, so two backends write one). */
private[pipelines] final class LiveScheduleEnforcer(
    scheduleRepo: PipelineScheduleRepository,
    val facts: LiveScheduleFacts,
    config: LiveScheduleConfig,
    auditService: AuditService,
    clock: Clock
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineSchedulerService])

  /** Slows every enabled live schedule that is too fast or past its owner's tier limit (the oldest keep their place), and
   *  answers which ones those were. A failed slow-down is logged; admission still refuses its runs. */
  def enforceLimits(): Future[Set[PipelineScheduleId]] =
    scheduleRepo.listLiveLimitRowsInternal(config.minIntervalSeconds).flatMap { rows =>
      val broken = rows.flatMap(row => limitReason(row).map(row -> _))
      Future
        .traverse(broken) { case (row, reason) =>
          slow(row.id, row.pipelineId, row.ownerId, row.expression, reason).recover { case ex =>
            log.error(s"PipelineSchedulerService: slowing the schedule of pipeline ${row.pipelineId.value} failed", ex)
          }
        }
        .map(_ => broken.map(_._1.id).toSet)
    }

  private def limitReason(row: LiveLimitRow): Option[String] = {
    val allowed = config.maxLiveByTier.getOrElse(row.tier, 0)
    if (row.tooFast)
      Some(s"This schedule was faster than the fastest allowed interval of ${config.minIntervalSeconds} seconds, so it was set to 1 minute.")
    else if (row.rank <= allowed) None
    else if (allowed == 0) Some("Your plan does not include live schedules, so this one was set to 1 minute.")
    else Some(s"Your plan allows $allowed live schedules, so this one was set to 1 minute.")
  }

  /** `judged` is the interval of the schedule the reasons are about. */
  def slowForRules(id: PipelineScheduleId, pipelineId: PipelineId, ownerId: UserId, judged: String, reasons: Vector[LiveScheduleRules.Reason]): Future[Unit] =
    slow(id, pipelineId, ownerId, judged, reasons.map(_.detail).mkString(" ") + " The schedule was set to 1 minute.")

  private def slow(id: PipelineScheduleId, pipelineId: PipelineId, ownerId: UserId, judged: String, reason: String): Future[Unit] = {
    val now = clock.now()
    scheduleRepo.slowToMinuteInternal(id, judged, reason, now.plusSeconds(config.idlePeriodSeconds), now).map {
      case None => ()
      case Some(from) =>
        log.info("PipelineSchedulerService: schedule of pipeline {} set from {} to 1m: {}", pipelineId.value, from, reason)
        if (auditService != null) {
          val _ = auditService.record(
            Some(ownerId), None, AuditSource.System, "pipeline.schedule.slow", "pipeline_schedule", Some(pipelineId.value),
            JsObject("from" -> JsString(from), "reason" -> JsString(reason))
          )
        }
    }
  }
}
