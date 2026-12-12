package com.helio.testsupport

import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2077: seeds shared by the pipeline-list specs. A pipeline is always seeded with its own data source and root,
 *  because the list's summary read inner-joins them; `grantee` rows go into `resource_permissions`. */
object SharedPipelineSeeds {
  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  /** One pipeline (+ source + root) owned by `owner`; returns the pipeline id. */
  def pipeline(db: JdbcBackend.Database, owner: String, name: String, secondsAgo: Int = 0): String = {
    val src = UUID.randomUUID().toString
    val pid = UUID.randomUUID().toString
    // The root id differs from the pipeline id, so a client that confuses the two fails the seam test (read it with `rootOf`).
    val rid = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($src, ${s"src-$name"}, 'dataset', '{}', $owner::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at)
             VALUES ($pid, $name, $owner::uuid, now(), now() - make_interval(secs => $secondsAgo))""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($rid, $pid, $src, 0)"""
    )))
    pid
  }

  /** The id of the (single) root `pipeline` seeded for `pipelineId`. */
  def rootOf(db: JdbcBackend.Database, pipelineId: String): String =
    await(db.run(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = $pipelineId".as[String].head))

  def grant(db: JdbcBackend.Database, pipelineId: String, grantee: Option[String], role: String): Unit =
    await(db.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('pipeline', $pipelineId, ${grantee}::uuid, $role, now())"""
    ))

  def revoke(db: JdbcBackend.Database, pipelineId: String, grantee: String): Unit =
    await(db.run(
      sqlu"""DELETE FROM resource_permissions
             WHERE resource_type = 'pipeline' AND resource_id = $pipelineId AND grantee_id = $grantee::uuid"""
    ))
}
