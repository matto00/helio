import { invalidateAll, invalidatePipeline } from "../../panels/state/outputFreshness";
import type {
  PipelineStep,
  PipelineStepConfig,
  PipelineRoot,
  PipelineStepKind,
  PipelineSummary,
  RemovePipelineRootResponse,
} from "../types/pipelineStep";
import { httpClient } from "../../../services/httpClient";
import { runReadGet } from "../../../services/runReadBatch";

// HEL-1966: the run/analyze/preview calls and the permission/schedule/catalog calls live in sibling modules
// and are re-exported here, so every importer (and every `jest.mock` of this path) keeps this module.
export {
  runPipeline,
  fetchRunStatus,
  normalizeRunRecord,
  fetchRunHistory,
  analyzePipeline,
  fetchStepPreview,
} from "./pipelineServiceRuns";
export type { RunResult, StepPreviewResponse } from "./pipelineServiceRuns";
export {
  listPipelinePermissions,
  grantPipelinePermission,
  revokePipelinePermission,
  getPipelineSchedule,
  putPipelineSchedule,
  deletePipelineSchedule,
  getPipelineShapeCatalog,
  expandPipelineShape,
  getPipelineStepCatalog,
  getLiveScheduleLimits,
} from "./pipelineServiceAccess";

export async function getPipelines(): Promise<PipelineSummary[]> {
  // HEL-2077: the shared-inclusive list. Every item carries `accessRole`; readers that must see only the caller's own
  // pipelines go through `selectOwnedPipelines`.
  const response = await httpClient.get<PipelineSummary[]>("/api/pipelines", {
    params: { include: "shared" },
  });
  return response.data;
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

export function getPipelineById(
  id: string,
  options: { join?: boolean } = {},
): Promise<PipelineSummary> {
  // HEL-2276 D10: the dashboard meta row's read (`join`) goes in one request with the page's other reads.
  return runReadGet(
    { kind: "pipeline", pipelineId: id },
    async () => {
      const response = await httpClient.get<PipelineSummary>(`/api/pipelines/${id}`);
      return response.data;
    },
    (body) => body as PipelineSummary,
    options.join === true,
  );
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
