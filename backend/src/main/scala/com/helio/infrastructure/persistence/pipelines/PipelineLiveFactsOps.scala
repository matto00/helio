package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.PipelineId
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** The row figures of a pipeline's last successful run: its result count and its step counts as stored JSON. */
final case class SucceededRunRows(rowCount: Option[Long], stepRowCounts: Option[String])

/** HEL-2258 D6/D9: what the live rules read and write on a pipeline. System context: the callers are background work, or
 *  have already admitted the caller to the pipeline. */
private[pipelines] trait PipelineLiveFactsOps { self: PipelineRepository =>

  def hasEnabledLiveScheduleInternal(id: PipelineId): Future[Boolean] =
    ctx.withSystemContext(
      sql"SELECT EXISTS (SELECT 1 FROM pipeline_schedules WHERE pipeline_id = ${id.value} AND enabled AND is_live)".as[Boolean].head
    )

  /** `pipelines.last_run_max_rows`; `None` = not recorded yet. */
  def findMaxRowsInternal(id: PipelineId): Future[Option[Long]] =
    ctx.withSystemContext(
      sql"SELECT last_run_max_rows FROM pipelines WHERE id = ${id.value}".as[Option[Long]].headOption
    ).map(_.flatten)

  /** The bytes all saved rows of the pipeline take, as stored (D17): a long value is counted compressed, as it lies in the
   *  table and as the database log carries it. Privileged pool: `node_snapshots` has forced row-level security, so on the
   *  app pool the sum would be empty and every limit would pass. */
  def savedRowBytesInternal(id: PipelineId): Future[Long] =
    ctx.withSystemContext(
      sql"SELECT coalesce(sum(pg_column_size(data)), 0) FROM node_snapshots WHERE pipeline_id = ${id.value}".as[Long].head
    )

  /** The newest succeeded real run that is still in the history (`pipelines.last_run_*` is emptied by a failed run). */
  def findNewestSucceededRunRowsInternal(id: PipelineId): Future[Option[SucceededRunRows]] =
    ctx.withSystemContext(
      sql"""SELECT row_count, step_row_counts::text FROM pipeline_runs
            WHERE pipeline_id = ${id.value} AND status = 'succeeded'
            ORDER BY started_at DESC, id DESC LIMIT 1""".as[(Option[Long], Option[String])].headOption
    ).map(_.map { case (rows, steps) => SucceededRunRows(rows, steps) })

  /** A successful run writes its figure. A failed or blocked one (`succeeded = false`) may only raise it, and only past
   *  `raiseOnlyPast`. */
  def recordMaxRowsInternal(id: PipelineId, rows: Long, succeeded: Boolean, raiseOnlyPast: Long): Future[Unit] =
    if (succeeded)
      ctx.withSystemContext(sqlu"UPDATE pipelines SET last_run_max_rows = $rows WHERE id = ${id.value}").map(_ => ())
    else if (rows > raiseOnlyPast)
      ctx.withSystemContext(
        sqlu"UPDATE pipelines SET last_run_max_rows = GREATEST(COALESCE(last_run_max_rows, 0), $rows) WHERE id = ${id.value}"
      ).map(_ => ())
    else Future.unit
}
