package com.helio.infrastructure.persistence.dashboards

import com.helio.domain.model.AuthenticatedUser
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.ExecutionContext

/** What a user may do to a dashboard's panels and contents RIGHT NOW, read inside a write's own transaction. */
sealed trait DashboardAccess {
  def mayWrite: Boolean = this == DashboardAccess.Owner || this == DashboardAccess.Editor
}
object DashboardAccess {
  case object Owner          extends DashboardAccess
  case object Editor         extends DashboardAccess
  case object Viewer         extends DashboardAccess
  /** No named grant, but the dashboard carries a public viewer grant: admission shows the panel and then refuses the write. */
  case object NoAccessPublic extends DashboardAccess
  case object NoAccess       extends DashboardAccess
  case object DashboardGone  extends DashboardAccess
}

/** HEL-1889: a privileged (RLS-bypassing) dashboard write found, inside its transaction, that the acting user is no longer
 *  the dashboard's owner or an editor. The transaction rolls back (nothing is written); the service maps it to what its own
 *  admission would have answered had the revoke landed first. Extends `RuntimeException`, never `IllegalArgumentException`:
 *  `PanelService.update` turns the latter into a `400`. */
final case class DashboardWriteAccessRevoked(access: DashboardAccess) extends RuntimeException(s"dashboard write access revoked: $access")

/** The in-transaction owner-or-editor re-check shared by every covered dashboard write (panel and contents writes, dashboard
 *  field writes, form-submit append): one implementation, the SQL function `helio_dashboard_write_access` (V150), a SECURITY
 *  DEFINER function owned by `helio_privileged` that reads with row security off. Never RLS or the user GUC at the call
 *  site: a write that runs as ANOTHER user (a dashboard field write as the dashboard's owner, a form submit as the form's
 *  owner) could not see a third user's grant with a plain read, and the privileged panel and contents writes get the same
 *  answer from the same rule. Same convention as `PipelineWriteAccess`: a read placed after the write's own locks; a revoke
 *  committing after it still lets that one write land (no `FOR SHARE`). A public grant never admits a write. */
object DashboardWriteAccess {

  def currentAction(dashboardId: String, userId: String)(implicit ec: ExecutionContext): DBIO[DashboardAccess] =
    sql"SELECT helio_dashboard_write_access($dashboardId, $userId::uuid)".as[String].head.map {
      case "owner"            => DashboardAccess.Owner
      case "editor"           => DashboardAccess.Editor
      case "viewer"           => DashboardAccess.Viewer
      case "no_access_public" => DashboardAccess.NoAccessPublic
      case "no_access"        => DashboardAccess.NoAccess
      case "gone"             => DashboardAccess.DashboardGone
      case other              => throw new IllegalStateException(s"helio_dashboard_write_access returned an unknown answer: $other")
    }

  /** Fails the transaction with [[DashboardWriteAccessRevoked]] unless `actor` may still write `dashboardId`. */
  def requireAction(dashboardId: String, actor: AuthenticatedUser)(implicit ec: ExecutionContext): DBIO[Unit] =
    currentAction(dashboardId, actor.id.value).flatMap(a =>
      if (a.mayWrite) DBIO.successful(()) else DBIO.failed(DashboardWriteAccessRevoked(a)))
}
