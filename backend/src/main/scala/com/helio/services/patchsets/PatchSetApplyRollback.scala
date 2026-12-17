package com.helio.services.patchsets

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineStepRequest, PipelineStepConfigCodec, UpdateOutputRequest, UpdatePipelineRequest, UpdatePipelineStepRequest}
import com.helio.api.protocols.panels.{CreatePanelRequest, PanelAppearancePayload, PanelResponse, UpdatePanelRequest}
import com.helio.api.http.RequestValidation
import com.helio.services.panels.LayoutWritePolicy
import com.helio.services.pipelines.{OutputConfigWritePolicy, StepConfigWritePolicy}
import com.helio.services.sources.InlineSourceCleanup
import com.helio.api.protocols.dashboards.{DashboardAppearancePayload, DashboardLayoutItemPayload, DashboardLayoutPatchPayload, DashboardResponse, UpdateDashboardRequest}
import com.helio.api.protocols.sources.{DataSourceResponse, UpdateDataSourceRequest}
import com.helio.api.protocols.patchsets.EditOutcome
import com.helio.domain.model._
import com.helio.domain.panels._
import PatchSetApplyServiceJson._
import org.slf4j.LoggerFactory
import spray.json.{JsArray, JsNull, JsNumber, JsObject, JsString, JsValue, JsonParser}

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** Reverse-order compensation walk (design.md D3/D3a/D1, tasks.md 5.1/5.2/5.3):
 *  `create` -> delete via the same kind's existing delete method; `update` ->
 *  reapply the captured full prior state as a full-overwrite inverse
 *  `Update*Request` (every field populated, never a partial patch) through
 *  the SAME service method; `delete` -> per the per-kind matrix, either
 *  recreate under a NEW id (panel/pipelineStep) or mark `unrecoverable`
 *  (dashboard/dataSource/dataType/pipeline — cascades or a duplicative
 *  multi-step composition this ticket does not reimplement). A compensating
 *  action that itself fails is logged and marks that edit `unrecoverable`
 *  too — never throws past the original failure. */
