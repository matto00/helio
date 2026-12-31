package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineSchedule, PipelineScheduleId, ScheduleKind}
import com.helio.domain.util.ScheduleCadence
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import scala.concurrent.Future

/** An owner's use of live schedules: their tier and how many enabled live schedules they have. */
final case class LiveUsage(tier: String, used: Int)

/** The owner's writes of `pipeline_schedules` (HEL-2258 D7). One field-wise statement: `next_run_at` is cleared in SQL
 *  only when the cadence differs from the STORED row, so a claim made since the caller read it is not undone; any write
 *  clears the slow-down notice and counts as the pipeline being watched. */
private[pipelines] trait PipelineScheduleWriteOps { self: PipelineScheduleRepository =>

  /** Creates or replaces the pipeline's schedule. A caller that does not own the pipeline is refused by the V62 policy. */
  def upsert(schedule: PipelineSchedule, user: AuthenticatedUser): Future[PipelineSchedule] =
    ctx.withUserContext(user.id.value)(lockSchedule(schedule) andThen writeAction(schedule)).map(written)

  /** [[upsert]] for an enabled live schedule: under an advisory lock on the owner, so two parallel requests cannot both
   *  take the last place. `Left` = nothing was written, the owner's other live schedules already fill the tier's limit. */
  def upsertWithinLiveLimit(
      schedule: PipelineSchedule,
      user: AuthenticatedUser,
      maxLiveByTier: Map[String, Int]
  ): Future[Either[LiveUsage, PipelineSchedule]] = {
    val owner = user.id.value
    val action: DBIO[Either[LiveUsage, PipelineSchedule]] =
      for {
        _     <- lockSchedule(schedule)
        _     <- sql"SELECT pg_advisory_xact_lock(hashtext(${"live-schedule-limit:" + owner}))::text".as[String]
        usage <- liveUsageAction(owner, Some(schedule.pipelineId.value))
        out   <- if (usage.used < maxLiveByTier.getOrElse(usage.tier, 0)) writeAction(schedule).map(Right(_))
                 else DBIO.successful(Left(usage))
      } yield out
    ctx.withUserContext(owner)(action).map(_.map(written))
  }

  /** The owner's tier and enabled live schedules. */
  def liveUsage(user: AuthenticatedUser): Future[LiveUsage] =
    ctx.withUserContext(user.id.value)(liveUsageAction(user.id.value, None))

  private def liveUsageAction(owner: String, excluding: Option[String]): DBIO[LiveUsage] =
    sql"""SELECT u.tier, (SELECT count(*) FROM pipeline_schedules o JOIN pipelines p ON p.id = o.pipeline_id
                          WHERE p.owner_id = u.id AND o.enabled AND o.is_live AND o.pipeline_id IS DISTINCT FROM $excluding)
          FROM users u WHERE u.id = $owner::uuid"""
      .as[(String, Int)].head.map { case (tier, used) => LiveUsage(tier, used) }

  private def lockSchedule(schedule: PipelineSchedule) =
    locks.lockPipelines(LockSite.ScheduleUpsert, Seq(schedule.pipelineId.value))

  private def writeAction(s: PipelineSchedule): DBIO[PipelineSchedule] = {
    val kind      = ScheduleKind.asString(s.kind)
    val nextRunAt = s.nextRunAt.map(Timestamp.from)
    val lastRunAt = s.lastRunAt.map(Timestamp.from)
    val created   = Timestamp.from(s.createdAt)
    val updated   = Timestamp.from(s.updatedAt)
    sql"""INSERT INTO pipeline_schedules AS s
            (id, pipeline_id, kind, expression, enabled, timezone, next_run_at, last_run_at, created_at, updated_at, last_watched_at)
          VALUES (${s.id.value}, ${s.pipelineId.value}, $kind, ${s.expression}, ${s.enabled}, ${s.timezone},
                  $nextRunAt, $lastRunAt, $created, $updated, $updated)
          ON CONFLICT (pipeline_id) DO UPDATE SET
            kind = EXCLUDED.kind, expression = EXCLUDED.expression, enabled = EXCLUDED.enabled, timezone = EXCLUDED.timezone,
            updated_at = EXCLUDED.updated_at, last_watched_at = EXCLUDED.last_watched_at,
            slowed_from = NULL, slowed_reason = NULL,
            next_run_at = CASE WHEN (s.kind, s.expression, s.timezone) IS DISTINCT FROM (EXCLUDED.kind, EXCLUDED.expression, EXCLUDED.timezone)
                               THEN NULL ELSE s.next_run_at END
          RETURNING id, next_run_at, last_run_at, created_at"""
      .as[(String, Option[Timestamp], Option[Timestamp], Timestamp)].head.map { case (id, next, last, createdAt) =>
        s.copy(id = PipelineScheduleId(id), nextRunAt = next.map(_.toInstant), lastRunAt = last.map(_.toInstant),
          createdAt = createdAt.toInstant, slowedFrom = None, slowedReason = None)
      }
  }

  private def written(schedule: PipelineSchedule): PipelineSchedule = {
    if (schedule.enabled && ScheduleCadence.isLive(schedule.kind, schedule.expression)) noteLive(schedule.pipelineId.value)
    changed(schedule.pipelineId)
    schedule
  }
}
