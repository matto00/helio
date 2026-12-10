package com.helio.services.panels

import com.helio.domain.model._
import com.helio.infrastructure.persistence.panels.{GroupLayoutResult, PanelRepository}

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** Applies a validated patch to a panel through one repository transaction. Lives next to `PanelService` so the patch
 *  resolver and applier are colocated, but split into its own file to keep `PanelService.scala` inside the 300-line
 *  service budget.
 *
 *  Composition order inside that transaction: title → appearance → config (typed). The
 *  cross-type 400 lock is enforced at the service layer (see
 *  `PanelService.resolvePatch`) so by the time we reach this applier any
 *  request `type` matches the stored panel's `kind` — `type` itself is
 *  therefore a no-op at the repo layer (the row already has the correct
 *  `type` column). Typed `config` patches are applied per-subtype via
 *  [[PanelConfigCodec.applyConfigPatch]] and persisted as one JSON column. */
private[services] final class PanelPatchApplier(panelRepo: PanelRepository)(implicit ec: ExecutionContext) {

  /** `None` when the panel is gone. A patch with no field writes nothing (and so re-checks nothing). The write itself is
   *  one transaction that re-checks the actor's dashboard grant first (HEL-1889): it fails with
   *  `DashboardWriteAccessRevoked`, which `PanelService.update` maps to the refusal admission would have given. */
  def apply(
      panelId: PanelId,
      dashboardId: DashboardId,
      actor: AuthenticatedUser,
      spec: ResolvedPanelPatch
  ): Future[Option[(Panel, Option[GroupLayoutResult])]] =
    // Privileged internal read: ACL was already checked by PanelService.update
    // via authorizeEditorOnDashboard before delegating here.
    panelRepo.findByIdInternal(panelId).flatMap {
      case None => Future.successful(None)
      case Some(existing) =>
        if (!spec.hasAnyField) Future.successful(Some((existing, None)))
        else panelRepo.applyPatchWithLayout(panelId, dashboardId, actor, spec.trimmedTitle, spec.appearance, spec.configPatch, Instant.now())
    }
}
