/**
 * Pipeline-shape catalog, workspace teardown, pipeline/combined proposal, patch-set and refinement response shapes.
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

import type { McpPatchSetTargetKind } from "../tools/patchSetTargetKinds.js";
import type { OutputKind } from "../tools/outputKinds.js";
import type { DashboardResponse } from "./dashboards.js";
import type { DataSourceResponse } from "./sources.js";
import type { PipelineSummaryResponse } from "./pipelines.js";
import type {
  AnalyzeWarning,
  PipelineAnalyzeResponse,
  RootSourceSchemaResponse,
  RunResultResponse,
} from "./pipelineAnalyze.js";
import type { DashboardProposal, PanelResponse } from "./panels.js";

// ── Pipeline shape catalog (HEL-391/402) — mirrors
// `backend/.../api/protocols/PipelineShapeProtocol.scala` ──────────────────

/** Descriptive metadata for one `expand` param — never a validating JSON
 *  Schema; real validation happens server-side inside `expand`. Mirrors the
 *  backend's `ShapeParamDescriptor` (reused directly on the wire there). */
export interface ShapeParamDescriptorResponse {
  name: string;
  label: string;
  dataType: string;
  required: boolean;
  description: string;
}

/** Discriminated union mirroring the backend's `RowCountContract` wire format
 *  (`PipelineShapeProtocol.rowCountContractFormat`): `{"kind":"exactly-one"}`,
 *  `{"kind":"at-most-param","paramName":"..."}`, `{"kind":"unbounded"}`. */
export type RowCountContractResponse =
  | { kind: "exactly-one" }
  | { kind: "at-most-param"; paramName: string }
  | { kind: "unbounded" };

/** A shape's guaranteed output shape. There is no statically-declared field
 *  list (`OutputFieldContractResponse`/`fields` was removed as YAGNI in
 *  HEL-623 — zero producers, zero consumers). Mirrors the backend's
 *  `OutputContractResponse`. */
export interface OutputContractResponse {
  rowCount: RowCountContractResponse;
  description: string;
}

/** One `GET /api/pipeline-shapes` catalog entry. Mirrors the backend's
 *  `PipelineShapeCatalogEntryResponse`. */
export interface PipelineShapeCatalogEntryResponse {
  id: string;
  label: string;
  description: string;
  paramsSchema: ShapeParamDescriptorResponse[];
  outputContract: OutputContractResponse;
}

// ── Workspace tag-teardown (HEL-366) — mirrors
// `backend/.../api/protocols/WorkspaceProtocol.scala` ───────────────────────

/** One blocking conflict from `POST /api/workspace/teardown` — the tagged
 *  resource that would be (or was) blocked, and why. Mirrors the backend's
 *  `TeardownConflictResponse`. */
export interface TeardownConflictResponse {
  resourceKind: string;
  resourceId: string;
  resourceName: string;
  reason: string;
}

/** `POST /api/workspace/teardown` response. `dryRun`/`committed`/`blocked`
 *  are always present (not `Option` on the wire); counts mean "would be /
 *  were affected" for both a dry run and a real call. Mirrors the backend's
 *  `TeardownResponse`. */
export interface TeardownResponse {
  tag: string;
  dryRun: boolean;
  committed: boolean;
  blocked: boolean;
  conflicts: TeardownConflictResponse[];
  sourcesDeleted: number;
  pipelinesDeleted: number;
  /** HEL-907 evaluator-1 CR3: dashboards now participate in tag-scoped
   *  teardown too. Replaces the stale `typesDeleted` field this interface
   *  used to claim -- the backend's `TeardownResponse` (`WorkspaceProtocol
   *  .scala`) has carried no such field since HEL-904 task 3.2 removed the
   *  `data_type` teardown branch outright; this TS mirror had drifted and
   *  was claiming a field the wire never sends (found via the CR1 grep
   *  sweep, not the original report). */
  dashboardsDeleted: number;
}

/** One entry in `POST /api/pipeline-shapes/:id/expand`'s response array —
 *  a `{kind, config}` step create-payload, 1:1 with `add_pipeline_step`'s
 *  `{type, config}` shape (`kind` here, matching the domain field name
 *  directly). Mirrors the backend's `ShapeStepExpansionResponse`. */
export interface ShapeStepExpansionResponse {
  kind: string;
  config: Record<string, unknown>;
}

