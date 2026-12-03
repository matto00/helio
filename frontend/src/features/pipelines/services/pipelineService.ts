import { invalidateAll, invalidatePipeline } from "../../panels/state/outputFreshness";
import type {
  AssertionSummary,
  GrantRole,
  PermissionGrant,
  Pipeline,
  PipelineAnalyzeResponse,
  PipelineRunRecord,
  PipelineStep,
  PipelineStepConfig,
  PipelineRoot,
  PipelineStepKind,
  PipelineSummary,
  RemovePipelineRootResponse,
  RunStatusResponse,
} from "../types/pipelineStep";
import type { PipelineSchedule, PutPipelineScheduleRequest } from "../types/pipelineSchedule";
import type {
  ExpandPipelineShapeResponse,
  PipelineShapeCatalogEntry,
} from "../types/pipelineShape";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import { httpClient } from "../../../services/httpClient";

export async function getPipelines(): Promise<PipelineSummary[]> {
  const response = await httpClient.get<PipelineSummary[]>("/api/pipelines");
  return response.data;
}

export async function fetchPipelines(): Promise<Pipeline[]> {
  const summaries = await getPipelines();
  return summaries.map((s) => ({ id: s.id, name: s.name }));
}

export interface CreatePipelinePayload {
  name: string;
  // HEL-969: HEL-913 replaced the scalar source-id request field
  // with a non-empty `roots[]` array (`CreatePipelineRequest`,
  // `PipelineProtocol.scala`) -- this flow still authors exactly one source,
  // so it always posts a single-element array.
  roots: { sourceId: string }[];
  /** HEL-908 task 7.2 -- optional now: `CreatePipelineRequest` on the shipped
   *  backend has no `outputDataTypeName` field at all (verified against
   *  `PipelineProtocol.scala` -- HEL-903 dropped DataType-per-pipeline as
   *  the panel-binding concept). Kept only for the still-live legacy
   *  DataType-bound panel-creation wizard (`ShapeInstantiateStep.tsx`,
   *  outside this ticket's scope) which still sends it; the new-pipeline
   *  flow this ticket builds omits it entirely. */
  outputDataTypeName?: string;
}

export async function createPipeline(payload: CreatePipelinePayload): Promise<PipelineSummary> {
  const response = await httpClient.post<PipelineSummary>("/api/pipelines", payload);
  return response.data;
}

export async function getPipelineById(id: string): Promise<PipelineSummary> {
  const response = await httpClient.get<PipelineSummary>(`/api/pipelines/${id}`);
  return response.data;
}

/** HEL-412: `enabled` is always serialized by the backend, but this
 *  normalizes defensively at the service boundary anyway — mirrors
 *  `normalizeSchedule`/`normalizeRunRecord`'s existing Option-omission
 *  precedent above rather than trusting every caller to special-case
 *  `undefined`. */
function normalizePipelineStep(step: PipelineStep): PipelineStep {
  return { ...step, enabled: step.enabled ?? true };
}

export async function getPipelineSteps(id: string): Promise<PipelineStep[]> {
  const response = await httpClient.get<PipelineStep[]>(`/api/pipelines/${id}/steps`);
  return response.data.map(normalizePipelineStep);
}

export async function updatePipeline(id: string, name: string): Promise<PipelineSummary> {
  const response = await httpClient.patch<PipelineSummary>(`/api/pipelines/${id}`, { name });
  invalidatePipeline(id);
  return response.data;
}

export async function deletePipeline(id: string): Promise<void> {
  await httpClient.delete(`/api/pipelines/${id}`);
  invalidatePipeline(id);
}

/** What `createPipelineStep` resolves to (HEL-1345): the step plus the ids the insert re-parented
 *  (`reparentedStepIds`, create-only). The service always populates it (`[]` when none); it is
 *  optional in the type so existing step-shaped mocks stay valid. */
export type CreatedPipelineStep = PipelineStep & { reparentedStepIds?: string[] };

/** CS2c-3a — `type` discriminator + typed `config` object. The old
 *  stringified-JSON `config` path is gone; callers pass typed configs
 *  directly.
 *
 *  HEL-410: `position` is an optional list index into the pipeline's current
 *  step order (0 = first, count = append). Omitted from the payload when
 *  undefined so the wire stays byte-identical for the existing append path.
 *
 *  HEL-908 task 3.4: `parentStepId`, when passed, anchors the new step as a
 *  tail off that step instead of extending the trunk (backend precedence —
 *  `CreatePipelineStepRequest.parentStepId` wins over `position` when both
 *  are present, so `position` is omitted whenever `parentStepId` is given). */
