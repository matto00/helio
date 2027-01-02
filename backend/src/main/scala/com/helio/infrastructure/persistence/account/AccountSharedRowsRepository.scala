package com.helio.infrastructure.persistence.account

import com.helio.domain.model.{DataSourceId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.infrastructure.persistence.pipelines.{LockSite, PipelineDefinitionLocks}
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** HEL-562 D7-D9: the job's work on rows that other users own. Every statement is privileged (it has to reach another
 *  owner's rows) and names the deleted user's id explicitly. */
class AccountSharedRowsRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  /** Grants TO the user again (every attempt, before any step deletes as the user), then D8: what the user made inside
   *  other people's things is handed to their owner. */
  def handOver(userId: UserId): Future[Unit] = {
    val uid = userId.value
    ctx.withSystemContext(
      for {
        _ <- sqlu"DELETE FROM resource_permissions WHERE grantee_id = $uid::uuid"
        _ <- sqlu"""UPDATE panels p SET owner_id = d.owner_id FROM dashboards d
                    WHERE p.dashboard_id = d.id AND p.owner_id = $uid::uuid AND d.owner_id <> $uid::uuid"""
        _ <- sqlu"""UPDATE panels p SET created_by = d.owner_id::text FROM dashboards d
                    WHERE p.dashboard_id = d.id AND p.created_by = $uid AND d.owner_id <> $uid::uuid"""
        _ <- sqlu"UPDATE dashboards SET created_by = owner_id::text WHERE created_by = $uid AND owner_id <> $uid::uuid"
        _ <- sqlu"""UPDATE outputs o SET owner_id = p.owner_id FROM pipelines p
                    WHERE o.pipeline_id = p.id AND o.owner_id = $uid::uuid AND p.owner_id <> $uid::uuid"""
      } yield ()
    )
  }

  /** Rows that old migrations kept by id, without a foreign key: they hold parts of the settings of the user's things. */
  def deleteOldSettings(userId: UserId): Future[Unit] = {
    val uid = userId.value
    ctx.withSystemContext(
      for {
        _ <- sqlu"""DELETE FROM hel1387_dropped_output_config_keys WHERE output_id IN
                      (SELECT o.id FROM outputs o JOIN pipelines p ON p.id = o.pipeline_id WHERE p.owner_id = $uid::uuid)"""
        _ <- sqlu"""DELETE FROM hel1410_migrated_output_formats WHERE output_id IN
                      (SELECT o.id FROM outputs o JOIN pipelines p ON p.id = o.pipeline_id WHERE p.owner_id = $uid::uuid)"""
        _ <- sqlu"""DELETE FROM hel904_dropped_field_mapping_slots WHERE panel_id IN
                      (SELECT n.id FROM panels n JOIN dashboards d ON d.id = n.dashboard_id WHERE d.owner_id = $uid::uuid)"""
      } yield ()
    )
  }

  /** (source id, other owner) for every pipeline of another user with a root on one of the user's sources. */
  def foreignRoots(userId: UserId): Future[Seq[(DataSourceId, UserId)]] = {
    val uid = userId.value
    ctx.withSystemContext(
      sql"""SELECT DISTINCT r.data_source_id, p.owner_id::text FROM pipeline_roots r
            JOIN data_sources s ON s.id = r.data_source_id JOIN pipelines p ON p.id = r.pipeline_id
            WHERE s.owner_id = $uid::uuid AND p.owner_id <> $uid::uuid ORDER BY 1, 2""".as[(String, String)]
    ).map(_.map { case (source, owner) => (DataSourceId(source), UserId(owner)) })
  }

  /** D9, one transaction per (source, owner): `owner`'s roots move to a new source of theirs that holds nothing of the
   *  deleted user and whose file never exists, so their next run fails and their saved rows stay. Locks in the order of
   *  [[PipelineDefinitionLocks]]: the source row, panels and dashboards, the rooted pipelines. */
  def replaceSource(userId: UserId, sourceId: DataSourceId, owner: UserId): Future[Unit] = {
    val (uid, source, other) = (userId.value, sourceId.value, owner.value)
    val placeholder          = UUID.randomUUID().toString
    val config               = s"""{"path":"removed-source/$placeholder.csv"}"""
    val locks: PipelineDefinitionLocks = PipelineDefinitionLocks.Enforced
    // Asked after the locks: another worker that listed the same pair may have moved the roots while this one waited.
    val stillRooted =
      sql"""SELECT EXISTS (SELECT 1 FROM pipeline_roots r JOIN pipelines p ON p.id = r.pipeline_id
                           WHERE r.data_source_id = $source AND p.owner_id = $other::uuid)""".as[Boolean].head
    val replace =
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($placeholder, 'Removed source', 'csv', $config::jsonb, $other::uuid, now(), now())""" andThen
        sqlu"""UPDATE pipeline_roots SET data_source_id = $placeholder
               WHERE data_source_id = $source AND pipeline_id IN (SELECT id FROM pipelines WHERE owner_id = $other::uuid)"""
          .map(_ => ())
    ctx.withSystemContext(
      sql"SELECT id FROM data_sources WHERE id = $source AND owner_id = $uid::uuid FOR UPDATE".as[String].headOption.flatMap {
        case None => DBIO.successful(())
        case Some(_) =>
          PanelRowLocks.lockForDeletion(dataSources = Seq(source)) andThen
            locks.lockPipelinesRootedOn(LockSite.SourceDelete, Nil, Seq(source)) andThen
            stillRooted.flatMap(rooted => if (rooted) replace else DBIO.successful(()))
      }
    )
  }
}
