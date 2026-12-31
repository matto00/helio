package com.helio.services.pipelines

import com.helio.domain.engine.LiveScheduleRules
import com.helio.domain.model.{DataSourceId, DataSourceKind, PipelineId, PipelineStep}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2258 D6: what [[LiveScheduleRules]] judges, read from the database. Privileged reads: the caller has admitted
 *  itself to the pipeline, or is the scheduler; only kinds and counts leave this class. */
final class LiveScheduleFacts(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository
)(implicit ec: ExecutionContext) {

  def reasons(pipelineId: PipelineId): Future[Vector[LiveScheduleRules.Reason]] = input(pipelineId).map(LiveScheduleRules.check)

  def input(pipelineId: PipelineId): Future[LiveScheduleRules.Input] =
    for {
      steps       <- pipelineStepRepo.listByPipelineInternal(pipelineId).map(_.filter(_.enabled))
      roots       <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId).map(_.map(_._2))
      rootKinds   <- kindsOf(roots)
      stepSources <- kindsOf(steps.flatMap(secondarySource))
      rows        <- maxRows(pipelineId, roots)
      // D17: the row limit is judged first, and the saved rows are only measured when it does not already refuse.
      bytes       <- if (rows.flatMap(LiveScheduleRules.rowReason).isDefined) Future.successful(0L)
                     else pipelineRepo.savedRowBytesInternal(pipelineId)
    } yield LiveScheduleRules.Input(steps.map(_.kind), rootKinds, stepSources, rows, bytes)

  /** The kinds of the sources that exist. A missing one reads nothing (its run fails on its own). */
  def kindsOf(sourceIds: Seq[DataSourceId]): Future[Seq[String]] =
    Future.traverse(sourceIds.distinct)(dataSourceRepo.findByIdForRunInternal).map(_.flatten.map(_.kind))

  private def secondarySource(step: PipelineStep): Option[DataSourceId] =
    BilledNodeReads.secondarySourceIdOf(step).filter(_.nonEmpty).map(DataSourceId(_))

  /** The stored figure, or -- while it is empty (a pipeline that has not run since V179) -- the largest of the newest
   *  succeeded run's counts and the rows its dataset and webhook roots hold. `None`: nothing is known until a run. */
  def maxRows(pipelineId: PipelineId, rootSourceIds: Seq[DataSourceId]): Future[Option[Long]] =
    pipelineRepo.findMaxRowsInternal(pipelineId).flatMap {
      case Some(recorded) => Future.successful(Some(recorded))
      case None =>
        for {
          run     <- pipelineRepo.findNewestSucceededRunRowsInternal(pipelineId)
          sources <- Future.traverse(rootSourceIds.distinct)(dataSourceRepo.findByIdForRunInternal).map(_.flatten)
          dataset <- dataSourceRepo.countDatasetRows(sources.filter(_.kind == DataSourceKind.Dataset).map(_.id).toVector)
          webhook <- dataSourceRepo.webhookRowCounts(sources.filter(PipelineCostInputGathering.keepsRows).map(_.id.value).toSet)
        } yield {
          val steps = run.flatMap(_.stepRowCounts).flatMap(PipelineStepRowCounts.parse).fold(Vector.empty[Long])(_.values.toVector)
          (run.flatMap(_.rowCount).toVector ++ steps ++ dataset.values.map(_.toLong) ++ webhook.values.map(_.toLong)).maxOption
        }
    }

  /** The row figure as stored now, without the fallback. */
  def recordedMaxRows(pipelineId: PipelineId): Future[Option[Long]] = pipelineRepo.findMaxRowsInternal(pipelineId)
}
