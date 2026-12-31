// Pipeline permission, schedule, shape-catalog and step-catalog API calls (split out of pipelineService.ts, HEL-1966; moved verbatim).

import type { GrantRole, PermissionGrant } from "../types/pipelineStep";
import type {
  LiveScheduleLimits,
  PipelineSchedule,
  PutPipelineScheduleRequest,
} from "../types/pipelineSchedule";
import { invalidatePipeline } from "../../panels/state/outputFreshness";
import type {
  ExpandPipelineShapeResponse,
  PipelineShapeCatalogEntry,
} from "../types/pipelineShape";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import { httpClient } from "../../../services/httpClient";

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
  // An Output's `live` flag follows its pipeline's schedule, so held Output metadata is now out of date.
  invalidatePipeline(pipelineId);
  return normalizeSchedule(response.data);
}

/** DELETE /api/pipelines/:id/schedule. */
export async function deletePipelineSchedule(pipelineId: string): Promise<void> {
  await httpClient.delete(`/api/pipelines/${pipelineId}/schedule`);
  invalidatePipeline(pipelineId);
}

/** GET /api/pipeline-schedules/live-limits: the caller's fastest interval, live schedule limit and use. */
export async function getLiveScheduleLimits(): Promise<LiveScheduleLimits> {
  const response = await httpClient.get<LiveScheduleLimits>("/api/pipeline-schedules/live-limits");
  return response.data;
}

/** GET /api/pipeline-shapes — the registry of smart-pipeline-shape kinds
 *  (`passthrough`, `single-row`, `top-n`, `time-series`, `pivot-matrix` at
 *  time of writing). Registry-style reference data, not app state — mirrors
 *  `connectorService.listConnectorBrands()`'s direct-service-call pattern (no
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