export async function createPipelineStep(
  pipelineId: string,
  type: PipelineStepKind,
  config: PipelineStepConfig,
  position?: number,
  parentStepId?: string,
  // HEL-908: only meaningful alongside `parentStepId` — `true` attaches the new step as a
  // genuine NEW branch (tail) off `parentStepId` without reparenting its existing children
  // (backend `attachTailInternal`); absent/false preserves the pre-existing splice-insert
  // behavior (insert-directly-after, reparenting the anchor's existing children).
  attachAsTail?: boolean,
  // HEL-968: only meaningful WITHOUT `parentStepId` -- names which root a new root-level
  // step attaches to. The backend's `CreatePipelineStepRequest.rootId` is REQUIRED once a
  // pipeline has more than one root (a bare root-level create is a named 400 there,
  // "This pipeline has N roots -- name one via rootId, or anchor via parentStepId") --
  // ignored server-side when `parentStepId` is also given (root is derived from the parent).
  rootId?: string,
): Promise<CreatedPipelineStep> {
  const response = await httpClient.post<CreatedPipelineStep>(
    `/api/pipelines/${pipelineId}/steps`,
    {
      type,
      config,
      ...(parentStepId !== undefined
        ? { parentStepId }
        : position === undefined
          ? {}
          : { position }),
      ...(parentStepId !== undefined && attachAsTail ? { attachAsTail: true } : {}),
      ...(parentStepId === undefined && rootId !== undefined ? { rootId } : {}),
    },
  );
  invalidatePipeline(pipelineId);
  // HEL-1345 D5 — the create response lists the existing steps the insert re-parented
  // (`reparentedStepIds`, create-only; `[]` when none). Surface it so the editor can apply the
  // server's delta; `[]` when absent so older mocks/responses keep working.
  return {
    ...normalizePipelineStep(response.data),
    reparentedStepIds: response.data.reparentedStepIds ?? [],
  };
}

export async function updatePipelineStep(
  stepId: string,
  config: PipelineStepConfig,
): Promise<PipelineStep> {
  const response = await httpClient.patch<PipelineStep>(`/api/pipeline-steps/${stepId}`, {
    config,
  });
  invalidateAll();
  return normalizePipelineStep(response.data);
}

/** HEL-412 — `PATCH /api/pipeline-steps/:id` with `{enabled}` only. Kept as
 *  a sibling function (not an options object on `updatePipelineStep`) so the
 *  existing config-only signature stays intact for `useStepCardState`'s
 *  per-op-kind editors. */
export async function updatePipelineStepEnabled(
  stepId: string,
  enabled: boolean,
): Promise<PipelineStep> {
  const response = await httpClient.patch<PipelineStep>(`/api/pipeline-steps/${stepId}`, {
    enabled,
  });
  invalidateAll();
  return normalizePipelineStep(response.data);
}

/** HEL-412 — `POST /api/pipeline-steps/:id/duplicate` (no request body).
 *  Returns the created clone, positioned directly after the original. */
export async function duplicatePipelineStep(stepId: string): Promise<PipelineStep> {
  const response = await httpClient.post<PipelineStep>(`/api/pipeline-steps/${stepId}/duplicate`);
  invalidateAll();
  return normalizePipelineStep(response.data);
}

export async function deletePipelineStep(stepId: string): Promise<void> {
  await httpClient.delete(`/api/pipeline-steps/${stepId}`);
  invalidateAll();
}

/** HEL-968 task 7.1 — `POST /api/pipelines/:id/roots` (R6). One shape, not
 *  two: `body` is the SAME `roots[]` element shape `createPipeline` already
 *  sends -- `{ sourceId }`. The backend's `CreatePipelineRootRequest` also
 *  accepts an inline source spec, but this client never composes one
 *  directly, mirroring `createPipeline`'s own convention (design.md D4):
 *  the "+ root"/"new pipeline" inline-source flow always creates the real
 *  `DataSource` row via `AddSourceModal` first and sends its `sourceId`
 *  here, the same way `CreatePipelineModal` does. Returns the new root
 *  (`id`/`dataSourceId`/`dataSourceName`), appended at the end
 *  (`position = n`). */
export async function addPipelineRoot(
  pipelineId: string,
  body: { sourceId: string },
): Promise<PipelineRoot> {
  const response = await httpClient.post<PipelineRoot>(`/api/pipelines/${pipelineId}/roots`, body);
  invalidatePipeline(pipelineId);
  return response.data;
}

/** HEL-968 task 7.1 — `DELETE /api/pipelines/:id/roots/:rootId` (R7). The
 *  response reports what the removal destroyed (`removedStepCount`,
 *  `removedOutputCount`) so the caller can surface it -- the server's own
 *  count, never re-derived client-side (design.md D5). Rejects (never
 *  silently no-ops) on the last root, or on a surviving lane referencing a
 *  node this removal would delete -- both named 4xx responses the caller
 *  renders verbatim. */
