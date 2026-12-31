package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.engine.{JsonTextLength, RunLimits}
import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future

private[pipelines] trait NodeSnapshotOverwriteOps { self: NodeSnapshotRepository =>

  private val log = LoggerFactory.getLogger(classOf[NodeSnapshotRepository])

  private[persistence] val SnapshotInsertBatchSize = 200

  /** HEL-1679 (design.md D2): a batch also closes once its rendered JSON text would pass this many characters (at least one row per batch), so a
   *  node of few, very wide rows is not rendered in one go. Never more than a row the run limit lets through (`RunLimits.MaxRowRenderChars`). */
  private[persistence] val SnapshotBatchMaxChars: Long = math.min(1048576L, RunLimits.MaxRowRenderChars)

  /** Atomically replace the snapshot for `(pipelineId, nodeStepId)` with
   *  `rows`: afterwards the node's rows are exactly `rows`, numbered from 0. Only what differs is written (HEL-2258 D14).
   *  The old snapshot survives any failure. An empty `rows` sequence clears the snapshot. */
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

  /** The replace as a composable `DBIO`; runs nothing by itself. `guard` runs as the transaction's FIRST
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

  /** [[overwriteRowsAction]] with the row-to-JSON-text step injectable, so a spec can observe WHEN each row is rendered (design.md cycle 4:
   *  the text of a node must be built one batch at a time, never all at once). Production always passes `_.compactPrint`.
   *
   *  HEL-2258 D14, in this order: take the node's version row `FOR UPDATE`, so two writers of one node follow each other
   *  and neither mixes its rows into the other's; delete the rows from `row_index = rows.size` up; then, batch by batch,
   *  update the rows whose stored text differs and insert the missing ones. The version is raised only if something was
   *  written. A call that names neither a step nor a root deletes and inserts everything, as before. */
  private[persistence] def overwriteRowsActionRendering(
      pipelineId: String,
      nodeStepId: Option[String],
      rows: Seq[JsObject],
      explicitRootId: Option[String],
      guard: Option[DBIO[Unit]],
      render: JsObject => String
  ): DBIO[Unit] = {
    val node      = nodeFilterFragment(nodeStepId, explicitRootId)
    val keptBelow = if (nodeStepId.isDefined || explicitRootId.isDefined) rows.size else 0
    // HEL-913: a root-bound (`nodeStepId = None`) snapshot row needs `root_id` set (V98's
    // CHECK `(node_step_id IS NULL) <> (root_id IS NULL)`).
    val rootIdAction: DBIO[Option[String]] = (nodeStepId, explicitRootId) match {
      case (Some(_), _)      => DBIO.successful(None)
      case (None, Some(rid)) => DBIO.successful(Some(rid))
      case (None, None)      => sql"SELECT id FROM pipeline_roots WHERE pipeline_id = $pipelineId ORDER BY position LIMIT 1".as[String].headOption
    }
    val action = rootIdAction.flatMap { rootIdOpt =>
      // HEL-1660: each batch's JSON text is built only when the batch runs, inside the same transaction, so the write holds one batch of
      // `compactPrint` strings at a time instead of a second full copy of the node's text (which the post-walk accounting cannot price).
      // HEL-2272 D4: ONE statement per batch, so a delete waiting on this transaction's pipeline-row lock waits for hundreds of
      // round trips at most, not one per row. A batch's indexes are contiguous, so `row_index` is the first one plus the ordinal.
      // The update and the insert are separate on purpose: `ON CONFLICT DO UPDATE` would lock, and so write log for, every
      // row it leaves alone. The stored TEXT is compared, since `jsonb` equality calls `1` and `1.0` equal.
      def writeBatch(batch: Seq[(JsObject, Int)]): DBIO[Int] = {
        val texts: Seq[String] = batch.map { case (row, _) => render(row) }
        val firstIndex         = batch.head._2
        val lastIndex          = batch.last._2
        sql"""WITH t AS (
                SELECT $firstIndex::int + u.ord::int - 1 AS idx, u.data::jsonb AS data
                FROM unnest($texts::text[]) WITH ORDINALITY AS u(data, ord)
              ), changed AS (
                UPDATE node_snapshots SET data = t.data FROM t
                WHERE pipeline_id = $pipelineId"""
          .concat(node)
          .concat(sql""" AND row_index BETWEEN $firstIndex AND $lastIndex AND row_index = t.idx
                  AND node_snapshots.data::text IS DISTINCT FROM t.data::text
                RETURNING 1
              ), added AS (
                INSERT INTO node_snapshots (pipeline_id, node_step_id, root_id, row_index, data)
                SELECT $pipelineId::text, $nodeStepId::text, $rootIdOpt::text, t.idx, t.data FROM t
                WHERE NOT EXISTS (SELECT 1 FROM node_snapshots WHERE pipeline_id = $pipelineId""")
          .concat(node)
          .concat(sql""" AND row_index = t.idx)
                RETURNING 1
              )
              SELECT (SELECT count(*) FROM changed) + (SELECT count(*) FROM added)""")
          .as[Int]
          .head
      }
      val deleteSurplus: DBIO[Int] =
        sql"DELETE FROM node_snapshots WHERE pipeline_id = $pipelineId".concat(node).concat(sql" AND row_index >= $keptBelow").asUpdate
      val start: DBIO[Int] = NodeSnapshotVersions.queue(pipelineId, nodeStepId, rootIdOpt).andThen(deleteSurplus)
      batchesOf(rows, SnapshotBatchMaxChars)
        .foldLeft(start) { (acc, batch) => acc.flatMap(written => writeBatch(batch).map(_ + written)) }
        .flatMap { written =>
          // HEL-2276 D13: in the rows' own transaction, so the new version commits with the new rows or not at all.
          if (written == 0) DBIO.successful(()) else NodeSnapshotVersions.raise(pipelineId, nodeStepId, rootIdOpt)
        }
    }
    guard.fold[DBIO[Unit]](action)(g => g.andThen(action)).transactionally
  }
}
