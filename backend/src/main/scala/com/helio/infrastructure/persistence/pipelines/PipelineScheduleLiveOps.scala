package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{PipelineId, PipelineScheduleId, UserId}
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.Future

/** An enabled live schedule as the limits see it. `rank` is its place among its owner's live schedules of the same side of
 *  the speed limit, oldest first, from 1. */
final case class LiveLimitRow(
    id: PipelineScheduleId,
    pipelineId: PipelineId,
    ownerId: UserId,
    tier: String,
    tooFast: Boolean,
    rank: Int,
    /** The stored interval this row was read with: a slow-down applies only while it is still the stored one. */
    expression: String
)

/** HEL-2258 D8/D10: setting a live schedule to one minute, and recording who is watching. System context: background work,
 *  and stamps made for viewers who do not own the schedule (the caller has admitted them to the pipeline or dashboard). */
private[pipelines] trait PipelineScheduleLiveOps { self: PipelineScheduleRepository =>

  /** Pipelines this backend has seen with an enabled live schedule. A stamp for any other costs no statement. */
  @volatile private var livePipelines: Set[String] = Set.empty

  protected def noteLive(pipelineId: String): Unit          = synchronized { livePipelines += pipelineId }
  protected def replaceLive(pipelineIds: Set[String]): Unit = synchronized { livePipelines = pipelineIds }

  def listLiveLimitRowsInternal(minIntervalSeconds: Long): Future[Vector[LiveLimitRow]] = {
    val min = minIntervalSeconds.toInt
    ctx.withSystemContext(
      sql"""SELECT s.id, s.pipeline_id, p.owner_id::text, u.tier,
                   substring(s.expression from '^[0-9]+')::int < $min,
                   row_number() OVER (PARTITION BY p.owner_id, substring(s.expression from '^[0-9]+')::int < $min
                                      ORDER BY s.created_at, s.id),
                   s.expression
            FROM pipeline_schedules s JOIN pipelines p ON p.id = s.pipeline_id JOIN users u ON u.id = p.owner_id
            WHERE s.enabled AND s.is_live""".as[(String, String, String, String, Boolean, Int, String)]
    ).map(_.map { case (id, pid, owner, tier, tooFast, rank, expression) =>
      LiveLimitRow(PipelineScheduleId(id), PipelineId(pid), UserId(owner), tier, tooFast, rank, expression)
    })
  }

  /** Sets an enabled live schedule to `1m` with its former value and `reason`, next due at `next`, only while it still
   *  stores `judged`, the interval the verdict was about: an owner's save landing in between is not overwritten, and is
   *  judged itself at the next tick or claim. `None` when nothing matched (also when another backend did it); else the
   *  former expression. */
  def slowToMinuteInternal(id: PipelineScheduleId, judged: String, reason: String, next: Instant, now: Instant): Future[Option[String]] = {
    val nextTs = Timestamp.from(next)
    val nowTs  = Timestamp.from(now)
    ctx.withSystemContext(
      sql"""UPDATE pipeline_schedules
            SET slowed_from = expression, slowed_reason = $reason, expression = '1m', next_run_at = $nextTs, updated_at = $nowTs
            WHERE id = ${id.value} AND enabled AND is_live AND expression = $judged
            RETURNING slowed_from, pipeline_id""".as[(String, String)].headOption
    ).map(_.map { case (from, pipelineId) =>
      changed(PipelineId(pipelineId))
      from
    })
  }

  /** D10: stamps `last_watched_at` on the live schedules among `pipelineIds`, at most once per 30 s each. A schedule that
   *  was idle is brought forward to its own interval after its last run, and this backend's live scheduler is told. */
  def markWatched(pipelineIds: Set[String], now: Instant, idleAfterSeconds: Long = 300L): Future[Unit] = {
    val ids = pipelineIds.intersect(livePipelines)
    if (ids.isEmpty) Future.unit
    else {
      val joined = ids.mkString(",")
      val nowTs  = Timestamp.from(now)
      val idle   = Timestamp.from(now.minusSeconds(idleAfterSeconds))
      val fresh  = Timestamp.from(now.minusSeconds(30L))
      ctx.withSystemContext(
        sql"""WITH due AS (
                SELECT id, (last_watched_at IS NULL OR last_watched_at <= $idle) AS was_idle FROM pipeline_schedules
                WHERE pipeline_id = ANY(string_to_array($joined, ',')) AND enabled AND is_live
                  AND (last_watched_at IS NULL OR last_watched_at <= $fresh)
                ORDER BY id FOR UPDATE) -- one order, so two backends stamping the same rows cannot deadlock
              UPDATE pipeline_schedules s SET last_watched_at = $nowTs,
                next_run_at = CASE WHEN due.was_idle AND s.next_run_at IS NOT NULL AND s.last_run_at IS NOT NULL
                  THEN LEAST(s.next_run_at, s.last_run_at + make_interval(secs => substring(s.expression from '^[0-9]+')::int))
                  ELSE s.next_run_at END
              FROM due WHERE s.id = due.id
              RETURNING s.pipeline_id, due.was_idle""".as[(String, Boolean)]
      ).map(_.foreach { case (pipelineId, wasIdle) => if (wasIdle) changed(PipelineId(pipelineId)) })
    }
  }
}