export async function removePipelineRoot(
  pipelineId: string,
  rootId: string,
): Promise<RemovePipelineRootResponse> {
  const response = await httpClient.delete<RemovePipelineRootResponse>(
    `/api/pipelines/${pipelineId}/roots/${rootId}`,
  );
  invalidatePipeline(pipelineId);
  return response.data;
}

/** HEL-407 — `PUT /api/pipelines/:id/steps/order`. `stepIds` is the
 *  pipeline's persisted step ids in their new relative order (a full,
 *  idempotent replacement — must be exactly a permutation of the pipeline's
 *  current step ids). Returns the full reordered step list. */
export async function reorderPipelineSteps(
  pipelineId: string,
  stepIds: string[],
): Promise<PipelineStep[]> {
  const response = await httpClient.put<PipelineStep[]>(
    `/api/pipelines/${pipelineId}/steps/order`,
    { stepIds },
  );
  invalidatePipeline(pipelineId);
  return response.data.map(normalizePipelineStep);
}

export interface RunResult {
  rowCount: number;
  rows: Record<string, unknown>[];
  stepRowCounts: Record<string, number>;
  sourceRowCount: number;
  /** HEL-861: `true` when this run's source read (or a join/union/lookup secondary source read)
   *  was capped by the backend's 1000-row run limit — the run's rowCount/results describe only a
   *  partial population, not the full source. */
  sourceTruncated?: boolean;
  sourceAvailableRowCount?: number;
  /** Server-composed, ready-to-render sentence explaining exactly what was read vs. what exists.
   *  Render verbatim — do not re-derive wording client-side. */
  truncationNotice?: string;
  /** HEL-1696: `rows` is a preview of at most 10 rows; `rowCount` is the true total and this is `true` when they differ.
   *  Optional so a client tolerates an older server that never sends it. */
  rowsTruncated?: boolean;
}

export async function runPipeline(pipelineId: string, dryRun?: boolean): Promise<RunResult> {
  const url = dryRun
    ? `/api/pipelines/${pipelineId}/run?dry=true`
    : `/api/pipelines/${pipelineId}/run`;
  const response = await httpClient.post<RunResult>(url);
  invalidatePipeline(pipelineId);
  return response.data;
}

export async function fetchRunStatus(
  pipelineId: string,
  runId: string,
): Promise<RunStatusResponse> {
  const response = await httpClient.get<RunStatusResponse>(
    `/api/pipelines/${pipelineId}/runs/${runId}`,
  );
  return response.data;
}

/** Zero-valued fallback for a run's `assertions` summary — mirrors the
 *  backend's own `AssertionSummary()` default (HEL-576, design.md Decision 1). */
const EMPTY_ASSERTION_SUMMARY: AssertionSummary = {
  passed: 0,
  warnFailed: 0,
  errorFailed: 0,
  failures: [],
};

/** HEL-417: `triggerSource` is server-side-defaulted and non-optional in the
 *  Scala wire shape, so a compliant backend always sends it — but normalize
 *  defensively at this boundary anyway (a legacy/mocked response omitting the
 *  field would otherwise surface as `undefined` in the UI) rather than trust
 *  every caller to special-case it, mirroring `normalizeSchedule`'s
 *  Option=None-omission precedent above. `assertions` (HEL-576) gets the same
 *  defensive treatment. */
export function normalizeRunRecord(run: PipelineRunRecord): PipelineRunRecord {
  return {
    ...run,
    triggerSource: run.triggerSource ?? "manual",
    // The route omits these when unset (no explicit nulls on the wire); the client type is `T | null`.
    completedAt: run.completedAt ?? null,
    rowCount: run.rowCount ?? null,
    errorLog: run.errorLog ?? null,
    assertions: run.assertions ?? EMPTY_ASSERTION_SUMMARY,
  };
}

export async function fetchRunHistory(pipelineId: string): Promise<PipelineRunRecord[]> {
  const response = await httpClient.get<PipelineRunRecord[]>(
    `/api/pipelines/${pipelineId}/run-history`,
  );
  return response.data.map(normalizeRunRecord);
}

export async function analyzePipeline(pipelineId: string): Promise<PipelineAnalyzeResponse> {
  const response = await httpClient.get<PipelineAnalyzeResponse>(
    `/api/pipelines/${pipelineId}/analyze`,
  );
  return response.data;
}

export interface StepPreviewResponse {
  rows: Record<string, unknown>[];
  rowCount: number;
}

export async function fetchStepPreview(
  pipelineId: string,
  stepId: string,
): Promise<StepPreviewResponse> {
  const response = await httpClient.get<StepPreviewResponse>(
    `/api/pipelines/${pipelineId}/steps/${stepId}/preview`,
  );
  return response.data;
}