private[services] object PatchSetApplyRollback {

  private val log = LoggerFactory.getLogger(getClass)

  /** `appliedInOrder` is in the ORIGINAL forward-apply order; compensated in
   *  REVERSE, then re-sorted back to ascending `index` order for the
   *  response (order carries no meaning beyond each outcome's own `index`
   *  field). */
  def rollback(
      appliedInOrder: Vector[(ResolvedEdit, EditOutcome)],
      user: AuthenticatedUser,
      services: PatchSetApplyServices
  )(implicit ec: ExecutionContext): Future[Vector[EditOutcome]] = {
    def loop(remaining: Vector[(ResolvedEdit, EditOutcome)], acc: Vector[EditOutcome]): Future[Vector[EditOutcome]] =
      remaining.headOption match {
        case None => Future.successful(acc)
        case Some((edit, forwardOutcome)) =>
          safeCompensate(edit, forwardOutcome, user, services).flatMap(outcome => loop(remaining.tail, acc :+ outcome))
      }
    loop(appliedInOrder.reverse, Vector.empty).map(_.sortBy(_.index))
  }

  private def safeCompensate(
      edit: ResolvedEdit,
      forwardOutcome: EditOutcome,
      user: AuthenticatedUser,
      services: PatchSetApplyServices
  )(implicit ec: ExecutionContext): Future[EditOutcome] =
    compensate(edit, forwardOutcome, user, services).recover { case NonFatal(ex) =>
      logFailure(edit, ex.getMessage)
      edit.toOutcome("unrecoverable")
    }

  private def compensate(
      edit: ResolvedEdit,
      forwardOutcome: EditOutcome,
      user: AuthenticatedUser,
      services: PatchSetApplyServices
  )(implicit ec: ExecutionContext): Future[EditOutcome] =
    edit.action match {

      case ResolvedAction.PanelCreate(_) =>
        forwardOutcome.newId match {
          case None => Future.successful(edit.toOutcome("unrecoverable"))
          case Some(idStr) =>
            services.panelService.delete(PanelId(idStr), user).map {
              case Right(_)  => edit.toOutcome("rolledBack")
              case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
            }
        }
      case ResolvedAction.PanelUpdate(id, _, prior) =>
        services.panelService.update(id, fullPanelInverse(prior), user).map {
          case Right(panel) => edit.toOutcome("rolledBack", resultingState = Some(panelResponseFormat.write(PanelResponse.fromDomain(panel))))
          case Left(err)    => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }
      case ResolvedAction.PanelDelete(_, prior) =>
        // design.md D3a: recreate under a NEW id — no existing API accepts a
        // caller-specified id; the dashboard's layout entry for the OLD id is
        // NOT repointed (documented v1 limit).
        services.panelService.create(panelCreateRequestFromPrior(prior), user).map {
          case Right((recreated, _)) =>
            edit.toOutcome("recreated", newId = Some(recreated.id.value), resultingState = Some(panelResponseFormat.write(PanelResponse.fromDomain(recreated))))
          case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }

      case ResolvedAction.DashboardCreate(_) =>
        forwardOutcome.newId match {
          case None => Future.successful(edit.toOutcome("unrecoverable"))
          case Some(idStr) =>
            services.dashboardService.delete(DashboardId(idStr), user).map {
              case Right(_)  => edit.toOutcome("rolledBack")
              case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
            }
        }
      case ResolvedAction.DashboardUpdate(id, _, prior) =>
        services.dashboardService.update(id, fullDashboardInverse(prior), user, LayoutWritePolicy.RestorePriorStored).map {
          case Right(dashboard) => edit.toOutcome("rolledBack", resultingState = Some(dashboardResponseFormat.write(DashboardResponse.fromDomain(dashboard))))
          case Left(err)        => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }
      case ResolvedAction.DashboardDelete(_, _) =>
        // design.md D1: cascades to panels; recreating would duplicate
        // DashboardProposalService's own composition. Never attempted.
        Future.successful(edit.toOutcome("unrecoverable"))

      case ResolvedAction.DataSourceCreate(_) =>
        forwardOutcome.newId match {
          case None => Future.successful(edit.toOutcome("unrecoverable"))
          case Some(idStr) =>
            // HEL-987: `.delete` now returns `Either[DataSourceDeleteError, Unit]` -- `err.err`
            // is the plain `ServiceError` `logFailure` expects, unaffected by whether the
            // failure carried the extra structured-conflict fields.
            services.dataSourceService.delete(DataSourceId(idStr), user).map {
              case Right(_)  => edit.toOutcome("rolledBack")
              case Left(err) => logFailure(edit, err.err.message); edit.toOutcome("unrecoverable")
            }
        }
      case ResolvedAction.DataSourceUpdate(id, _, prior) =>
        services.dataSourceService.update(id, UpdateDataSourceRequest(name = Some(prior.name)), user).map {
          case Right(ds) => edit.toOutcome("rolledBack", resultingState = Some(dataSourceResponseFormat.write(DataSourceResponse.fromDomain(ds))))
          case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }
      case ResolvedAction.DataSourceDelete(_, _) =>
        // design.md D1: cascades to pipelines; ten heterogeneous create paths.
        Future.successful(edit.toOutcome("unrecoverable"))

      // HEL-904 task 3.3: the `dataType` ResolvedAction cases (update/delete)
      // are REMOVED outright -- see `PatchSetApplyForward`'s identical note.

      case ResolvedAction.PipelineCreate(request) =>
        forwardOutcome.newId match {
          case None => Future.successful(edit.toOutcome("unrecoverable"))
          case Some(idStr) =>
            services.pipelineService.delete(PipelineId(idStr), user).flatMap {
              case Left(err) => logFailure(edit, err.message); Future.successful(edit.toOutcome("unrecoverable"))
              // HEL-1469: the pipeline is gone, so the inline root sources this create made are now
              // unreferenced -- delete them too (a delete failure leaves the edit unrecoverable).
              case Right(_)  => deleteInlineRootSources(edit, request, forwardOutcome, user, services)
            }
        }
      case ResolvedAction.PipelineUpdate(id, _, prior) =>
        services.pipelineService.updateName(id, UpdatePipelineRequest(name = prior.name), user).map {
          case Right(summary) => edit.toOutcome("rolledBack", resultingState = Some(pipelineSummaryResponseFormat.write(summary)))
          case Left(err)       => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }
      case ResolvedAction.PipelineDelete(_, _) =>
        // design.md D1: cascades to steps/runs; recreate+re-run would
        // duplicate PipelineProposalService's own composition.
        Future.successful(edit.toOutcome("unrecoverable"))

      // ── pipelineStep (HEL-914 task 5.2: create added) ─────────────────
      case ResolvedAction.PipelineStepUpdate(id, _, prior) =>
        services.pipelineService.updateStep(id, fullPipelineStepInverse(prior), user, StepConfigWritePolicy.RestorePriorStored).map {
          case Right(step) => edit.toOutcome("rolledBack", resultingState = Some(pipelineStepResponseFormat.write(step)))
          case Left(err)   => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }
      case ResolvedAction.PipelineStepDelete(_, prior) =>
        compensatePipelineStepDelete(edit, prior, user, services)
      case ResolvedAction.PipelineStepCreate(_, _) =>
        // HEL-914 task 5.2: mid-set rollback (a LATER edit in the same apply call failed) --
        // same "delete what create just made" pattern as PanelCreate/DashboardCreate/
        // DataSourceCreate/PipelineCreate above. Full lane teardown (Outputs/placements
        // cascade, reported placement count) is `PatchSetUndoInverse`'s job for the SEPARATE
        // undo-after-a-successful-apply path (task 5.6/5.7) -- a step this call itself just
        // created has no Output/placement yet to cascade.
        forwardOutcome.newId match {
          case None => Future.successful(edit.toOutcome("unrecoverable"))
          case Some(idStr) =>
            services.pipelineService.deleteStep(PipelineStepId(idStr), user).map {
              case Right(_)  => edit.toOutcome("rolledBack")
              case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
            }
        }

      // ── output (HEL-907 task 1.2 — no create, see PatchSetProtocol's doc) ─
      case ResolvedAction.OutputUpdate(id, _, prior, priorConfig) =>
        // HEL-1313 D9: restoring journaled state must not be refused by today's key/aggregation rules.
        services.outputService.update(id, UpdateOutputRequest(name = Some(prior.name), config = Some(priorConfig)), user, OutputConfigWritePolicy.RestorePriorStored).map {
          case Right((output, config)) =>
            edit.toOutcome("rolledBack", resultingState = Some(outputResponseFormat.write(outputResponseFrom(output, config))))
          case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
        }
      case ResolvedAction.OutputCreate(_, _) =>
        // HEL-1639 D2: delete what the create just made. Rollback walks the set in reverse, so a panel bound to this
        // Output by `$ref` has already been removed by its own compensation; the delete cascades to any that remain.
        forwardOutcome.newId match {
          case None => Future.successful(edit.toOutcome("unrecoverable"))
          case Some(idStr) =>
            services.outputService.delete(OutputId(idStr), user).map {
              case Right(_)  => edit.toOutcome("rolledBack")
              case Left(err) => logFailure(edit, err.message); edit.toOutcome("unrecoverable")
            }
        }
      case ResolvedAction.OutputDelete(_, _) =>
        // design.md D1 precedent (dashboard/dataSource/pipeline delete, same file): cascades to
        // every placement Panel bound to this Output (V94 `panels.output_id ON DELETE CASCADE`,
        // also reported back explicitly by `OutputService.delete`'s `removedPanelIds`) --
        // recreating the Output AND every one of its former placements, at their former
        // positions, would duplicate a multi-step composition this ticket does not reimplement.
        Future.successful(edit.toOutcome("unrecoverable"))
    }

  /** HEL-1469 / HEL-1475: after a rolled-back pipeline create, deletes the inline root sources it made (and the implicit
   *  Connector of a bare-`url` REST root) through the shared [[InlineSourceCleanup]].
   *
   *  Request roots are matched to the forward outcome's summary roots BY POSITION (`roots` preserves request order),
   *  so the match is only trusted when the counts agree. A mismatch deletes NOTHING -- a mispaired position could
   *  delete a source the user already had, and then its explicit Connector -- and reports the edit `unrecoverable`
   *  with a warning. When the counts agree but an inline root's summary entry carries no string `dataSourceId`, that
   *  one source is skipped with a warning, the others are still deleted, and the edit is `unrecoverable`. A request
   *  with no inline root has nothing to delete and no count to compare. */
  private def deleteInlineRootSources(
      edit: ResolvedEdit,
      request: CreatePipelineRequest,
      forwardOutcome: EditOutcome,
      user: AuthenticatedUser,
      services: PatchSetApplyServices
  )(implicit ec: ExecutionContext): Future[EditOutcome] = {
    InlineRootPairing.pair(request, forwardOutcome.resultingState) match {
      case InlineRootPairing.NoInlineRoots => Future.successful(edit.toOutcome("rolledBack"))
      case InlineRootPairing.CountMismatch(requestRoots, summaryRoots) =>
        log.warn(s"rollback of edit ${edit.index} deletes no inline root source: the request has $requestRoots roots but the created pipeline reported $summaryRoots")
        Future.successful(edit.toOutcome("unrecoverable"))
      case InlineRootPairing.Paired(targets, missing) =>
        val cleanup = services.pipelineService.inlineSourceCleanup
        if (cleanup == null) {
          logFailure(edit, "no inline-source cleanup is wired")
          Future.successful(edit.toOutcome("unrecoverable"))
        } else {
          if (missing > 0)
            log.warn(s"rollback of edit ${edit.index}: $missing inline root(s) had no dataSourceId in the created pipeline's summary and were skipped")
          targets.foldLeft(Future.successful(true)) { (accF, target) =>
            accF.flatMap(ok => cleanup.deleteCallCreated(target._1, target._2, user, s"rollback of edit ${edit.index}").map(ok && _))
          }.map(ok => if (ok && missing == 0) edit.toOutcome("rolledBack") else edit.toOutcome("unrecoverable"))
        }
    }
  }

  /** design.md D3a: recreate via `addStep`, then `updateStep(position=...)`
   *  if it landed elsewhere (a new step is always appended, so anywhere but
   *  the tail position needs a follow-up reposition). Reports `recreated`
   *  with whichever id ends up correct even if the reposition step itself
   *  fails — content restoration (not position) is the bar this ticket's
   *  Tests section names. */
  private def compensatePipelineStepDelete(
      edit: ResolvedEdit,
      prior: PipelineStep,
      user: AuthenticatedUser,
      services: PatchSetApplyServices
  )(implicit ec: ExecutionContext): Future[EditOutcome] =
    services.pipelineService.addStep(prior.pipelineId, pipelineStepCreateRequestFromPrior(prior), user, StepConfigWritePolicy.RestorePriorStored).flatMap {
      case Left(err) =>
        logFailure(edit, err.message)
        Future.successful(edit.toOutcome("unrecoverable"))
      case Right(created) if created.position == prior.position =>
        Future.successful(edit.toOutcome("recreated", newId = Some(created.id), resultingState = Some(pipelineStepResponseFormat.write(created))))
      case Right(created) =>
        services.pipelineService.updateStep(PipelineStepId(created.id), UpdatePipelineStepRequest(None, None, Some(prior.position)), user).map {
          case Right(repositioned) =>
            edit.toOutcome("recreated", newId = Some(repositioned.id), resultingState = Some(pipelineStepResponseFormat.write(repositioned)))
          case Left(_) =>
            // Content is restored even though the reposition follow-up
            // failed — still `recreated`, not `unrecoverable`.
            edit.toOutcome("recreated", newId = Some(created.id), resultingState = Some(pipelineStepResponseFormat.write(created)))
        }
    }

  private def logFailure(edit: ResolvedEdit, message: String): Unit =
    log.error(s"compensation failed for edit ${edit.index} (kind=${edit.kind}, op=${edit.op}): $message")

  //
  // Every field is populated from the captured prior state — never just the
  // fields the forward edit changed (design.md D3).

  private def fullPanelAppearancePatch(appearance: PanelAppearance): JsValue =
    JsObject(
      "background"   -> JsString(appearance.background),
      "color"        -> JsString(appearance.color),
      "transparency" -> JsNumber(appearance.transparency),
      // Explicit `chart: null` (not an omitted key) when the prior panel had
      // no chart appearance — PanelAppearance.applyPatchJson treats an
      // ABSENT key as "leave unchanged" (the CURRENT, post-forward-edit
      // value), which would fail to clear a chart the forward edit added.
      "chart" -> appearance.chart.map(fullChartPatch).getOrElse(JsNull)
    )

  /** The prior chart as a chart patch. The format omits an absent `legend`/`chartType`, and an omitted key in a patch means
   *  "keep", so each is written as an explicit `null` (HEL-1566 D8): undoing an edit that ADDED a legend or chart type to a
   *  chart without one removes it again. */
  private def fullChartPatch(chart: ChartAppearance): JsValue = {
    val written = chartAppearanceFormat.write(chart).asJsObject
    JsObject(written.fields ++ Seq("legend", "chartType").filterNot(written.fields.contains).map(_ -> JsNull))
  }

  /** Per-kind set of Option-typed config field names each kind's own
   *  `*Config.Patch.decode`/`applyPatch` actually reads (skeptic-final-1.md
   *  CR1). HEL-904: the bound trio's metric/aggregation fields were removed
   *  along with `MetricPanel`/`ChartPanel`/`TablePanel`/`CollectionPanel`.
   *  Text/Markdown/Output have no Option-typed Patch field, so they map to
   *  the empty set. */
  private def optionalConfigFieldNames(kind: String): Set[String] = kind match {
    case ImagePanel.Kind      => Set("caption")
    case DividerPanel.Kind    => Set("weight", "color")
    case _                    => Set.empty
  }

  /** design.md D3's "every field populated" full-overwrite contract,
   *  applied to `config` (skeptic-final-1.md CR1 — the identical omitted-
   *  `Option`-field class of bug `fullPanelAppearancePatch` above already
   *  guards against for `chart`, but was missed here originally).
   *  `PanelConfigCodec.encodeConfig`'s plain-`jsonFormatN` writer OMITS a
   *  `None`-valued Option config field entirely rather than writing `null`;
   *  every `*Config.Patch.decode` + `applyPatch` then treats an ABSENT key
   *  as "leave the CURRENT (post-forward-edit) value unchanged" via
   *  `.fold(existing)(identity)` — so a rollback built from the bare
   *  encoded config could never actually clear an Option field the forward
   *  edit had just set. Supplying an explicit `null` default for every
   *  Option-typed field this kind's Patch reader recognizes — overridden by
   *  `encoded`'s real value wherever the prior state actually had one set —
   *  closes that gap without inventing a new per-kind JSON shape. */
  private def fullConfigInverse(prior: Panel): JsValue = {
    val encoded = PanelConfigCodec.encodeConfig(prior).asJsObject
    val nullDefaults = optionalConfigFieldNames(prior.kind).map(_ -> JsNull).toMap
    JsObject(nullDefaults ++ encoded.fields)
  }

  private def fullPanelInverse(prior: Panel): UpdatePanelRequest =
    UpdatePanelRequest(
      title      = Some(RequestValidation.normalizePanelTitle(Some(prior.title))), // HEL-2134: a stored blank restores as the default
      appearance = Some(fullPanelAppearancePatch(prior.appearance)),
      `type`     = None,
      config     = Some(fullConfigInverse(prior))
    )

  private def panelAppearancePayloadFromDomain(appearance: PanelAppearance): PanelAppearancePayload =
    PanelAppearancePayload(
      background   = Some(appearance.background),
      color        = Some(appearance.color),
      transparency = Some(appearance.transparency),
      chart        = appearance.chart
    )

  private def panelCreateRequestFromPrior(prior: Panel): CreatePanelRequest =
    CreatePanelRequest(
      dashboardId = Some(prior.dashboardId.value),
      title       = Some(prior.title),
      `type`      = Some(prior.kind),
      config      = Some(PanelConfigCodec.encodeConfig(prior)),
      appearance  = Some(panelAppearancePayloadFromDomain(prior.appearance))
    )

  private[services] def fullDashboardInverse(prior: Dashboard): UpdateDashboardRequest = {
    def layoutItems(items: Vector[DashboardLayoutItem]): Vector[DashboardLayoutItemPayload] =
      items.map(i => DashboardLayoutItemPayload(i.panelId.value, i.x, i.y, i.w, i.h))
    UpdateDashboardRequest(
      name       = Some(prior.name),
      appearance = Some(DashboardAppearancePayload(Some(prior.appearance.background), Some(prior.appearance.gridBackground), prior.appearance.canvas.map(DashboardCanvas.encode))),
      layout = Some(DashboardLayoutPatchPayload(
        lg = Some(layoutItems(prior.layout.lg)),
        md = Some(layoutItems(prior.layout.md)),
        sm = Some(layoutItems(prior.layout.sm)),
        xs = Some(layoutItems(prior.layout.xs))
      ))
    )
  }

  private def fullPipelineStepInverse(prior: PipelineStep): UpdatePipelineStepRequest =
    UpdatePipelineStepRequest(
      `type`   = Some(prior.kind),
      config   = Some(JsonParser(PipelineStepConfigCodec.encode(prior)).asJsObject),
      position = Some(prior.position),
      enabled  = Some(prior.enabled)
    )

  private def pipelineStepCreateRequestFromPrior(prior: PipelineStep): CreatePipelineStepRequest =
    CreatePipelineStepRequest(
      `type`        = prior.kind,
      config        = JsonParser(PipelineStepConfigCodec.encode(prior)).asJsObject,
      enabled       = Some(prior.enabled),
      parentStepId  = prior.parentStepId.map(_.value)
    )
}
