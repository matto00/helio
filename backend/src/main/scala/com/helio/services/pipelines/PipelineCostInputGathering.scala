package com.helio.services.pipelines

import com.helio.domain.engine.PipelineCostEstimator
import com.helio.domain.model.{CsvSource, DataSource, DataSourceId, DataSourceKind, ImageSource, PdfSource, PipelineId, PipelineStep, SqlSource, TextSource, WebhookSource}
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1093 (design.md Decision 2a — design-gate round 1 fix): the ACL-*insensitive* half of
 *  `PipelineService.analyze`'s `CostInput` gathering (root-list resolution, per-root
 *  dataset-row-count lookup, `CostInput` assembly), factored out so `AutoRunTriggerService` can
 *  reuse it WITHOUT also reusing `analyze`'s ACL-*sensitive* root resolution
 *  (`dataSourceRepo.findByIdOwned`, scoped to the REQUESTING user). That resolution is safe in
 *  `analyze` only because its caller has already passed a pipeline-level ACL check — the auto-run
 *  trigger's caller is the dataset WRITER, who is only guaranteed to own the one `DataSourceId`
 *  they wrote to, not necessarily every other root on a multi-root pipeline reading it. Reusing
 *  `findByIdOwned` against the writer would resolve every co-root the writer doesn't own to
 *  `None` -> `unclassified-source` -> wrongly deny an otherwise-eligible pipeline on every write
 *  (`skeptic-design-1.md`, round 1 REFUTE).
 *
 *  The fix: root-to-`DataSource` resolution is supplied by the CALLER as `resolveRoot`, exactly
 *  like `PipelineRunSupport.resolveAllRootDataSourcesInternal` already does for the run-execution
 *  path (same file family, `dataSourceRepo.findByIdInternal`, privileged) —
 *  `PipelineService.analyze` passes `dsId => dataSourceRepo.findByIdOwned(dsId, user)` (unchanged
 *  behavior), `AutoRunTriggerService` passes `dsId => dataSourceRepo.findByIdInternal(dsId)`
 *  (privileged, matching `resolveAllRootDataSourcesInternal`'s own precedent for "the caller's ACL
 *  is irrelevant; the pipeline's own definition is what's being resolved"). */
final class PipelineCostInputGathering(
    pipelineRepo: PipelineRepository,
    dataSourceRepo: DataSourceRepository
)(implicit ec: ExecutionContext) {

  def gather(
      pipelineId: PipelineId,
      enabledSteps: Vector[PipelineStep],
      lastRunRowCount: Option[Long],
      resolveRoot: DataSourceId => Future[Option[DataSource]]
  ): Future[PipelineCostEstimator.CostInput] =
    pipelineRepo.listRootDataSourceIdsInternal(pipelineId).flatMap { rootDataSourceIds =>
      Future.traverse(rootDataSourceIds) { case (rootId, dsId) =>
        resolveRoot(dsId).map(dsOpt => (rootId.value, dsOpt))
      }.flatMap { rootDsOpts =>
        val datasetRootIds = rootDsOpts.collect { case (_, Some(ds)) if ds.kind == DataSourceKind.Dataset => ds.id }
        val webhookRootIds = rootDsOpts.collect { case (_, Some(ds)) if PipelineCostInputGathering.keepsRows(ds) => ds.id.value }.toSet
        val secondaryOf = enabledSteps.flatMap(s => BilledNodeReads.secondarySourceIdOf(s).map(s.id.value -> _)).toMap
        dataSourceRepo.countDatasetRows(datasetRootIds).zip(dataSourceRepo.webhookRowCounts(webhookRootIds))
          .zip(BilledNodeReads.billedAmong(secondaryOf.values.toVector, dataSourceRepo)).map {
          case ((datasetRowCounts, webhookRowCounts), billedSecondaries) =>
            val costRoots = rootDsOpts.map { case (rid, dsOpt) =>
              PipelineCostEstimator.RootCost(
                rootId          = rid,
                kind            = dsOpt.map(_.kind),
                hasSourceUrl    = dsOpt.exists(PipelineCostInputGathering.hasSourceUrl),
                datasetRowCount = dsOpt.flatMap { ds =>
                  if (ds.kind == DataSourceKind.Dataset) datasetRowCounts.get(ds.id)
                  // A webhook source that has received nothing holds no rows; that is a known count, not a missing one.
                  else if (ds.kind == DataSourceKind.Webhook) Some(webhookRowCounts.getOrElse(ds.id.value, 0L))
                  // HEL-2279: an incremental SQL source that stores nothing yet may read its database, so its count stays unknown.
                  else if (PipelineCostInputGathering.keepsRows(ds)) webhookRowCounts.get(ds.id.value)
                  else None
                }
              )
            }
            val costSteps = enabledSteps.map { s =>
              PipelineCostEstimator.StepInput(s.id.value, s.kind, readsBilledSource = secondaryOf.get(s.id.value).exists(billedSecondaries))
            }
            PipelineCostEstimator.CostInput(costSteps, costRoots, lastRunRowCount)
        }
      }
    }
}

object PipelineCostInputGathering {

  /** Whether the source's rows are in the store of accumulated rows (HEL-606, HEL-2279). */
  def keepsRows(source: DataSource): Boolean = source match {
    case _: WebhookSource => true
    case s: SqlSource     => s.config.incremental
    case _                => false
  }

  /** HEL-1092: `hasSourceUrl` is per-kind since `sourceUrl` lives on each source's typed config,
   *  not a common `DataSource` accessor -- rest_api/sql have no such field and always classify
   *  `remote-fetch` unconditionally (design.md D3 of HEL-1092). Moved here from
   *  `PipelineService` (HEL-1093 design.md Decision 2a) so both `analyze` and the auto-run
   *  trigger path use the same implementation. */
  def hasSourceUrl(source: DataSource): Boolean = source match {
    case s: CsvSource   => s.config.sourceUrl.isDefined
    case s: TextSource  => s.config.sourceUrl.isDefined
    case s: PdfSource   => s.config.sourceUrl.isDefined
    case s: ImageSource => s.config.sourceUrl.isDefined
    case _              => false
  }
}
