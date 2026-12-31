package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{PipelineId, PipelineSchedule, PipelineScheduleId, UserId}
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.sql.Timestamp
import java.time.Instant
import scala.concurrent.Future

/** A schedule the scheduler acts on, with its pipeline's owner. */
final case class TickCandidate(schedule: PipelineSchedule, ownerId: UserId, isLive: Boolean)

/** The scheduler's side of `pipeline_schedules`: what to look at, and the one claim every scheduled run goes through
 *  (HEL-2258 D2). All in system context: the background job has no request-bound user (HEL-415). */
private[pipelines] trait PipelineScheduleClaimOps { self: PipelineScheduleRepository =>

  /** Every enabled schedule that is due, never computed, or live -- one statement. Live rows come back whether or not
   *  they are due, so the live scheduler learns of them without a query of its own. */
  def listTickCandidatesInternal(now: Instant): Future[Vector[TickCandidate]] =
    candidates(table.filter(s => s.enabled && (s.nextRunAt.isEmpty || s.nextRunAt <= now || s.isLive))).map { found =>
      replaceLive(found.filter(_.isLive).map(_.schedule.pipelineId.value).toSet)
      found
    }

  /** The pipeline's schedule if it is enabled and live, else `None`. */
  def findLiveCandidateInternal(pipelineId: PipelineId): Future[Option[TickCandidate]] =
    candidates(table.filter(s => s.pipelineId === pipelineId.value && s.enabled && s.isLive)).map(_.headOption)

  private def candidates(rows: Query[PipelineScheduleRepository.PipelineScheduleTable, PipelineScheduleRepository.PipelineScheduleRow, Seq]) = {
    val query = for {
      s <- rows
      p <- pipelinesTable if p.id === s.pipelineId
    } yield (s, p.ownerId, s.isLive)
    ctx.withSystemContext(query.result).map(_.map { case (row, owner, live) =>
      TickCandidate(rowToDomain(row), UserId(owner.toString), live)
    }.toVector)
  }

  /** Claims one due occurrence: `next_run_at` moves from `expectedNextRunAt` to `next` and `last_run_at` becomes `now`,
   *  only while the row is enabled, still due at that time, and the pipeline has no open run. One statement, so of two
   *  backends only one gets the row back. The outer `None` means nothing was claimed; `Some(value)` is the
   *  `next_run_at` as STORED (Postgres keeps microseconds), which the next claim must expect.
   *
   *  `idleNext` (a live schedule, D10) is taken instead of `next` when nobody has watched for `idleAfterSeconds`: the
   *  row's own stamp is read in the same statement, so both backends decide from the same column. */
  def claimDue(
      id: PipelineScheduleId,
      expectedNextRunAt: Instant,
      now: Instant,
      next: Option[Instant],
      idleNext: Option[Instant] = None,
      idleAfterSeconds: Long = 300L
  ): Future[Option[Option[Instant]]] = {
    val expected = Timestamp.from(expectedNextRunAt)
    val nowTs    = Timestamp.from(now)
    val nextTs   = next.map(Timestamp.from)
    val idleTs   = idleNext.map(Timestamp.from)
    val cutoff   = Timestamp.from(now.minusSeconds(idleAfterSeconds))
    ctx.withSystemContext(
      sql"""UPDATE pipeline_schedules SET last_run_at = $nowTs,
              next_run_at = CASE WHEN ${idleNext.isEmpty} OR last_watched_at > $cutoff
                                 THEN $nextTs::timestamptz ELSE $idleTs::timestamptz END
            WHERE id = ${id.value} AND enabled AND next_run_at = $expected AND next_run_at <= $nowTs
              AND NOT EXISTS (SELECT 1 FROM pipeline_runs r
                              WHERE r.pipeline_id = pipeline_schedules.pipeline_id AND r.completed_at IS NULL)
            RETURNING next_run_at""".as[Option[Timestamp]].headOption
    ).map(_.map(_.map(_.toInstant)))
  }

  /** Writes `next` only where `next_run_at` is still empty, so two backends arming one new schedule agree on one time. */
  def setNextRunIfUnsetInternal(id: PipelineScheduleId, next: Instant): Future[Unit] =
    ctx.withSystemContext(
      table.filter(s => s.id === id.value && s.nextRunAt.isEmpty).map(_.nextRunAt).update(Some(next))
    ).map(_ => ())
}
