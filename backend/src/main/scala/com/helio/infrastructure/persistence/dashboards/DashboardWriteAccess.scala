package com.helio.infrastructure.persistence.dashboards

import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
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

/** The in-transaction owner-or-editor re-check for the editor-reachable privileged panel and contents writes, with explicit
 *  predicates (never RLS or the user GUC: it runs on the privileged connection). Same convention as
 *  `PipelineWriteAccess`: a plain read placed after the write's own locks; a revoke committing after it still lets that one
 *  write land (no `FOR SHARE`). A public grant never admits a write. */
object DashboardWriteAccess {

  private val dashboardsTable = TableQuery[DashboardRepository.DashboardTable]
  private val permTable       = TableQuery[ResourcePermissionRepository.ResourcePermissionTable]

  def currentAction(dashboardId: String, userId: String)(implicit ec: ExecutionContext): DBIO[DashboardAccess] = {
    val user = UUID.fromString(userId)
    dashboardsTable.filter(_.id === dashboardId).map(_.ownerId).result.headOption.flatMap {
      case None                         => DBIO.successful(DashboardAccess.DashboardGone)
      case Some(owner) if owner == user => DBIO.successful(DashboardAccess.Owner)
      case Some(_) =>
        permTable
          .filter(p => p.resourceType === "dashboard" && p.resourceId === dashboardId && p.granteeId === user)
          .map(_.role).result.headOption.flatMap {
            case Some("editor") => DBIO.successful(DashboardAccess.Editor)
            case Some(_)        => DBIO.successful(DashboardAccess.Viewer)
            case None =>
              permTable
                .filter(p => p.resourceType === "dashboard" && p.resourceId === dashboardId && p.granteeId.isEmpty && p.role === "viewer")
                .exists.result
                .map(public => if (public) DashboardAccess.NoAccessPublic else DashboardAccess.NoAccess)
          }
    }
  }

  /** HEL-1898: the same answer as [[currentAction]] through `helio_dashboard_write_access` (V150), a SECURITY DEFINER
   *  function that reads with row security off. For a write that runs on the app pool as ANOTHER user (a dashboard field
   *  write as the dashboard's owner, a form submit as the form's owner), where a plain read could not see a third user's
   *  grant. `DashboardWriteAccessParitySpec` keeps the two implementations in step. */
  def currentActionDefiner(dashboardId: String, userId: String)(implicit ec: ExecutionContext): DBIO[DashboardAccess] =
    sql"SELECT helio_dashboard_write_access($dashboardId, $userId::uuid)".as[String].head.map {
      case "owner"            => DashboardAccess.Owner
      case "editor"           => DashboardAccess.Editor
      case "viewer"           => DashboardAccess.Viewer
      case "no_access_public" => DashboardAccess.NoAccessPublic
      case "no_access"        => DashboardAccess.NoAccess
      case "gone"             => DashboardAccess.DashboardGone
      case other              => throw new IllegalStateException(s"helio_dashboard_write_access returned an unknown answer: $other")
    }

  /** [[requireAction]] over [[currentActionDefiner]]. */
  def requireActionDefiner(dashboardId: String, actor: AuthenticatedUser)(implicit ec: ExecutionContext): DBIO[Unit] =
    currentActionDefiner(dashboardId, actor.id.value).flatMap(a =>
      if (a.mayWrite) DBIO.successful(()) else DBIO.failed(DashboardWriteAccessRevoked(a)))

  /** Fails the transaction with [[DashboardWriteAccessRevoked]] unless `actor` may still write `dashboardId`. */
  def requireAction(dashboardId: String, actor: AuthenticatedUser)(implicit ec: ExecutionContext): DBIO[Unit] =
    currentAction(dashboardId, actor.id.value).flatMap(a =>
      if (a.mayWrite) DBIO.successful(()) else DBIO.failed(DashboardWriteAccessRevoked(a)))
}
