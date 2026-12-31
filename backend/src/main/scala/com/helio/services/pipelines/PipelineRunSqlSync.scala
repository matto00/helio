package com.helio.services.pipelines

import com.helio.domain.connectors.{ClaimBudget, SourceRowsPool, SqlRowsClaim}
import com.helio.domain.model.{DataSource, DataSourceId, PipelineStep, SqlSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.SqlSyncService

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2279 D2: the syncs of one REAL run, before its walk: every incremental SQL source the roots or an enabled step's second
 *  input read, each once, one after the other. A preview, dry run or backfill never comes here. */
private[pipelines] final class PipelineRunSqlSync(dataSourceRepo: DataSourceRepository, syncs: SqlSyncService)(
    implicit ec: ExecutionContext
) {

  /** A sync waits for memory only within `budget`, the run's own. */
  def beforeWalk(roots: Vector[DataSource], steps: Vector[PipelineStep], budget: ClaimBudget): Future[Unit] = {
    val rootIds = roots.map(_.id)
    // Privileged, as the walk resolves a second source: the pipeline's ACL is the gate. A missing one fails the walk.
    val secondary = steps.filter(_.enabled).flatMap(BilledNodeReads.secondarySourceIdOf).filter(_.nonEmpty).distinct
      .map(DataSourceId(_)).filterNot(rootIds.contains)
    Future.traverse(secondary)(dataSourceRepo.findByIdInternal).flatMap { found =>
      val incremental = (roots ++ found.flatten).distinctBy(_.id).collect { case s: SqlSource if s.config.incremental => s }
      val claim       = SqlRowsClaim(SourceRowsPool.shared, () => budget)
      incremental.foldLeft(Future.unit)((done, source) => done.flatMap(_ => syncs.sync(source, claim)))
    }
  }
}
