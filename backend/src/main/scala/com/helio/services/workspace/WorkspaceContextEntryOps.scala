package com.helio.services.workspace

import com.helio.services.pipelines.OutputReadAccess
import com.helio.api.protocols.workspace.{ResourceDashboardPanel, WorkspaceContextColumn, WorkspaceContextColumnStats, WorkspaceContextDashboard, WorkspaceContextDataSource, WorkspaceContextOutput}
import com.helio.domain.model.{AuthenticatedUser, DashboardLayout, DataField, DataSource, Dashboard, Output, Page}
import com.helio.domain.panels.OutputPanel
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import spray.json.JsObject
import scala.concurrent.Future

private[workspace] trait WorkspaceContextEntryOps { this: WorkspaceContextService =>

  /** `private[services]` (not `private`) — HEL-661 design.md D2: reused verbatim by
   *  `WorkspaceSearchService.getResource`'s data-source dispatch, mirroring `buildPipeline`'s
   *  existing same-package-reuse precedent. Zero behavior change. */
  private[services] def toDataSourceEntry(ds: DataSource): WorkspaceContextDataSource =
    WorkspaceContextDataSource(id = ds.id.value, name = ds.name, `type` = ds.kind, tag = ds.tag)

  /** `private[services]` (not `private`) — HEL-661 design.md D2: reused verbatim by
   *  `WorkspaceSearchService.getResource`'s dataType-resource dispatch, mirroring `buildPipeline`'s
   *  existing same-package-reuse precedent. Zero behavior change.
   *
   *  HEL-904 task 3.12 superseded this doc's original HEL-372-era shape: there is no longer a
   *  companion `DataType`/`sourceId` distinction to classify off of — every entry is a pipeline
   *  Output, always `sourceId = None`/`pipelineOutput = true` (see this method's own body below
   *  for the current, authoritative behavior).
   *
   *  Fetches bounded `sampleRows` from the Output's latest `node_snapshots` row (design.md D2).
   *  `excludeKeys` strips Content-category (`string-body`/`binary-ref`, HEL-217) field values at
   *  the SQL tier before they ever reach the app (design.md D1); `sanitizeSampleRows` then applies
   *  the column/cell caps (design.md D3). A `listRows` failure (e.g. the Output was deleted in the
   *  race between this `findAll` snapshot and this per-id call) degrades to `sampleRows =
   *  Vector.empty` rather than failing the whole assembly — mirrors `buildPipeline`'s per-entry
   *  degrade discipline (design.md D5 of the parent HEL-371 change). */
  private[services] def toDataTypeEntry(output: Output, user: AuthenticatedUser): Future[WorkspaceContextOutput] = {
    // HEL-904 task 3.12: `output.schema` (`Vector[SchemaField]`) is adapted into the existing
    // `Vector[DataField]`-shaped classification/stats machinery below
    // (`classifySemanticRole`/`computeColumnStats`/`sanitizeSampleRows`) via a synthetic,
    // non-persisted `DataField` per field (HEL-1424: `nullable` is the stored value, `true` for a
    // legacy field that recorded none -- conservative, no migration) — reuses every
    // already-tested field-category/semantic-role/stats function UNCHANGED rather than forking a
    // second parallel implementation over a different input shape.
    val fields: Vector[DataField] = output.schema.map(sf => DataField(sf.name, sf.name, sf.`type`, nullable = sf.nullable.getOrElse(true)))

    // HEL-373 design.md D1: ONE shared fetch (limit = StatsRowLimit, 500)
    // serves both sampleRows and columnStats — no second query path.
    // excludeKeys is the union of Content-category field names (unchanged
    // from HEL-372) and the Structured-category column-count overflow beyond
    // SampleColumnLimit (design.md D1 round-1 fix) — Postgres itself never
    // returns more than 40 Structured columns per row.
    //
    // HEL-904 task 3.12: rows now come from `node_snapshots` (`NodeSnapshotRepository`, keyed by
    // the Output's own `NodeRef`) rather than `data_type_rows` keyed by DataType id — degrades to
    // empty when `nodeSnapshotRepoOpt` is `None` (not currently wired), same "not wired ->
    // empty" precedent as `panelRepoOpt`/`connectorRepoOpt` elsewhere in this file. Ownership of
    // `output` was already established by the caller (`assemble`'s `outputRepo.findAllByOwner`),
    // so this read needs no separate ACL check of its own — mirrors `toDataTypeEntry`'s prior
    // `dataTypeService.listRows`'s post-`findByIdOwned` internal read.
    val statsF: Future[(Vector[JsObject], Map[String, WorkspaceContextColumnStats])] =
      nodeSnapshotRepoOpt match {
        case None => Future.successful((Vector.empty, Map.empty))
        case Some(nodeSnapshotRepo) =>
          val excludeKeys = contentFieldNames(fields) ++ overflowStructuredFieldNames(fields, SampleColumnLimit)
          nodeSnapshotRepo
            .listRows(output.node.pipelineId.value, output.node.stepId.map(_.value), limit = Some(StatsRowLimit), excludeKeys = excludeKeys, explicitRootId = output.node.rootId.map(_.value))
            .map { rawRows =>
              // Both outputs derived from `rawRows` in this SAME step, so `rawRows`
              // goes out of scope here — never retained beyond this map (design.md
              // D1a's binding memory-retention requirement).
              (sanitizeSampleRows(fields, rawRows), computeColumnStats(fields, rawRows))
            }
      }

    statsF.map { case (sampleRows, columnStats) =>
      WorkspaceContextOutput(
        id             = output.id.value,
        name           = output.name,
        // HEL-904 task 3.12: an Output has no source-companion concept (that distinction was
        // retired with the DataType/Metric split) -- always `None`/`pipelineOutput = true`, since
        // every Output is, by construction, a projection of a pipeline node.
        sourceId       = None,
        pipelineOutput = true,
        columns        = fields.map(f => WorkspaceContextColumn(f.name, f.dataType, f.nullable, classifySemanticRole(f, columnStats.get(f.name)))),
        // An Output has no computed-field concept of its own (that lived on the old DataType);
        // always empty.
        computedColumns = Vector.empty,
        // An Output has no versioning concept (that lived on the old DataType); a fixed `1`
        // preserves the wire field's presence without fabricating a meaningful version history.
        version        = 1,
        // Not yet exposed on the domain `Output` case class (the DB column exists but nothing
        // reads it out yet) -- `None` until a later cycle adds it, same "not yet wired" precedent
        // used throughout this file.
        tag            = None,
        sampleRows     = sampleRows,
        columnStats    = columnStats
      )
    }
  }

  /** `private[services]` (not `private`) — HEL-661 design.md D2: reused verbatim by
   *  `WorkspaceSearchService`'s dashboard dispatch (both `find`'s panel-count description synthesis
   *  and `getResource`'s dashboard detail), mirroring `buildPipeline`'s existing same-package-reuse
   *  precedent. `Future`-returning (beta UI-audit F-004 fix) -- `panelCountFor` needs a real DB
   *  read when `panelRepoOpt` is wired, matching `toDataTypeEntry`'s existing
   *  `(entity, user) => Future[...]` shape immediately below. */
  private[services] def toDashboardEntry(d: Dashboard, user: AuthenticatedUser, accessRole: String = DashboardRepository.AccessRoleOwner): Future[WorkspaceContextDashboard] =
    panelCountFor(d, user).map(count => WorkspaceContextDashboard(id = d.id.value, name = d.name, panelCount = count, accessRole = accessRole))

  /** HEL-1639 D1: a dashboard's panels with the Output each is bound to and that Output's pipeline, so the assistant can
   *  walk dashboard -> panel -> Output -> pipeline without a name search. Best effort: an Output the caller cannot read
   *  (owner or pipeline grantee, see `OutputReadAccess`) just has no pipeline id. Empty when no `PanelRepository` is wired (fixtures). */
  private[services] def dashboardPanels(d: Dashboard, user: AuthenticatedUser): Future[Vector[ResourceDashboardPanel]] =
    panelRepoOpt match {
      case None => Future.successful(Vector.empty)
      case Some(panelRepo) =>
        panelRepo.findAllByDashboardId(d.id, Some(user), Page.Default).flatMap { page =>
          val bound = page.items.collect { case p: OutputPanel => p.outputId }.flatten.distinct
          Future
            .traverse(bound)(id => OutputReadAccess.readablePipelineId(outputRepo, pipelineService, id, user).map(pid => id.value -> pid))
            .map { pipelineByOutput =>
              val lookup = pipelineByOutput.toMap
              page.items.map { p =>
                val outputId = p match {
                  case op: OutputPanel => op.outputId.map(_.value)
                  case _               => None
                }
                ResourceDashboardPanel(p.id.value, p.title, p.kind, outputId, outputId.flatMap(lookup.get(_).flatten))
              }
            }
        }
    }

  /** Beta UI-audit F-004 fix: when `panelRepoOpt` is wired, the real row count over the panels
   *  table -- `Page(0, 1)` still returns the accurate total via that same query's own COUNT
   *  alongside the (discarded) 1-row slice, no over-fetch (same technique
   *  `PatchSetPreviewImpact.compute`'s `DashboardDelete` case already uses for its cascade hint).
   *  Falls back to the legacy layout-derived heuristic only when no `PanelRepository` is wired
   *  (fixtures using the pre-existing 4-/6-arg constructor) -- never in the running app, where
   *  `ApiRoutes` always supplies `Some(panelRepo)`. */
  private def panelCountFor(d: Dashboard, user: AuthenticatedUser): Future[Int] =
    panelRepoOpt match {
      case Some(panelRepo) => panelRepo.findAllByDashboardId(d.id, Some(user), Page(0, 1)).map(_.total)
      case None            => Future.successful(distinctPanelCount(d.layout))
    }

  /** Distinct panel ids referenced across all four responsive breakpoints —
   *  mirrors `context.ts`'s `panelCount` helper. LEGACY fallback ONLY (beta UI-audit F-004) --
   *  undercounts any panel the client placed via its default auto-layout without ever being
   *  manually dragged/resized, since `dashboard.layout` is written only by that debounce-gated
   *  drag/resize persist path. Retained solely so `panelCountFor`'s `panelRepoOpt = None` branch
   *  (fixtures) keeps its pre-fix behavior; `panelCountFor`'s `Some` branch is the real fix and is
   *  what the running app always exercises. */
  private def distinctPanelCount(layout: DashboardLayout): Int =
    (layout.lg ++ layout.md ++ layout.sm ++ layout.xs).map(_.panelId).toSet.size
}
