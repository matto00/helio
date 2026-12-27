package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.engine.JsonTextLength
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future

private[pipelines] trait NodeSnapshotOverwriteOps { self: NodeSnapshotRepository =>

  import NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}

  private val log = LoggerFactory.getLogger(classOf[NodeSnapshotRepository])

  /** Atomically replace the snapshot for `(pipelineId, nodeStepId)` with
   *  `rows`. Deletes all existing rows for that node first, then bulk-inserts
   *  the new ones inside a single transaction — the old snapshot survives any
   *  INSERT failure. An empty `rows` sequence clears the snapshot. */
  /** `explicitRootId` (HEL-913 design.md R12/5.8c) scopes a root-bound (`nodeStepId = None`)
   *  overwrite to ONE specific root, so writing root A's snapshot does not delete root B's --
   *  without it, both roots' rows match the bare `node_step_id IS NULL` predicate and
   *  "whichever root writes second wipes the other" (design.md R12's named bug). Defaulted to
   *  `None` (auto-resolve the pipeline's first/only root, exactly today's single-root behavior)
   *  so every pre-existing call site is unaffected; `PipelineRunService`'s multi-root-aware
   *  write path passes the target root explicitly. */
  def overwriteRows(
      pipelineId: String,
      nodeStepId: Option[String],
      rows: Seq[JsObject],
      explicitRootId: Option[String],
      guard: Option[DBIO[Unit]] = None
  ): Future[Unit] =
    ctx.withSystemContext(overwriteRowsAction(pipelineId, nodeStepId, rows, explicitRootId, guard))

  /** HEL-2272 (design.md D3): the write of BOTH production writers (the run's success chain and the Output backfill), which
   *  use no other (`NodeSnapshotWriterGuardSpec`). In one transaction: `guard` first (it takes the pipeline row
   *  `FOR KEY SHARE`, which a delete's `FOR UPDATE` conflicts with), then the ids of the Outputs on the node NOW. With none,
   *  nothing is written (rows of a node no Output is on are unreadable); otherwise the rows are replaced and `andThen` gets
   *  those ids, so it links history to Outputs that still exist. Returns the ids, empty when nothing was written.
   *  A call that names neither a step nor a root names no Output and writes nothing: an Output has exactly one of the two,
   *  and the replace would delete the rows of every root. */
  def replaceForOutputs(
      pipelineId: String,
      nodeStepId: Option[String],
      rows: Seq[JsObject],
      explicitRootId: Option[String],
      guard: Option[DBIO[Unit]],
      andThen: Set[String] => DBIO[Unit] = _ => DBIO.successful(())
  ): Future[Set[String]] = {
    // Each node kind names its own column, so each read can use that column's index.
    val outputIds = (nodeStepId, explicitRootId) match {
      case (Some(stepId), _) => sql"SELECT id FROM outputs WHERE pipeline_id = $pipelineId AND node_step_id = $stepId".as[String]
      case (None, Some(rid)) => sql"SELECT id FROM outputs WHERE pipeline_id = $pipelineId AND node_step_id IS NULL AND root_id = $rid".as[String]
      case (None, None)      => DBIO.successful(Vector.empty[String])
    }
    val action = guard.getOrElse(DBIO.successful(())).andThen(outputIds).flatMap { found =>
      val ids = found.toSet
      if (ids.isEmpty) {
        log.info(s"HEL-2272: no Output is on node ${nodeStepId.orElse(explicitRootId).getOrElse("(root)")} of pipeline $pipelineId any more; its rows are not written")
        DBIO.successful(ids)
      } else overwriteRowsAction(pipelineId, nodeStepId, rows, explicitRootId).andThen(andThen(ids)).map(_ => ids)
    }
    ctx.withSystemContext(action)
  }

  /** `overwriteRows` plus `andThen` (HEL-1271: the per-Output history insert) in ONE transaction,
   *  so a failing `andThen` rolls back the replace. Run as two separate `withSystemContext` calls
   *  this would silently commit the replace first -- `withSystemContext` already wraps each call in
   *  its own transaction, so a bare `.transactionally` here would be a no-op, not the guarantee. */
  def overwriteRowsWith(
      pipelineId: String,
      nodeStepId: Option[String],
      rows: Seq[JsObject],
      explicitRootId: Option[String],
      andThen: DBIO[Unit],
      guard: Option[DBIO[Unit]] = None
  ): Future[Unit] =
    ctx.withSystemContext(overwriteRowsAction(pipelineId, nodeStepId, rows, explicitRootId, guard).andThen(andThen))

  /** Split `rows` into insert batches without rendering anything: a batch closes at `SnapshotInsertBatchSize` rows, or when the next row
   *  would take its exact rendered length past `maxChars`; a batch always holds at least one row. Each entry keeps the row's index. */
  private[persistence] def batchesOf(rows: Seq[JsObject], maxChars: Long): Iterator[Vector[(JsObject, Int)]] = {
    val out     = Vector.newBuilder[Vector[(JsObject, Int)]]
    var current = Vector.newBuilder[(JsObject, Int)]
    var count   = 0
    var chars   = 0L
    rows.iterator.zipWithIndex.foreach { case (row, idx) =>
      val len = JsonTextLength.chars(row)
      if (count > 0 && (count >= SnapshotInsertBatchSize || chars + len > maxChars)) {
        out += current.result(); current = Vector.newBuilder; count = 0; chars = 0L
      }
      current += ((row, idx)); count += 1; chars += len
    }
    if (count > 0) out += current.result()
    out.result().iterator
  }

  /** The replace as a composable `DBIO` (unchanged SQL); runs nothing by itself. `guard` runs as the transaction's FIRST
   *  action, so a failing guard rolls back having written nothing. HEL-2265: a write of a pipeline that can be deleted
   *  meanwhile needs a guard that takes the pipeline row `FOR KEY SHARE` (the success chain's `runGuardAction`, the
   *  backfill's `requireLockedAction`), or its rows can outlive the pipeline; `None` takes no lock. */
  def overwriteRowsAction(
      pipelineId: String,
      nodeStepId: Option[String],
      rows: Seq[JsObject],
      explicitRootId: Option[String],
      guard: Option[DBIO[Unit]] = None
  ): DBIO[Unit] = overwriteRowsActionRendering(pipelineId, nodeStepId, rows, explicitRootId, guard, _.compactPrint)
}
