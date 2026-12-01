package com.helio.infrastructure.persistence.dashboards

import com.helio.domain.model.AuthenticatedUser
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.ExecutionContext

/** The covered editor-reachable write that asks the guard, for tests and logs. */
sealed trait DashboardWriteSite
object DashboardWriteSite {
  case object PanelPatch       extends DashboardWriteSite
  case object PanelDelete      extends DashboardWriteSite
  case object PanelDuplicate   extends DashboardWriteSite
  case object PanelBatchUpdate extends DashboardWriteSite
  case object PanelBatchCreate extends DashboardWriteSite
  case object ContentsReplace  extends DashboardWriteSite
  /** HEL-1898: dashboard PATCH and its `/update` alias, `DashboardFieldWriteOps.writeFields`, run as the dashboard owner. */
  case object DashboardPatch   extends DashboardWriteSite
  /** HEL-1898: `POST /api/dashboards/:id/auto-layout`, the same `writeFields`. */
  case object AutoLayout       extends DashboardWriteSite
  /** HEL-1898: a form submit's append, run as the form owner under the dataset lock. */
  case object FormSubmit       extends DashboardWriteSite
}

/** HEL-1889: the one seam every covered privileged dashboard write passes through, inside its own transaction, after any
 *  lock it already takes and before its first row change. A repository takes it as a constructor parameter defaulting to
 *  [[DashboardWriteGuard.Enforced]], so a test can run a racer at exactly the point the check happens. */
trait DashboardWriteGuard {
  def require(site: DashboardWriteSite, dashboardId: String, actor: AuthenticatedUser)(implicit ec: ExecutionContext): DBIO[Unit]
}

object DashboardWriteGuard {
  /** Production: fails the transaction with `DashboardWriteAccessRevoked` unless `actor` still owns the dashboard or holds an editor grant. */
  object Enforced extends DashboardWriteGuard {
    def require(site: DashboardWriteSite, dashboardId: String, actor: AuthenticatedUser)(implicit ec: ExecutionContext): DBIO[Unit] =
      site match {
        case DashboardWriteSite.PanelPatch | DashboardWriteSite.PanelDelete | DashboardWriteSite.PanelDuplicate |
             DashboardWriteSite.PanelBatchUpdate | DashboardWriteSite.PanelBatchCreate | DashboardWriteSite.ContentsReplace =>
          DashboardWriteAccess.requireAction(dashboardId, actor)
        case DashboardWriteSite.DashboardPatch | DashboardWriteSite.AutoLayout | DashboardWriteSite.FormSubmit =>
          DashboardWriteAccess.requireActionDefiner(dashboardId, actor)
      }
  }
}
