package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** A node whose rows are saved: exactly one of `nodeStepId` and `rootId`. */
final case class SnapshotNode(pipelineId: String, nodeStepId: Option[String], rootId: Option[String])

/** HEL-2276 D13: how large the tables behind some Outputs are, without reading their rows. System context: the caller
 *  asks `accessibleIds` which pipelines the user may see and weighs only those. */
private[pipelines] trait NodeSnapshotSizeOps { self: NodeSnapshotRepository =>

  /** The node each existing Output of `outputIds` is on. */
  def outputNodes(outputIds: Set[String]): Future[Map[String, SnapshotNode]] =
    if (outputIds.isEmpty) Future.successful(Map.empty)
    else {
      val ids: Seq[String] = outputIds.toSeq
      ctx.withSystemContext(
        sql"SELECT id, pipeline_id, node_step_id, root_id FROM outputs WHERE id = ANY($ids)"
          .as[(String, String, Option[String], Option[String])]
      ).map(_.map { case (id, pipeline, step, root) => id -> SnapshotNode(pipeline, step, root) }.toMap)
    }

  /** The saved rows of each node: its highest `row_index` plus 1 (every writer numbers from 0 without gaps), one
   *  backward index step a node. A node with no rows is absent. The two node kinds are separate branches, so each uses
   *  its partial index. */
  def savedRowCounts(nodes: Set[SnapshotNode]): Future[Map[SnapshotNode, Long]] =
    if (nodes.isEmpty) Future.successful(Map.empty)
    else {
      val (steps, roots) = nodes.toVector.partition(_.nodeStepId.isDefined)
      val stepPipelines: Seq[String] = steps.map(_.pipelineId)
      val stepIds: Seq[String]       = steps.flatMap(_.nodeStepId)
      val rootPipelines: Seq[String] = roots.map(_.pipelineId)
      val rootIds: Seq[String]       = roots.map(_.rootId.orNull)
      val query =
        sql"""SELECT n.pipeline_id, n.step_id, NULL::text, (
                SELECT s.row_index FROM node_snapshots s
                WHERE s.pipeline_id = n.pipeline_id AND s.node_step_id = n.step_id
                ORDER BY s.row_index DESC LIMIT 1)
              FROM unnest($stepPipelines::text[], $stepIds::text[]) AS n(pipeline_id, step_id)
              UNION ALL
              SELECT n.pipeline_id, NULL::text, n.root_id, (
                SELECT s.row_index FROM node_snapshots s
                WHERE s.pipeline_id = n.pipeline_id AND s.node_step_id IS NULL AND s.root_id = n.root_id
                ORDER BY s.row_index DESC LIMIT 1)
              FROM unnest($rootPipelines::text[], $rootIds::text[]) AS n(pipeline_id, root_id)"""
      ctx.withSystemContext(query.as[(String, Option[String], Option[String], Option[Int])]).map(_.collect {
        case (pipeline, step, root, Some(highest)) => SnapshotNode(pipeline, step, root) -> (highest + 1L)
      }.toMap)
    }
}
