package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId}
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-2258 (D5, D11): admission and retention of runs started by a live schedule. They are outside the owner's
  * concurrency cap, so these are their bounds. */
private[pipelines] trait PipelineRunLiveOps { self: PipelineRunRepository =>

  import PipelineRunRepository._

  /** Inserts the queued row of a live run, in ONE transaction under the owner's run lock, when all of these hold:
    * the pipeline is the submitter's, it has no open run, and its schedule is enabled, live, no faster than
    * `minIntervalSeconds` and among the oldest `maxLiveByTier(owner's tier)` such schedules of that owner. */
  def insertLiveRun(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      owner: AuthenticatedUser,
      minIntervalSeconds: Long,
      maxLiveByTier: Map[String, Int]
  ): Future[ConcurrencyCapResult] = {
    import ConcurrencyCapResult._
    val ownerUuid = UUID.fromString(owner.id.value)
    val action: DBIO[ConcurrencyCapResult] =
      keyShareOwnerAction(pipelineId).flatMap {
        case None                                    => DBIO.successful(PipelineGone)
        case Some(rowOwner) if rowOwner != ownerUuid => DBIO.successful(NotAuthorized)
        case Some(_) =>
          for {
            _        <- concurrencyLockAction(owner.id.value)
            open     <- runsTable.filter(r => r.pipelineId === pipelineId.value && r.completedAt.isEmpty).exists.result
            admitted <- if (open) DBIO.successful(false) else withinLiveLimitAction(pipelineId, owner.id.value, minIntervalSeconds, maxLiveByTier)
            result   <- if (admitted)
                          insertRunRowAction(runId, pipelineId, startedAt, LiveTriggerSource, None, Some(owner.id.value)).map(_ => Inserted: ConcurrencyCapResult)
                        else DBIO.successful(CapExceeded: ConcurrencyCapResult)
          } yield result
      }
    ctx.withUserContext(owner.id.value)(action)
  }

  /** Whether the pipeline's schedule holds one of its owner's live places. `substring` reads the seconds of an
    * expression the generated column already matched as `<digits>s`. */
  private def withinLiveLimitAction(pipelineId: PipelineId, ownerId: String, minIntervalSeconds: Long, maxLiveByTier: Map[String, Int]): DBIO[Boolean] =
    sql"""SELECT u.tier, (
            SELECT count(*) FROM pipeline_schedules o JOIN pipelines op ON op.id = o.pipeline_id
            WHERE op.owner_id = p.owner_id AND o.enabled AND o.is_live AND (o.created_at, o.id) < (s.created_at, s.id)
          )
          FROM pipeline_schedules s
          JOIN pipelines p ON p.id = s.pipeline_id
          JOIN users u ON u.id = p.owner_id
          WHERE s.pipeline_id = ${pipelineId.value} AND p.owner_id = $ownerId::uuid AND s.enabled AND s.is_live
            AND substring(s.expression from '^[0-9]+')::int >= ${minIntervalSeconds.toInt}"""
      .as[(String, Int)].headOption.map(_.exists { case (tier, older) => older < maxLiveByTier.getOrElse(tier, 0) })

  /** Keeps the [[LiveRunsKept]] newest live runs and the [[LiveFailedRunsKept]] newest failed live runs of the pipeline.
    * An open run is never deleted. Other runs are neither counted nor touched. */
  def deleteOldLiveRunsInternal(pipelineId: PipelineId): Future[Unit] = {
    val live = runsTable.filter(r => r.pipelineId === pipelineId.value && r.triggerSource === LiveTriggerSource)
    val newest = live.sortBy(r => (r.startedAt.desc, r.id.desc)).take(LiveRunsKept).map(_.id)
    val newestFailed = live.filter(_.status === "failed").sortBy(r => (r.startedAt.desc, r.id.desc)).take(LiveFailedRunsKept).map(_.id)
    ctx.withSystemContext(
      live.filter(r => r.completedAt.isDefined && !r.id.in(newest) && !r.id.in(newestFailed)).delete
    ).map(_ => ())
  }
}
