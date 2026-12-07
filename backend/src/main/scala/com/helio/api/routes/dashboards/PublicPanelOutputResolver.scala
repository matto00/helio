package com.helio.api.routes.dashboards

import com.helio.domain.model._
import com.helio.domain.panels.OutputPanel
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.services.ServiceError

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1291: the panel-belongs-to-dashboard -> bound-Output resolution shared by every public
 *  panel-scoped route (`rows` has its own degrade-to-empty variant). Split out of
 *  `PublicDashboardRoutes`, which keeps the directive tree and every ACL call. */
final class PublicPanelOutputResolver(
    panelRepo: PanelRepository,
    userOpt: Option[AuthenticatedUser],
    outputRepo: OutputRepository
)(implicit executionContext: ExecutionContext) {

  /** HEL-1190 design.md D5/D8 (tasks 2.1/2.2/2.4) — resolves `dashboardId + panelId ->
   *  (OutputPanel, Output)` server-side, shared by the three new panel-scoped public routes in `PublicDashboardRoutes`
   *  (`filter-capabilities`/`distinct-values`/`output-meta`) so none of them ever accepts a
   *  caller-supplied `outputId` (C11). Reuses `resolveRows`'s SAME `findAllByDashboardId` lookup --
   *  the panel is proven to actually belong to THIS dashboard before anything about its bound
   *  Output is resolved. Deliberately `ServiceError.NotFound` for every "can't resolve" case
   *  (missing panel, wrong kind, no bound Output, or unresolvable Output) -- unlike `resolveRows`'s degrade-gracefully-to-empty-page contract, these
   *  three routes have no "page" to degrade to, so a 404 is the correct, existence-not-leaked
   *  response (the caller already passed the dashboard-level ACL gate to reach here). */
  def resolvePanelOutput(dashboardId: String, panelId: String): Future[Either[ServiceError, (OutputPanel, Output)]] =
    panelRepo.findAllByDashboardId(DashboardId(dashboardId), userOpt, Page(offset = 0, limit = Page.MaxLimit), accessAlreadyGranted = true).flatMap { paged =>
      paged.items.find(_.id.value == panelId) match {
        case Some(op: OutputPanel) =>
          op.outputId match {
            case Some(outputId) =>
              // HEL-1863: a non-live Output (its creator lost edit standing) is the same "Output not found" as an
              // unresolvable one, before anything about it is read. Every route resolving through here inherits it.
              outputRepo.isLive(DashboardId(dashboardId), outputId.value).flatMap {
                case false => Future.successful(Left(ServiceError.NotFound("Output not found")))
                case true =>
                  outputRepo.findByIdInternal(outputId).map {
                    case Some(output) => Right((op, output))
                    case None         => Left(ServiceError.NotFound("Output not found"))
                  }
              }
            case None => Future.successful(Left(ServiceError.NotFound("Output not found")))
          }
        case _ => Future.successful(Left(ServiceError.NotFound("Panel not found")))
      }
    }

  /** HEL-1744: `outputId -> panelId` over the panels of THIS dashboard only (one `findAllByDashboardId`, the same bound
   *  query `resolvePanelOutput` uses), for the public insight read. Called only after the dashboard ACL and
   *  `resolvePanelOutput` succeeded. An Output placed twice maps to the lowest panel id, so the answer is deterministic. */
  def panelIdsByOutput(dashboardId: String): Future[Map[String, String]] =
    panelRepo.findAllByDashboardId(DashboardId(dashboardId), userOpt, Page(offset = 0, limit = Page.MaxLimit), accessAlreadyGranted = true).flatMap { paged =>
      val bound = paged.items.collect { case op: OutputPanel => op.outputId.map(_.value -> op.id.value) }.flatten
      // HEL-1863: only live Outputs are mapped to a panel.
      outputRepo.liveOutputIds(DashboardId(dashboardId), bound.map(_._1)).map { live =>
        bound
          .filter { case (outputId, _) => live.contains(outputId) }
          .groupBy(_._1)
          .map { case (outputId, pairs) => outputId -> pairs.map(_._2).min }
      }
    }
}