/** `POST /api/pipeline-shapes/:id/expand`'s real wire envelope (HEL-934) --
 *  NOT a bare `ShapeStepExpansionResponse[]` (the pre-HEL-934 shape this
 *  file's own `expandPipelineShape` return type used to claim, a live bug:
 *  every real response is this envelope, so any caller that iterated the
 *  response directly as an array would throw at runtime the first time a
 *  shape expanded to any steps -- see HEL-907 task 3.12). `outputs` is
 *  always absent/`null` today (no shape's `expand` populates it yet) but
 *  the envelope itself is not, so this type carries it as optional for
 *  forward compatibility rather than silently dropping it. */
export interface ExpandPipelineShapeResponse {
  steps: ShapeStepExpansionResponse[];
  outputs?: unknown[];
}

// HEL-907 task 3.9: the Metric (semantic layer) CRUD types (`MetricFormat`/`MetricResponse`/`CreateMetricRequest`/`UpdateMetricRequest`)
// are REMOVED outright, along with `MetricRoutes` on the backend (deleted by HEL-904 -- `POST/PATCH/DELETE /api/metrics`
// have had no route to call since) and the retired `create_metric`/`update_metric`/`delete_metric`/`list_metrics`/`get_metric` tools.

// ── Pipeline proposal (HEL-379/381/383/385) — mirrors
// `backend/.../api/protocols/PipelineProposalProtocol.scala` /
// `PipelineAnalyzeProposalProtocol.scala` ────────────────────────────────────

/** `source` on the wire (design.md D1): EXACTLY one `config` key, selected by
 *  `type` — NOT the Scala-internal `csvConfig`/`restConfig`/`sqlConfig`/
 *  `staticConfig` four-`Option`-field shape (that split is collapsed to/from
 *  this single key by the backend's hand-written `RootJsonFormat` and has no
 *  wire presence). Either `sourceId` (existing-source branch) or `type`/
 *  `name`/`config` (inline branch) is supplied — the schema does not enforce
 *  mutual exclusivity; `propose_pipeline`'s warnings (D4) flag both-set or
 *  neither-set client-side before an apply-time 400. */
export interface PipelineProposalSource {
  sourceId?: string;
  // HEL-1073: "static" remains accepted as a write-side alias for "dataset" for one minor release.
  type?: "csv" | "rest_api" | "sql" | "static" | "dataset";
  name?: string;
  config?: Record<string, unknown>;
  /** HEL-914: request-scoped id a parentless step's `rootClientId` binds to
   *  when the proposal's `roots` has more than one element. Not persisted. */
  clientId?: string;
}

/** One step of a pipeline proposal (HEL-907 task 1.1/3.10) — mirrors the
 *  backend's `CreatePipelineTransactionalStepRequest` (P1.3/HEL-906's
 *  single-call transactional shape) verbatim. `clientId` is request-scoped
 *  only, never persisted — it lets a LATER step's `parentStepId`, or an
 *  output's `nodeStepClientId`, target this step within the same proposal. */
export interface PipelineProposalStep {
  clientId: string;
  type: string;
  config: unknown;
  parentStepId?: string | null;
  enabled?: boolean | null;
  /** HEL-913 task 9.1/R13: names WHICH `roots[]` element (by its own `clientId`) a PARENTLESS
   *  step's trunk extends -- mutually exclusive with `parentStepId` (both -> 400); unnecessary
   *  with exactly one root. Mirrors the backend's `CreatePipelineTransactionalStepRequest
   *  .rootClientId` exactly. `propose_pipeline`/`apply_pipeline_proposal` stay single-root by
   *  design (this field is simply never needed there, not forbidden). */
  rootClientId?: string | null;
}

/** One Output of a pipeline proposal (HEL-907 task 1.1/3.10) — mirrors the
 *  backend's `CreatePipelineTransactionalOutputRequest` verbatim.
 *  `nodeStepClientId` resolves against `steps[].clientId` in the same
 *  proposal; absent means a root-bound Output. */
export interface PipelineProposalOutput {
  nodeStepClientId?: string | null;
  kind: OutputKind;
  name: string;
  config?: unknown;
  /** HEL-913 task 9.1/R13: names WHICH `roots[]` element (by its own `clientId`) a root-bound
   *  Output (`nodeStepClientId` absent) attaches to -- mutually exclusive with
   *  `nodeStepClientId`; unnecessary with exactly one root. Mirrors the backend's
   *  `CreatePipelineTransactionalOutputRequest.rootClientId` exactly. */
  rootClientId?: string | null;
}

