package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.ExecutionContext

/** HEL-2265: the ONE way the application deletes pipelines. `node_snapshots` has no foreign key to `pipelines` (V94, V98),
 *  so nothing cascades: the saved rows go here, in the caller's transaction.
 *
 *  Order matters, twice:
 *  - the pipeline rows are locked `FOR UPDATE` BEFORE the saved rows go. A run or backfill write holds `FOR KEY SHARE`
 *    until it commits, so it is either finished (its rows are then seen and deleted) or waits and finds the pipeline gone;
 *  - the saved rows go BEFORE the pipeline row. The `node_snapshots` policies ask whether the caller can reach the
 *    pipeline, so once the row is gone the delete matches nothing and raises no error.
 *
 *  Only the LOCKED ids are used afterwards: the `node_snapshots` policy also admits viewer grantees, so a delete by a raw
 *  id would remove another owner's rows. `FOR UPDATE` applies the owner-only update policy; the explicit owner filter is
 *  the only guard on a connection that bypasses RLS. */
object PipelineDeletion {

  private val pipelinesTable = TableQuery[PipelineRepository.PipelineTable]

  /** Deletes those of `pipelineIds` that `ownerId` owns, with their saved rows; returns how many pipelines went. Runs
   *  nothing for an empty list. The caller supplies the transaction and takes its panel and pipeline locks first. */
  def deleteOwnedAction(pipelineIds: Seq[String], ownerId: UUID)(implicit ec: ExecutionContext): DBIO[Int] =
    if (pipelineIds.isEmpty) DBIO.successful(0)
    else
      pipelinesTable.filter(r => r.id.inSet(pipelineIds) && r.ownerId === ownerId).sortBy(_.id).map(_.id).forUpdate.result.flatMap { locked =>
        sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ANY($locked)" andThen
          pipelinesTable.filter(_.id.inSet(locked)).delete
      }
}
