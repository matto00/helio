/**
 * `get_pipeline_schedule`/`set_pipeline_schedule`/`delete_pipeline_schedule`/
 * `update_dashboard`'s tool descriptions + thin handlers (HEL-863 design.md
 * D10). Extracted out of `write.ts`, zod-free — when this was split out,
 * importing `write.ts` from a test made node die with a heap OOM at 4 GB (its
 * ~33-registration, ~1175-line Zod-schema surface was pathologically expensive
 * to type-check under Jest, as `write.test.ts`'s header records); it no longer does.
 * `write.ts` imports the descriptions and handlers below and does the actual
 * `server.registerTool` calls (Zod `inputSchema` shapes stay there — see
 * design.md D10 for why that surface was untestable by this route).
 */

import type { HelioApi } from "../helioApi.js";
import type {
  DashboardAppearance,
  DashboardCanvas,
  DashboardResponse,
  PipelineScheduleResponse,
  PutPipelineScheduleRequest,
} from "../types.js";

/** Build `set_pipeline_schedule`'s PUT body: `kind`/`expression`/`timezone`
 *  are always included; `enabled` is included ONLY when the caller actually
 *  supplied it (`!== undefined`) — design.md D5. The backend's
 *  `enabled: Option[Boolean]` normalises an absent value to `true`
 *  server-side, so sending an explicit `enabled: true` for an omitted
 *  argument would be equivalent today but would couple this layer to a
 *  server-side default it does not own. */
export function buildSetPipelineScheduleBody(args: {
  kind: string;
  expression: string;
  timezone: string;
  enabled?: boolean;
}): PutPipelineScheduleRequest {
  const body: PutPipelineScheduleRequest = {
    kind: args.kind,
    expression: args.expression,
    timezone: args.timezone,
  };
  if (args.enabled !== undefined) body.enabled = args.enabled;
  return body;
}

export const GET_PIPELINE_SCHEDULE_DESCRIPTION =
  "Read a pipeline's refresh schedule (GET /api/pipelines/:id/schedule). A pipeline with NO " +
  "schedule configured returns a 404 (surfaced as a tool error), NOT an empty/null result — " +
  "absence of a schedule is not the same as success with nothing to report. Returns the full " +
  'schedule record: id, pipelineId, kind ("cron"|"interval"), expression, enabled, timezone, ' +
  "nextRunAt, lastRunAt, createdAt, updatedAt, and, only while the system has set the schedule to " +
  "1m, slowedFrom (its former interval) and slowedReason (why).";

export const SET_PIPELINE_SCHEDULE_DESCRIPTION =
  "Create or replace a pipeline's refresh schedule (PUT /api/pipelines/:id/schedule) — this is " +
  "an UPSERT: calling it again for the same pipeline replaces the existing schedule in place and " +
  "keeps its id, it does not create a second schedule or error if one already exists. `kind` is " +
  'either "cron" or "interval". For `kind: "cron"`, `expression` is a standard 5-field cron ' +
  'string in the order `minute hour day-of-month month day-of-week` (e.g. "0 9 * * *" for daily ' +
  "at 9am), each field a `*`, a number, a `lo-hi` range, or a `base/step` (comma-separable). For " +
  '`kind: "interval"`, `expression` is `<n><unit>` where unit is one of s/m/h/d and n > 0 (e.g. ' +
  '"15m", "1d"). The shortest interval is 5 seconds. An interval under 60 seconds is a live ' +
  "schedule: how many an account may have depends on its plan, and it is refused for an expensive " +
  "pipeline (AI, write-back or content-conversion steps, more than 20 steps or 1,000 rows, more " +
  "than 1 MB of saved rows per run, or a BigQuery, Snowflake, Cloud Storage or S3 source). " +
  '`timezone` is a required IANA zone id (e.g. "America/Los_Angeles", "UTC") ' +
  '— there is no default, since which zone "daily" means is a decision only the caller can make. ' +
  "`enabled` is optional and defaults to true when omitted. IMPORTANT asymmetry: changing `kind`, " +
  "`expression`, or `timezone` RESETS the schedule's next firing time; toggling `enabled` alone " +
  "PRESERVES it. This tool does not re-validate the cron/interval grammar client-side — a malformed " +
  "`expression` is rejected by the backend with a descriptive error naming the problem.";

export const DELETE_PIPELINE_SCHEDULE_DESCRIPTION =
  "Delete a pipeline's refresh schedule (DELETE /api/pipelines/:id/schedule). Deleting a schedule " +
  "that does not exist is an error (404), not a no-op success — the pipeline itself is never " +
  "deleted, only its schedule. Returns { deleted: true, pipelineId }.";