/** A pipeline proposal — the shared Proposal → Review → Apply artifact for
 *  pipelines (mirrors `DashboardProposal`). Carries no ids: nothing is
 *  created until applied via `apply_pipeline_proposal`. `outputs` is
 *  OPTIONAL — a proposal may create a pipeline with zero Outputs, to be
 *  added later via `add_output`. HEL-907 task 1.1: retargeted from the old
 *  single `outputDataTypeName` DataType contract onto Outputs. */
export interface PipelineProposal {
  pipelineName: string;
  /** HEL-914: replaces the old singular `source` outright -- no alias, no
   *  default. Non-empty. */
  roots: PipelineProposalSource[];
  steps: PipelineProposalStep[];
  outputs?: PipelineProposalOutput[];
}

/** `POST /api/pipelines/analyze-proposal` response (HEL-381) — the projected
 *  source/step schema for a not-yet-created proposal, dry (no writes, no ids
 *  minted). `steps` reuses `PipelineAnalyzeResponse["steps"]`'s exact inline
 *  per-step shape verbatim (design.md D5) — both are produced by the same
 *  backend `analyzeStepResponseFormat`, so no second, divergent type.
 *  HEL-907 task 1.1: `outputDataTypeName` dropped outright (no alias) — it
 *  was a pure echo of `PipelineProposal`'s now-removed same-named field. */
export interface PipelineAnalyzeProposalResponse {
  /** HEL-914: replaces the old singular `sourceName`/`sourceSchema` outright
   *  -- one entry per proposed root, matching the persisted-pipeline twin
   *  `PipelineAnalyzeResponse.sourceSchemas`. */
  sourceSchemas: RootSourceSchemaResponse[];
  steps: PipelineAnalyzeResponse["steps"];
  /** HEL-1235: always present (empty when none); `stepId` is the proposal's client step id. */
  warnings: AnalyzeWarning[];
}

/** One applied Output, reported back by `apply_pipeline_proposal` (HEL-907
 *  task 1.1) — mirrors the backend's `ProposalOutputSummary`. */
export interface ProposalOutputSummary {
  id: string;
  name: string;
  kind: string;
  nodeStepId?: string | null;
}

/** `POST /api/pipelines/apply-proposal` response (HEL-383, retargeted
 *  HEL-907 task 1.1) — every id created by the atomic apply, plus the
 *  synchronous run result. `source` is present only for the inline-source
 *  branch (mirrors the backend's `Option`, omitted on the wire when absent —
 *  read as `source ?? undefined`, i.e. simply check truthiness); the
 *  existing-sourceId branch has nothing new to report and omits it.
 *  `outputs` replaces the old single `outputDataTypeId: string` — a
 *  proposal can create zero, one, or many Outputs now. */
export interface PipelineProposalApplyResponse {
  /** HEL-914: one element per newly-created inline root, in root order. */
  sources: DataSourceResponse[];
  pipeline: PipelineSummaryResponse;
  outputs: ProposalOutputSummary[];
  run: RunResultResponse;
}

// ── Combined (pipeline + dashboard) proposal (HEL-387) — mirrors
// `backend/.../api/protocols/CombinedProposalProtocol.scala` ────────────────

/** A combined proposal — the shared Proposal → Review → Apply artifact for
 *  `POST /api/proposals/apply`. `dashboard`'s panels may bind to `pipeline`'s
 *  not-yet-created output DataType via the reserved `"$pipelineOutput"`
 *  sentinel in the panel's `outputId` (or, for a non-data panel,
 *  `config.outputId`) — the exact same slot `DashboardProposal` already
 *  uses for a real DataType id. Reuses `PipelineProposal`/`DashboardProposal`
 *  verbatim (design.md D1) — no new panel-level shape. */
export interface CombinedProposal {
  pipeline: PipelineProposal;
  dashboard: DashboardProposal;
}

/** `POST /api/proposals/apply` response (HEL-387) — nests each sub-service's
 *  own existing response shape verbatim (design.md D5), not a new flat
 *  shape: `pipeline` matches `PipelineProposalApplyResponse` exactly;
 *  `dashboard` matches `apply_proposal`'s own `{ dashboard, panels }`
 *  response exactly. */
export interface CombinedProposalApplyResponse {
  pipeline: PipelineProposalApplyResponse;
  dashboard: { dashboard: DashboardResponse; panels: PanelResponse[] };
}

