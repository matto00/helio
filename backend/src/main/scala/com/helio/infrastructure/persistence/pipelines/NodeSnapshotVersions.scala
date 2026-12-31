package com.helio.infrastructure.persistence.pipelines

import slick.jdbc.PostgresProfile.api._

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import scala.concurrent.ExecutionContext

/** HEL-2276 D13: the version of one saved table (`node_snapshot_versions`), and the MARK a remembered answer about its
 *  rows is held under. A node is named by a step id, or else by a root id; with neither there is nothing to mark. */
private[persistence] object NodeSnapshotVersions {

  /** The version (none before a write by this release) and the id of the row with `row_index` 0 (none when empty).
   *  A full rewrite changes the id, a delete removes it, and a change in place raises the version. */
  final case class Mark(version: Option[String], firstRowId: Option[Long])

  /** HEL-2258: a mark as an opaque name for clients. A digest, because the row id is a sequence shared by everyone. */
  def name(mark: Mark): String = {
    val text = s"${mark.version.getOrElse("")}:${mark.firstRowId.getOrElse("")}"
    MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)).take(8).map("%02x".format(_)).mkString
  }

  /** HEL-2258 D14: makes the node's version row if it is missing and takes it `FOR UPDATE`, so that the writers of one
   *  node follow each other. Changes no version. */
  def queue(pipelineId: String, nodeStepId: Option[String], rootId: Option[String]): DBIO[Unit] =
    (nodeStepId, rootId) match {
      case (Some(step), _) =>
        DBIO.seq(
          sqlu"""INSERT INTO node_snapshot_versions (pipeline_id, node_step_id, version)
                 VALUES ($pipelineId, $step, gen_random_uuid())
                 ON CONFLICT (pipeline_id, node_step_id) WHERE node_step_id IS NOT NULL DO NOTHING""",
          sql"SELECT 1 FROM node_snapshot_versions WHERE pipeline_id = $pipelineId AND node_step_id = $step FOR UPDATE".as[Int])
      case (None, Some(root)) =>
        DBIO.seq(
          sqlu"""INSERT INTO node_snapshot_versions (pipeline_id, root_id, version)
                 VALUES ($pipelineId, $root, gen_random_uuid())
                 ON CONFLICT (pipeline_id, root_id) WHERE root_id IS NOT NULL DO NOTHING""",
          sql"SELECT 1 FROM node_snapshot_versions WHERE pipeline_id = $pipelineId AND root_id = $root FOR UPDATE".as[Int])
      case (None, None) => DBIO.successful(())
    }

  /** Gives the node a new version. Every transaction that changes `node_snapshots` rows calls it, once; a change in place
   *  that keeps the row ids is otherwise invisible to what was remembered. */
  def raise(pipelineId: String, nodeStepId: Option[String], rootId: Option[String]): DBIO[Unit] =
    (nodeStepId, rootId) match {
      case (Some(step), _) =>
        DBIO.seq(sqlu"""INSERT INTO node_snapshot_versions (pipeline_id, node_step_id, version)
                        VALUES ($pipelineId, $step, gen_random_uuid())
                        ON CONFLICT (pipeline_id, node_step_id) WHERE node_step_id IS NOT NULL
                        DO UPDATE SET version = EXCLUDED.version""")
      case (None, Some(root)) =>
        DBIO.seq(sqlu"""INSERT INTO node_snapshot_versions (pipeline_id, root_id, version)
                        VALUES ($pipelineId, $root, gen_random_uuid())
                        ON CONFLICT (pipeline_id, root_id) WHERE root_id IS NOT NULL
                        DO UPDATE SET version = EXCLUDED.version""")
      case (None, None) => DBIO.successful(())
    }

  /** Both halves of the mark in one statement; each node kind is its own query, so each uses its partial index. */
  def markOf(pipelineId: String, nodeStepId: Option[String], rootId: Option[String])(implicit ec: ExecutionContext): Option[DBIO[Mark]] = {
    val query = (nodeStepId, rootId) match {
      case (Some(step), _) =>
        Some(sql"""SELECT (SELECT version::text FROM node_snapshot_versions WHERE pipeline_id = $pipelineId AND node_step_id = $step),
                          (SELECT id FROM node_snapshots WHERE pipeline_id = $pipelineId AND node_step_id = $step AND row_index = 0)"""
          .as[(Option[String], Option[Long])].head)
      case (None, Some(root)) =>
        Some(sql"""SELECT (SELECT version::text FROM node_snapshot_versions WHERE pipeline_id = $pipelineId AND root_id = $root),
                          (SELECT id FROM node_snapshots WHERE pipeline_id = $pipelineId AND node_step_id IS NULL AND root_id = $root AND row_index = 0)"""
          .as[(Option[String], Option[Long])].head)
      case (None, None) => None
    }
    query.map(_.map { case (version, firstRowId) => Mark(version, firstRowId) })
  }
}
