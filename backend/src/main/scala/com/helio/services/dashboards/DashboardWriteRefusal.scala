package com.helio.services.dashboards

import com.helio.infrastructure.persistence.dashboards.DashboardAccess
import com.helio.services.ServiceError

/** HEL-1889: the answer a write refused INSIDE its transaction gives: what the route's own admission answers to the same
 *  caller once the grant change has landed. A viewer is `403` view-only; a public-dashboard caller with no named grant is
 *  "Dashboard not found" (admission shows them the panel, then `requireAccess` refuses); anything else is the route's
 *  first not-found, `notFound`. */
object DashboardWriteRefusal {
  def apply(access: DashboardAccess, notFound: String): ServiceError = access match {
    case DashboardAccess.Viewer         => ServiceError.Forbidden(DashboardAccessMessages.ViewOnly)
    case DashboardAccess.NoAccessPublic => ServiceError.NotFound("Dashboard not found")
    case _                              => ServiceError.NotFound(notFound)
  }
}