// ── Patch set (HEL-403/406/408, consumed here by HEL-411's refinement tools)
// — mirrors `backend/.../api/protocols/PatchSetProtocol.scala` /
// `schemas/patch-sets/patch-set.schema.json` ───────────────────────────────────────────

/** Identifies the resource an `Edit` applies to. `id` is required for
 *  update/delete, absent for create (the resource does not yet exist). */
export interface EditTarget {
  // HEL-914: `dataType` retired outright (HEL-904 -- no DataType resource exists to target
  // anymore); `output` added (HEL-907 task 1.2's `output` update/delete op).
  kind: McpPatchSetTargetKind;
  id?: string;
  /** HEL-914 task 5.1: names the parent resource a not-yet-existing CHILD resource is created
   *  under -- REQUIRED for a `pipelineStep` or `output` create (both name the existing parent
   *  pipeline), OMITTED for update/delete (meaningless there) and for a `panel` create (its
   *  dashboard is `patch.dashboardId`). */
  parentId?: string;
  /** HEL-1639: create edits only -- a short name a LATER `panel` create of the same set binds to with
   *  `patch.config.outputId = "$ref:<ref>"`. */
  ref?: string;
  /** HEL-1458: opaque hash of the target's state, stamped by `propose_patch_set` on update/delete edits. Pass it
   *  through unchanged: apply answers 409 (nothing applied) when the target changed since. Never set on a create. */
  fingerprint?: string;
}

/** One targeted edit. `patch`'s real shape reuses the existing per-resource
 *  PATCH/create request shape matching `target.kind` (the same type the
 *  matching PATCH/create endpoint already decodes) — never a new shape
 *  invented for the patch-set wire format. Absent for `op: "delete"`. */
export interface Edit {
  target: EditTarget;
  op: "update" | "delete" | "create";
  patch?: Record<string, unknown>;
}

/** An ordered list of targeted edits — the shared Propose → Review → Apply
 *  artifact `propose_patch_set`/`apply_patch_set` (HEL-411) hand off between
 *  themselves, unmodified. */
export interface PatchSet {
  summary?: string;
  edits: Edit[];
}

/** One edit's outcome from `POST /api/patch-sets/apply`. */
export interface EditOutcome {
  index: number;
  status: "applied" | "rolledBack" | "recreated" | "unrecoverable";
  newId?: string | null;
  priorState?: Record<string, unknown> | null;
  resultingState?: Record<string, unknown> | null;
}

/** `POST /api/patch-sets/apply` response (HEL-406) — `failure` is present
 *  only when a mid-set edit failed and triggered a rollback. `applicationId`
 *  (HEL-413) is present exactly when `failure` is absent AND the
 *  application was successfully journaled — pass it to `undo_patch_set` to
 *  restore this apply's pre-apply state. */
export interface PatchSetApplyResponse {
  edits: EditOutcome[];
  failure?: string | null;
  applicationId?: string | null;
}

/** One edit's undo outcome from `POST /api/patch-sets/:id/undo` (HEL-413). */
export interface EditUndoOutcome {
  index: number;
  status: "restored" | "recreated" | "failed" | "notAttempted";
  newId?: string | null;
  resultingState?: Record<string, unknown> | null;
  /** HEL-1493: for a pipeline create-undo, what happened to each inline root source the apply created. */
  inlineSources?: InlineSourceUndoOutcome[];
}

/** What undoing a pipeline create did to one inline root source (HEL-1493). `reason` is set for `kept`. */
export interface InlineSourceUndoOutcome {
  id: string;
  name?: string | null;
  result: "removed" | "kept" | "alreadyGone";
  reason?: string | null;
}

/** `POST /api/patch-sets/:id/undo` response (HEL-413) — restores every
 *  journaled edit in the named application to its pre-apply state, or none
 *  of them (a conflict or structurally-unrecoverable delete edit rejects
 *  the whole call before this type is ever returned). */
export interface PatchSetUndoResponse {
  edits: EditUndoOutcome[];
}

/** `POST /api/refinements` response (HEL-411) — mirrors the backend's
 *  `RefinementResponse`. `patchSet` is already proven valid
 *  (`PatchSetPreviewService.preview`) and unapplied; `conversationId` is
 *  passed back to continue refining the same target across turns. */
export interface RefinementResult {
  patchSet: PatchSet;
  conversationId: string;
}
