package com.helio.services.ask

import com.helio.domain.model.{AuthenticatedUser, DashboardId, Output, OutputId, Page}
import com.helio.domain.panels.OutputPanel
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.services.ServiceError
import com.helio.services.auth.AccessChecker
import com.helio.services.pipelines.{OutputReadAccess, PipelineService}

import scala.collection.immutable.VectorMap
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1745 D2/D4: the access decisions of an ask, all explicit SQL (row-level security never runs in dev or CI, so no
 *  decision rests on it alone).
 *
 *  Dashboard: the owner or a user holding a grant row on it (`AccessChecker.requireAccess` with a signed-in caller never
 *  consults a public grant, and no share token is read). Output: only when `OutputReadAccess.readablePipelineId` admits
 *  the caller. The same functions run again inside every tool call. */
class AskAccess(
    val accessChecker: AccessChecker,
    outputRepo: OutputRepository,
    pipelineService: PipelineService,
    panelRepo: PanelRepository
)(implicit ec: ExecutionContext) {

  private def unknownDashboard = ServiceError.NotFound("Dashboard not found")
  private def unknownOutput    = ServiceError.NotFound("Output not found")

  /** The cheap access decision for the scope itself (the route's gate). */
  def gate(scope: AskScope, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] = scope match {
    case AskScope.DashboardScope(id) => dashboardGate(id, user)
    case AskScope.OutputScope(id) =>
      pipelineGrant(id, user).map(granted => if (granted) Right(()) else Left(unknownOutput))
    case AskScope.PanelScope(id, panelId) => panelSnapshot(id, panelId, user).map(_.map(_ => ()))
  }

  /** The gate plus the in-scope Outputs, read fresh. */
  def resolve(scope: AskScope, user: AuthenticatedUser): Future[Either[ServiceError, ScopeSnapshot]] = scope match {
    case AskScope.PanelScope(id, panelId) => panelSnapshot(id, panelId, user)
    case _ =>
      gate(scope, user).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(()) =>
          scope match {
            case AskScope.DashboardScope(id) => dashboardSnapshot(id, user).map(Right(_))
            case other                        => Future.successful(Right(ScopeSnapshot(Vector(ScopedOutput(other.id, Vector.empty)))))
          }
      }
  }

  private def dashboardGate(id: String, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    accessChecker.requireAccess("dashboard", id, Some(user), unknownDashboard.message).map(_.map(_ => ()))

  /** Every live Output a panel of the dashboard binds, with the panels that bind it. The dashboard gate is the authority
   *  (hence `accessAlreadyGranted`), and it must have admitted `user` before this runs. */
  private def dashboardSnapshot(id: String, user: AuthenticatedUser): Future[ScopeSnapshot] =
    panelRepo.findAllByDashboardId(DashboardId(id), Some(user), Page(offset = 0, limit = Page.MaxLimit), accessAlreadyGranted = true).flatMap { paged =>
      val bound = paged.items.collect { case p: OutputPanel if p.outputId.isDefined => p.outputId.get.value -> p }
      // HEL-1863: only Outputs whose creator still has edit standing are in scope (re-resolved on every tool call).
      outputRepo.liveOutputIds(DashboardId(id), bound.map(_._1)).map { live =>
        val grouped = bound.filter { case (oid, _) => live.contains(oid) }.foldLeft(VectorMap.empty[String, Vector[OutputPanel]]) {
          case (acc, (oid, p)) => acc.updated(oid, acc.getOrElse(oid, Vector.empty) :+ p)
        }
        ScopeSnapshot(grouped.map { case (oid, ps) => ScopedOutput(oid, ps) }.toVector)
      }
    }

  /** HEL-2031 D2/D3: the dashboard gate, then exactly one Output through exactly one panel. A non-Output panel, a panel of
   *  another dashboard, an unknown panel and a removed Output are the SAME not-found a stranger gets for the dashboard. */
  private def panelSnapshot(id: String, panelId: String, user: AuthenticatedUser): Future[Either[ServiceError, ScopeSnapshot]] =
    dashboardGate(id, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        dashboardSnapshot(id, user).map { snap =>
          snap.outputs.iterator
            .flatMap(o => o.panels.find(_.id.value == panelId).map(p => ScopedOutput(o.outputId, Vector(p))))
            .nextOption()
            .fold[Either[ServiceError, ScopeSnapshot]](Left(unknownDashboard))(one => Right(ScopeSnapshot(Vector(one))))
        }
    }

  /** Whether the caller holds a pipeline grant on the Output's pipeline (the explicit-SQL check). */
  def pipelineGrant(outputId: String, user: AuthenticatedUser): Future[Boolean] =
    OutputReadAccess.readablePipelineId(outputRepo, pipelineService, OutputId(outputId), user).map(_.isDefined)

  /** The Output row; call only after the scope check admitted `outputId`. */
  def loadOutput(outputId: String): Future[Option[Output]] = outputRepo.findByIdInternal(OutputId(outputId))
}