/** List all sharing grants for a pipeline. Owner-only. */
export async function listPipelinePermissions(pipelineId: string): Promise<PermissionGrant[]> {
  const response = await httpClient.get<{ items: PermissionGrant[] }>(
    `/api/pipelines/${pipelineId}/permissions`,
  );
  return response.data.items;
}

/** Grant a role to a user on a pipeline. Owner-only. */
export async function grantPipelinePermission(
  pipelineId: string,
  granteeId: string,
  role: GrantRole,
): Promise<PermissionGrant> {
  const response = await httpClient.post<PermissionGrant>(
    `/api/pipelines/${pipelineId}/permissions`,
    { granteeId, role },
  );
  return response.data;
}

/** Revoke a user's grant on a pipeline. Owner-only. */
export async function revokePipelinePermission(
  pipelineId: string,
  granteeId: string,
): Promise<void> {
  await httpClient.delete(`/api/pipelines/${pipelineId}/permissions/${granteeId}`);
}

/** spray-json's default `Option` formatter omits `None` fields from the wire
 *  entirely rather than serializing `null` (documented codebase gotcha) — the
 *  backend's `nextRunAt`/`lastRunAt` are `Option[String]`, so an unset value
 *  deserializes as `undefined`, not `null`. Normalize both to `string | null`
 *  here, at the service boundary, so no caller has to special-case
 *  `undefined` vs `null` (and the declared `PipelineSchedule` type stays
 *  accurate to what callers actually receive). */
function normalizeSchedule(schedule: PipelineSchedule): PipelineSchedule {
  return {
    ...schedule,
    nextRunAt: schedule.nextRunAt ?? null,
    lastRunAt: schedule.lastRunAt ?? null,
  };
}

/** GET /api/pipelines/:id/schedule. Callers handle the 404 "no schedule" case
 *  (see `fetchPipelineSchedule` thunk in `pipelinesSlice.ts`) — this function
 *  lets the axios rejection propagate rather than swallowing it here. */
export async function getPipelineSchedule(pipelineId: string): Promise<PipelineSchedule> {
  const response = await httpClient.get<PipelineSchedule>(`/api/pipelines/${pipelineId}/schedule`);
  return normalizeSchedule(response.data);
}

/** PUT /api/pipelines/:id/schedule — creates or replaces the pipeline's schedule (upsert). */
export async function putPipelineSchedule(
  pipelineId: string,
  request: PutPipelineScheduleRequest,
): Promise<PipelineSchedule> {
  const response = await httpClient.put<PipelineSchedule>(
    `/api/pipelines/${pipelineId}/schedule`,
    request,
  );
  return normalizeSchedule(response.data);
}

/** DELETE /api/pipelines/:id/schedule. */
export async function deletePipelineSchedule(pipelineId: string): Promise<void> {
  await httpClient.delete(`/api/pipelines/${pipelineId}/schedule`);
}

/** GET /api/pipeline-shapes — the registry of smart-pipeline-shape kinds
 *  (`passthrough`, `single-row`, `top-n`, `time-series`, `pivot-matrix` at
 *  time of writing). Registry-style reference data, not app state — mirrors
 *  `connectorService.listConnectors()`'s direct-service-call pattern (no
 *  Redux slice). */
export async function getPipelineShapeCatalog(): Promise<PipelineShapeCatalogEntry[]> {
  const response = await httpClient.get<PipelineShapeCatalogEntry[]>("/api/pipeline-shapes");
  return response.data;
}

/** POST /api/pipeline-shapes/:id/expand — turns a shape id + params into a
 *  `{steps, outputs?}` payload (HEL-908 design.md Decision 11 — NOT a bare
 *  step array; verified against `ExpandPipelineShapeResponse`). Lets a
 *  non-2xx response (422 invalid params, 404 unknown shape id) propagate as
 *  an axios rejection rather than swallowing it here, matching
 *  `getPipelineSchedule`'s "callers handle it" precedent —
 *  `ShapePickerModal` surfaces the message inline (design.md Decision 6 /
 *  HEL-336 defect guard). */
export async function expandPipelineShape(
  shapeId: string,
  params: Record<string, unknown>,
): Promise<ExpandPipelineShapeResponse> {
  const response = await httpClient.post<ExpandPipelineShapeResponse>(
    `/api/pipeline-shapes/${shapeId}/expand`,
    { params },
  );
  return response.data;
}

/** GET /api/pipeline-step-catalog (HEL-1136 design.md Decision 2) — the registry of add-step
 *  kinds the palette renders, server-grouped/described/authorability-flagged. Registry-style
 *  reference data, not app state — a direct service call with no Redux slice, mirroring
 *  `getPipelineShapeCatalog` immediately above. */
export async function getPipelineStepCatalog(): Promise<PipelineStepCatalog> {
  const response = await httpClient.get<PipelineStepCatalog>("/api/pipeline-step-catalog");
  return response.data;
}
