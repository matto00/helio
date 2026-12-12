package com.helio.api.routes.dashboards

import com.helio.api._
import com.helio.domain.model._
import com.helio.domain.panels.OutputPanel
import com.helio.api.protocols.dashboards.{DashboardLayoutItemResponse, DashboardLayoutResponse, PublicDashboardBackground, PublicPanelListResponse}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{CardinalityKey, NodeSnapshotRepository, OutputRepository, PipelineRepository}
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
  private def resolveDataAsOf(panel: Panel, outputs: Map[String, Output], pipelines: Map[String, Pipeline]): Option[String] =
    (panel, pipelineRepoOpt) match {
      case (op: OutputPanel, Some(_)) =>
        op.outputId
          .flatMap(id => outputs.get(id.value))
          .flatMap(output => pipelines.get(output.node.pipelineId.value))
          .flatMap(_.lastRunAt)
          .map(_.toString)
      case _ => None
    }

  /** HEL-1189 design.md D5 — the ids of `panel`'s controls currently orphaned (bound column
   *  absent from the Output's CURRENT declared schema, or present but no longer eligible for its
   *  kind), over the Outputs already read by [[readBatches]] and the dropdown distinct-value counts already read by
   *  [[readCardinalityCounts]] (no read here), with the same degrade-
   *  gracefully convention as `resolveDataAsOf`. `Set.empty` for any non-`OutputPanel` kind, a panel with no controls,
   *  or an unresolvable Output — never a failed page. */
  private def resolveOrphanedControlIds(
      panel: Panel,
      outputs: Map[String, Output],
      counts: Map[CardinalityKey, Int]
  ): Future[Set[String]] =
    panel match {
      case op: OutputPanel if op.config.controls.nonEmpty =>
        op.outputId.flatMap(id => outputs.get(id.value)) match {
          case None => Future.successful(Set.empty[String])
          case Some(output) =>
            Future
              .traverse(op.config.controls) { control =>
                outputControlsValidator.isOrphanedWith(output, control, counts).map(orphaned => if (orphaned) Some(control.id) else None)
              }
              .map(_.flatten.toSet)
        }
      case _ => Future.successful(Set.empty[String])
    }

  /** HEL-2091: every dropdown cardinality read of the page in ONE statement (privileged pool, system context: the pool and
   *  context of the per-control read it replaces, none when no key is needed). The keys come only from `livePanels`' Outputs
   *  that resolved in [[readBatches]] (so a removed panel and an unresolved Output contribute none), and only a count
   *  leaves this read, as the boolean orphan membership every caller gets identically. */
  private def readCardinalityCounts(livePanels: Vector[OutputPanel], outputs: Map[String, Output]): Future[Map[CardinalityKey, Int]] =
    outputControlsValidator.cardinalityCounts(
      livePanels.flatMap { op =>
        op.outputId.flatMap(id => outputs.get(id.value)).toVector.flatMap(o => outputControlsValidator.cardinalityKeysFor(o, op.config.controls))
      }
    )

  /** HEL-2081: the Outputs and pipelines the page's LIVE Output panels need, in a fixed number of statements (one
   *  `findByIdsInternal` each, privileged pool, skipped when its id set is empty) however many panels there are. Only ids of
   *  panels the standing statement kept live are read, so a removed panel's Output and pipeline are never touched. The
   *  Output batch covers every live bound panel when a pipeline repo is wired (for `dataAsOf`), otherwise only the panels
   *  with controls (the per-panel read set it replaces). An id that no longer resolves is absent from its map.
   *
   *  Both reads are system-context (privileged, RLS-bypassing), which is safe here: the caller was already admitted for
   *  this dashboard id by `authorizeResourceWithSharing` (a share-token or anonymous caller has no user for RLS to key
   *  on), and the ids are only this dashboard's panels' Outputs that the standing statement kept live, plus those Outputs'
   *  pipelines. The same rows and columns the per-panel `findByIdInternal` reads returned, in fewer statements. */
  private def readBatches(livePanels: Vector[OutputPanel]): Future[(Map[String, Output], Map[String, Pipeline])] = {
    val outputIds = (if (pipelineRepoOpt.isDefined) livePanels else livePanels.filter(_.config.controls.nonEmpty))
      .flatMap(_.outputId.map(_.value))
      .distinct
    outputRepo.findByIdsInternal(outputIds).flatMap { outputs =>
      val byId = outputs.map(o => o.id.value -> o).toMap
      pipelineRepoOpt match {
        case Some(pipelineRepo) =>
          val pipelineIds = outputs.map(_.node.pipelineId).distinct
          pipelineRepo.findByIdsInternal(pipelineIds).map(pipelines => (byId, pipelines))
        case None => Future.successful((byId, Map.empty[String, Pipeline]))
      }
    }
  }

  /** The panel-list route's `resultF` body: `findAllByDashboardId -> liveness ->
   *  batched Output/pipeline reads -> per-panel assembly -> PanelResponse.fromDomain`, incl. the `ownerView` rule. Moved verbatim from the route's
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
        // HEL-1189 design.md D5: `orphanedControlIds` resolved alongside `dataAsOf`
        // from the batched Output/pipeline maps (HEL-2081), then merged per panel — this is the app's one true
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
          val livePanels = paged.items.collect { case op: OutputPanel if !isRemoved(op) => op }
          readBatches(livePanels).flatMap { case (outputs, pipelines) =>
            readCardinalityCounts(livePanels, outputs).flatMap { counts =>
              Future.sequence(paged.items.map(panel =>
                if (isRemoved(panel)) Future.successful((panel, Option.empty[String], Set.empty[String]))
                else resolveOrphanedControlIds(panel, outputs, counts).map(orphanedIds => (panel, resolveDataAsOf(panel, outputs, pipelines), orphanedIds))
              ))
            }
          }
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
