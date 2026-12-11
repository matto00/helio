package com.helio.api.routes.dashboards

import com.helio.api._
import com.helio.domain.model._
import com.helio.domain.panels.OutputPanel
import com.helio.api.protocols.dashboards.{DashboardLayoutItemResponse, DashboardLayoutResponse, PublicDashboardBackground, PublicPanelListResponse}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository}
import com.helio.services.panels.OutputControlsValidator

import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1291: the public panel-list assembly (dataAsOf, orphaned control ids, owner-view rule).
 *  Split out of `PublicDashboardRoutes`, which keeps the directive tree and every ACL call. */
final class PublicPanelListResolver(
    panelRepo: PanelRepository,
    userOpt: Option[AuthenticatedUser],
    outputRepo: OutputRepository,
    pipelineRepoOpt: Option[PipelineRepository],
    nodeSnapshotRepoOpt: Option[NodeSnapshotRepository],
    dashboardRepoOpt: Option[DashboardRepository] = None
)(implicit executionContext: ExecutionContext) {

  // HEL-1189 design.md D5 — same convention `ApiRoutes.scala` uses to wire `PanelService`'s own
  // instance (`outputRepo` required, `nodeSnapshotRepo` nullable); reused here (rather than
  // threading `PanelService` itself into this route, a broader constructor change) so this, the
  // app's one true panel-READ path (`GET /api/dashboards/:id/panels` — see `PublicDashboardRoutes`'s own doc
  // comment: authenticated dashboard viewing and public/shared viewing both funnel through here), can compute live orphan status
  // per `output-panel-placement`'s Requirement 3 ("reported as orphaned wherever the panel's
  // controls are read") using the SAME decision `OutputControlsValidator.reject` (write-time)
  // makes — never a second, independently-maintained copy.
  private val log = LoggerFactory.getLogger(getClass)

  private val outputControlsValidator = new OutputControlsValidator(outputRepo, nodeSnapshotRepoOpt.orNull)

  /** `None` for any panel kind other than `OutputPanel`, or when the pipeline repo is unavailable
   *  (mirrors this codebase's existing `Option[Repository]`-degrades-gracefully convention), or
   *  when the Output/pipeline can no longer be resolved. */
  private def resolveDataAsOf(panel: Panel): Future[Option[String]] =
    (panel, pipelineRepoOpt) match {
      case (op: OutputPanel, Some(pipelineRepo)) =>
        op.outputId match {
          case Some(outputId) =>
            outputRepo.findByIdInternal(outputId).flatMap {
              case Some(output) =>
                pipelineRepo.findByIdInternal(output.node.pipelineId).map(_.flatMap(_.lastRunAt).map(_.toString))
              case None => Future.successful(None)
            }
          case None => Future.successful(None)
        }
      case _ => Future.successful(None)
    }

  /** HEL-1189 design.md D5 — the ids of `panel`'s controls currently orphaned (bound column
   *  absent from the Output's CURRENT declared schema, or present but no longer eligible for its
   *  kind), mirroring `resolveDataAsOf`'s own per-panel async-resolve pattern and degrade-
   *  gracefully convention. `Set.empty` for any non-`OutputPanel` kind, a panel with no controls,
   *  or an unresolvable Output — never a failed page. */
  private def resolveOrphanedControlIds(panel: Panel): Future[Set[String]] =
    panel match {
      case op: OutputPanel if op.config.controls.nonEmpty =>
        op.outputId match {
          case Some(outputId) =>
            outputRepo.findByIdInternal(outputId).flatMap {
              case None => Future.successful(Set.empty[String])
              case Some(output) =>
                Future
                  .traverse(op.config.controls) { control =>
                    outputControlsValidator.isOrphaned(output, control).map(orphaned => if (orphaned) Some(control.id) else None)
                  }
                  .map(_.flatten.toSet)
            }
          case None => Future.successful(Set.empty[String])
        }
      case _ => Future.successful(Set.empty[String])
    }

  /** The panel-list route's `resultF` body: `findAllByDashboardId -> per-panel resolve ->
   *  PanelResponse.fromDomain`, incl. the `ownerView` rule. Moved verbatim from the route's
   *  authorized block (HEL-1291); `access` is that block's resolved `ResourceAccess`. */
  def panelList(dashboardId: String, page: Page, access: ResourceAccess): Future[PublicPanelListResponse] =
    // HEL-590 evaluation-2.md CR-A: `access` here is the directive's resolved `ResourceAccess`
    // (Owner/Editor/Viewer, however it was granted -- including via a share token, which
    // matches none of `findAllByDashboardId`'s own owner/grantee/public-grant predicates).
    // Reaching this block at all means the caller is authorized; `accessAlreadyGranted =
    // true` threads that decision through instead of letting the repository re-derive
    // (and fail to re-derive) it from `userOpt` alone.
    panelRepo.findAllByDashboardId(DashboardId(dashboardId), userOpt, page, accessAlreadyGranted = true)
      .flatMap { paged =>
        // HEL-1189 design.md D5: `orphanedControlIds` resolved alongside `dataAsOf` per
        // panel, same async-resolve-then-merge shape — this is the app's one true
        // panel-READ path, so it's where Requirement 3's "reported as orphaned wherever
        // the panel's controls are read" is actually enforced.
        // HEL-1863: one standing query for the page's Output panels; a panel whose Output is not live is marked `removed`
        // and gets no `dataAsOf` and no orphan computation (nothing about that Output is read).
        val boundIds = paged.items.collect { case op: OutputPanel => op.outputId.map(_.value) }.flatten
        // HEL-2048: the SAME single statement also returns each live Output's stored kind. Liveness is the keys alone (C2);
        // the kind is decoded here, and one this build cannot decode (a rolling deploy) only drops the hint.
        outputRepo.liveOutputKinds(DashboardId(dashboardId), boundIds).flatMap { liveKinds =>
          def isRemoved(panel: Panel): Boolean = panel match {
            case op: OutputPanel => op.outputId.exists(id => !liveKinds.contains(id.value))
            case _               => false
          }
          def outputKindOf(panel: Panel): Option[String] = panel match {
            case op: OutputPanel if !isRemoved(panel) =>
              op.outputId.flatMap(id => liveKinds.get(id.value)).flatMap { raw =>
                OutputKind.fromString(raw) match {
                  case Right(kind) => Some(OutputKind.asString(kind))
                  case Left(_) =>
                    log.warn("Panel list: Output of panel {} has a kind this build does not know ('{}'); serving the panel without outputKind", panel.id.value, raw)
                    None
                }
              }
            case _ => None
          }
          Future.sequence(paged.items.map(panel =>
            if (isRemoved(panel)) Future.successful((panel, Option.empty[String], Set.empty[String]))
            else
              for {
                dataAsOf    <- resolveDataAsOf(panel)
                orphanedIds <- resolveOrphanedControlIds(panel)
              } yield (panel, dataAsOf, orphanedIds)
          ))
            .map { rows =>
              val responses = rows.map { case (panel, dataAsOf, orphanedIds) =>
                // HEL-1197/HEL-1216: `ownerId` and `meta.createdBy` (the creator's id) go only
                // to the dashboard's owner or that panel's own creator -- never to an
                // anonymous, share-token-only, or authenticated non-owner grantee/stranger.
                val ownerView = access == ResourceAccess.Owner || userOpt.exists(_.id.value == panel.ownerId.value)
                PanelResponse.fromDomain(
                  panel,
                  dataAsOf,
                  orphanedControlIds = if (isRemoved(panel)) None else Some(orphanedIds),
                  includeOwnerId = ownerView,
                  outputAccess = if (isRemoved(panel)) Some("removed") else None,
                  outputKind = outputKindOf(panel)
                )
              }
              (responses, paged)
            }
            .flatMap { case (responses, paged) =>
              storedLayoutFor(dashboardId, paged.items.map(_.id.value).toSet).map { case (layout, background) =>
                PublicPanelListResponse(responses, paged.total, paged.offset, paged.limit, layout, background)
              }
            }
        }
      }

  /** HEL-1587 design D1: the dashboard's stored layout, each breakpoint filtered to the ids of the panels in THIS response
   *  (stale ids of deleted panels and panels outside the page are dropped), projected to `panelId, x, y, w, h`.
   *  Called only inside the route's `authorizeResourceWithSharing` block, which has already admitted the caller for exactly
   *  this dashboard id; only `layout` is read out of the row. A row that cannot be read (deleted mid-request, repo not wired)
   *  degrades to empty breakpoints, never a failed page. */
  private def storedLayoutFor(
      dashboardId: String,
      panelIds: Set[String]
  ): Future[(DashboardLayoutResponse, PublicDashboardBackground)] = {
    def project(items: Vector[DashboardLayoutItem]): Vector[DashboardLayoutItemResponse] =
      items.filter(i => panelIds.contains(i.panelId.value)).map(DashboardLayoutItemResponse.fromDomain)
    val empty = (
      DashboardLayoutResponse(Vector.empty, Vector.empty, Vector.empty, Vector.empty),
      PublicDashboardBackground.fromDomain(DashboardAppearance.Default)
    )
    dashboardRepoOpt match {
      case None => Future.successful(empty)
      case Some(repo) =>
        // Privileged (RLS-bypassing) read, correct here: the caller was already admitted for this dashboard id by
        // `authorizeResourceWithSharing` (a share token has no user for RLS to key on). Only `layout` and the three
        // background fields (HEL-2029, built field by field) are projected below; no other appearance or owner field.
        repo.findByIdInternal(DashboardId(dashboardId)).map {
          case Some(dashboard) =>
            (
              DashboardLayoutResponse(
                project(dashboard.layout.lg),
                project(dashboard.layout.md),
                project(dashboard.layout.sm),
                project(dashboard.layout.xs)
              ),
              PublicDashboardBackground.fromDomain(dashboard.appearance)
            )
          case None => empty
        }
    }
  }
}
