package com.helio.infrastructure.persistence.account

import com.helio.domain.model.{DashboardId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.PanelRowLocks
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-562 D7: the user's own rows, read and deleted AS THE USER (`withUserContext`) and ALSO with an explicit owner
 *  predicate. RLS is the second guard only: it is one because no grant TO the user is left (see the hand-over step). */
class AccountOwnedRowsRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  private def asUser[A](userId: UserId)(action: DBIO[A]): Future[A] = ctx.withUserContext(userId.value)(action)

  def dashboardIds(userId: UserId): Future[Seq[String]] = {
    val uid = userId.value
    asUser(userId)(sql"SELECT id FROM dashboards WHERE owner_id = $uid::uuid ORDER BY id".as[String])
  }

  /** One dashboard with its panels, zoom, links and filing (cascade) and its sharing grants. */
  def deleteDashboard(userId: UserId, id: DashboardId): Future[Unit] = {
    val (uid, dashboard) = (userId.value, id.value)
    asUser(userId)(
      for {
        _ <- PanelRowLocks.lockForDeletion(dashboards = Seq(dashboard))
        _ <- sqlu"DELETE FROM resource_permissions WHERE resource_type = 'dashboard' AND resource_id = $dashboard"
        _ <- sqlu"DELETE FROM dashboards WHERE id = $dashboard AND owner_id = $uid::uuid"
      } yield ()
    )
  }

  /** Composed into the pipeline's own delete transaction, while the pipeline still exists (the delete policy asks). */
  def deletePipelineGrants(pipelineId: String): DBIO[Unit] =
    sqlu"DELETE FROM resource_permissions WHERE resource_type = 'pipeline' AND resource_id = $pipelineId".map(_ => ())

  def pipelineIds(userId: UserId): Future[Seq[String]] = {
    val uid = userId.value
    asUser(userId)(sql"SELECT id FROM pipelines WHERE owner_id = $uid::uuid ORDER BY id".as[String])
  }

  def deleteSchedules(userId: UserId): Future[Unit] = {
    val uid = userId.value
    asUser(userId)(
      for {
        _ <- sqlu"DELETE FROM pipeline_schedules WHERE pipeline_id IN (SELECT id FROM pipelines WHERE owner_id = $uid::uuid)"
        _ <- sqlu"DELETE FROM pipeline_auto_run_debounce WHERE pipeline_id IN (SELECT id FROM pipelines WHERE owner_id = $uid::uuid)"
      } yield ()
    )
  }

  def sourceIds(userId: UserId): Future[Seq[String]] = {
    val uid = userId.value
    asUser(userId)(sql"SELECT id FROM data_sources WHERE owner_id = $uid::uuid ORDER BY id".as[String])
  }

  /** The stored objects one source owns: its file, and the files uploaded into its rows through a form. */
  def sourceFileKeys(userId: UserId, sourceId: String): Future[Seq[String]] = {
    val uid = userId.value
    asUser(userId)(
      sql"""SELECT COALESCE(NULLIF(config ->> 'path', ''), NULLIF(config ->> 'filePath', ''))
              FROM data_sources WHERE id = $sourceId AND owner_id = $uid::uuid AND source_type IN ('csv', 'text', 'pdf', 'image')
            UNION
            SELECT v #>> '{}' FROM dataset_rows r
              JOIN data_sources s ON s.id = r.data_source_id
              CROSS JOIN LATERAL jsonb_path_query(r.data, 'lax $$.**.storageKey') AS v
              WHERE s.id = $sourceId AND s.owner_id = $uid::uuid AND jsonb_typeof(v) = 'string'
                AND (v #>> '{}') ~ '^form-uploads/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\.[a-z0-9]{1,16}$$'"""
        .as[Option[String]]
    ).map(_.flatten)
  }

  def connectorIds(userId: UserId): Future[Seq[String]] = {
    val uid = userId.value
    asUser(userId)(sql"SELECT id::text FROM connectors WHERE owner_id = $uid::uuid ORDER BY id".as[String])
  }

  /** What is left after the connectors: every credential of the user (source keys, grant tokens, signing secrets). */
  def deleteCredentials(userId: UserId): Future[Unit] = {
    val uid = userId.value
    asUser(userId)(sqlu"DELETE FROM connector_credentials WHERE user_id = $uid::uuid").map(_ => ())
  }

  def deleteAlerts(userId: UserId): Future[Unit] = {
    val uid = userId.value
    asUser(userId)(
      for {
        _ <- sqlu"DELETE FROM alert_events WHERE owner_id = $uid::uuid"
        _ <- sqlu"DELETE FROM alert_rules WHERE owner_id = $uid::uuid"
      } yield ()
    )
  }

  /** (id, storage key) of every image upload. */
  def imageUploads(userId: UserId): Future[Seq[(String, String)]] = {
    val uid = userId.value
    asUser(userId)(sql"SELECT id, storage_key FROM image_uploads WHERE owner_id = $uid::uuid ORDER BY id".as[(String, String)])
  }

  def deleteImageUpload(userId: UserId, id: String): Future[Unit] = {
    val uid = userId.value
    asUser(userId)(sqlu"DELETE FROM image_uploads WHERE id = $id AND owner_id = $uid::uuid").map(_ => ())
  }

  /** (id, transcript key) of every assistant conversation. */
  def conversations(userId: UserId): Future[Seq[(String, String)]] = {
    val uid = userId.value
    asUser(userId)(sql"SELECT id, gcs_body_ref FROM assistant_conversations WHERE owner_id = $uid::uuid ORDER BY id".as[(String, String)])
  }

  def deleteConversation(userId: UserId, id: String): Future[Unit] = {
    val uid = userId.value
    asUser(userId)(sqlu"DELETE FROM assistant_conversations WHERE id = $id AND owner_id = $uid::uuid").map(_ => ())
  }

  def deleteRecords(userId: UserId): Future[Unit] = {
    val uid = userId.value
    asUser(userId)(
      for {
        _ <- sqlu"DELETE FROM authoring_conversations WHERE owner_id = $uid::uuid"
        _ <- sqlu"DELETE FROM patch_set_applications WHERE owner_id = $uid::uuid"
        _ <- sqlu"DELETE FROM assistant_daily_usage WHERE user_id = $uid::uuid"
        _ <- sqlu"DELETE FROM invite_codes WHERE user_id = $uid::uuid"
      } yield ()
    )
  }
}