export const UPDATE_DASHBOARD_DESCRIPTION =
  "Update an existing dashboard's name and/or appearance (PATCH /api/dashboards/:id). Accepts " +
  "`dashboardId` (required), `name` (optional, non-empty) and `appearance` (optional object " +
  "`{background, gridBackground}`, each a CSS colour string); at least one of `name`/" +
  "`appearance` is required, and only the fields you supply are sent. The backend REPLACES the " +
  "whole appearance: a missing key would silently reset to `transparent`, so `appearance` " +
  "requires BOTH `background` and `gridBackground`; to change only one, read the current values " +
  "first with get_dashboard (its `appearance`) and send both. A blank string means the default " +
  "`transparent`. `appearance.canvas` is the optional background canvas, one of a gradient " +
  '`{kind:"gradient", stops:[2-3 "#rrggbb"], direction}`, a texture `{kind:"texture", texture:' +
  '"grain"|"paper"}` or an image `{kind:"image", uploadId, fit:"cover"|"contain"}` (an upload ' +
  "you own; a foreign or missing one is refused with a 400 and nothing changes). Set: pass a " +
  "`canvas` object. Clear: pass `canvas: null`. Keep: omit `canvas`, and this tool first reads " +
  "the stored canvas from the dashboards list and resends it with your colours (if the dashboard " +
  "cannot be read it fails and changes nothing). That read-then-write is not atomic: if the " +
  "dashboard's canvas is changed by someone else in between, the last writer wins. Appearance is " +
  "the same stored field the web UI edits, so a UI change is visible " +
  "through get_dashboard and vice versa. This tool does not accept `layout`; layout has its own " +
  "dedicated tools (update_dashboard_layout, auto_layout_dashboard). The dashboard's id is " +
  "unchanged by a rename, so any saved link built from the id keeps resolving. Returns the " +
  "updated dashboard.";

export function getPipelineScheduleHandler(
  api: HelioApi,
  pipelineId: string,
): Promise<PipelineScheduleResponse> {
  return api.getPipelineSchedule(pipelineId);
}

export function setPipelineScheduleHandler(
  api: HelioApi,
  input: {
    pipelineId: string;
    kind: string;
    expression: string;
    timezone: string;
    enabled?: boolean;
  },
): Promise<PipelineScheduleResponse> {
  return api.setPipelineSchedule(
    input.pipelineId,
    buildSetPipelineScheduleBody({
      kind: input.kind,
      expression: input.expression,
      timezone: input.timezone,
      enabled: input.enabled,
    }),
  );
}

export function deletePipelineScheduleHandler(
  api: HelioApi,
  pipelineId: string,
): Promise<{ deleted: true; pipelineId: string }> {
  return api.deletePipelineSchedule(pipelineId);
}

export type UpdateDashboardAppearanceInput = {
  background: string;
  gridBackground: string;
  /** An object sets the canvas, `null` clears it, absent keeps the stored one. */
  canvas?: DashboardCanvas | null;
};

const KEEP_READ_PAGE = 200;

/** The stored canvas of one dashboard, read from the dashboards LIST (the record the owner's list carries), paged until the
 *  id is found. Never `/export` or a per-id read. Not found fails closed: a PATCH would REPLACE and so silently clear it. */
async function readStoredCanvas(
  api: HelioApi,
  dashboardId: string,
): Promise<DashboardCanvas | undefined> {
  for (let offset = 0; ; offset += KEEP_READ_PAGE) {
    const page = await api.listDashboards(KEEP_READ_PAGE, offset);
    const record = page.items.find((d) => d.id === dashboardId);
    if (record) return record.appearance.canvas;
    if (page.items.length === 0 || offset + KEEP_READ_PAGE >= page.total) break;
  }
  throw new Error(
    `update_dashboard: could not read dashboard ${dashboardId} to keep its background canvas, so nothing was changed. ` +
      "Pass appearance.canvas explicitly (an object to set, null to clear) or check the id.",
  );
}

export async function updateDashboardHandler(
  api: HelioApi,
  input: { dashboardId: string; name?: string; appearance?: UpdateDashboardAppearanceInput },
): Promise<DashboardResponse> {
  const { dashboardId, name, appearance } = input;
  if (name === undefined && appearance === undefined) {
    throw new Error("update_dashboard needs at least one of `name` or `appearance`.");
  }
  let sent: DashboardAppearance | undefined;
  if (appearance !== undefined) {
    for (const key of ["background", "gridBackground"] as const) {
      if (typeof appearance[key] !== "string") {
        throw new Error(
          `update_dashboard: appearance requires both background and gridBackground (missing ${key}); ` +
            "the backend replaces the whole appearance.",
        );
      }
    }
    const { background, gridBackground, canvas } = appearance;
    const kept =
      canvas === undefined ? await readStoredCanvas(api, dashboardId) : (canvas ?? undefined);
    sent = { background, gridBackground, ...(kept ? { canvas: kept } : {}) };
  }
  return api.updateDashboard(dashboardId, {
    ...(name !== undefined ? { name } : {}),
    ...(sent !== undefined ? { appearance: sent } : {}),
  });
}
