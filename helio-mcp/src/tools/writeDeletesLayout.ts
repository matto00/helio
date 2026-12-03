/**
 * The remaining delete tools and the dashboard layout tools.
 *
 * A contiguous run of `registerWriteTools`' registrations, split from `write.ts` (HEL-1945) with
 * bodies and order unchanged; `write.ts` calls this at the run's original position.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import {
  LAYOUT_BREAKPOINTS,
  updateDashboardLayoutHandler,
  type LayoutBreakpoint,
} from "./layoutHandlers.js";
import { registerMovePanelsTool } from "./movePanels.js";
import { guarded } from "./writeResult.js";

export function registerWriteLayoutTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "delete_data_source",
    {
      title: "Delete data source",
      description:
        "Permanently delete a data source (DELETE /api/data-sources/:id). Refused with a 409 " +
        "whenever the source is still referenced by ANY configuration: a pipeline ROOT (sole or one of " +
        "several), a join / lookup / union step whose secondary input is this source, an upsert step " +
        "whose target is this existing source, or a FORM panel bound to it. Nothing is deleted in " +
        "that case. The 409 names the referencing pipelines (with the reference kinds each holds: " +
        "root, join, lookup, union, upsertTarget) and form panels you can see, and says how many " +
        "references you cannot see (those still block, unnamed). To proceed, clear each reference " +
        "and retry: a root via remove_root (a pipeline's last root cannot be removed -- delete that " +
        "pipeline with delete_pipeline instead); a join/lookup/union secondary input or an upsert " +
        "target via update_pipeline_step (point it at another source or a lane) or " +
        "delete_pipeline_step; a form panel via update_panel (bind it elsewhere) or delete_panel. " +
        "An unreferenced source deletes immediately. Irreversible.",
      inputSchema: { dataSourceId: z.string().min(1) },
    },
    ({ dataSourceId }) => guarded(() => api.deleteDataSource(dataSourceId)),
  );

  server.registerTool(
    "delete_panel",
    {
      title: "Delete panel",
      description:
        "Permanently delete a single panel from its dashboard (DELETE /api/panels/:id). Does not " +
        "affect the dashboard or the Output the panel was bound to. Irreversible.",
      inputSchema: { panelId: z.string().min(1) },
    },
    ({ panelId }) => guarded(() => api.deletePanel(panelId)),
  );

  server.registerTool(
    "delete_pipeline",
    {
      title: "Delete pipeline",
      description:
        "Permanently delete a pipeline (DELETE /api/pipelines/:id). This CASCADES to the pipeline's " +
        "steps, run history, AND its Outputs (and their placements) — unlike the retired DataType " +
        "model, an Output has no independent lifecycle from its producing pipeline. Owner-only. " +
        "Irreversible.",
      inputSchema: { pipelineId: z.string().min(1) },
    },
    ({ pipelineId }) => guarded(() => api.deletePipeline(pipelineId)),
  );

  server.registerTool(
    "delete_pipeline_step",
    {
      title: "Delete pipeline step",
      description:
        "Permanently delete a single pipeline transform step (DELETE /api/pipeline-steps/:stepId). " +
        "NOTE: a step is addressed by its OWN id at a flat top-level path, not nested under its " +
        "pipeline — pass the step id (from get_pipeline / add_pipeline_step), not the pipeline id. " +
        "Under the tree model (parentStepId), deleting a step ALSO deletes every descendant step " +
        "branching off it — the response's removedTailStepCount reports how many descendants were " +
        "removed alongside the named step, so you always know the true blast radius. Re-run the " +
        "pipeline afterward to reflect the change. Irreversible.",
      inputSchema: { stepId: z.string().min(1) },
    },
    ({ stepId }) => guarded(() => api.deletePipelineStep(stepId)),
  );

  // ── Layout ────────────────────────────────────────────────────────────────

  const layoutItemSchema = z.object({
    panelId: z.string().min(1),
    x: z.number().int().min(0),
    y: z.number().int().min(0),
    w: z.number().int().positive(),
    h: z.number().int().positive(),
  });
  const breakpointSchema = z.enum(LAYOUT_BREAKPOINTS as [LayoutBreakpoint, ...LayoutBreakpoint[]]);

  server.registerTool(
    "update_dashboard_layout",
    {
      title: "Update dashboard grid layout (per breakpoint)",
      description:
        "Position/size a dashboard's panels on its responsive grid (PATCH /api/dashboards/:id). " +
        "Each breakpoint has its own column count: lg 12, md 10, sm 6, xs 2 (x + w must fit within " +
        "it; y/h are row units). Pass `items` [{panelId,x,y,w,h}] with an optional `breakpoint` " +
        "(default `lg`) to set ONE breakpoint, or `layouts` {lg?,md?,sm?,xs?} to set several in one " +
        "call. Only the breakpoint(s) you name are written; every other breakpoint is left exactly " +
        "as stored (so you can repair `xs` without touching `lg`). The listed items become that " +
        "breakpoint's COMPLETE layout — a panel you leave out of a breakpoint you set loses its " +
        "position there. The server REJECTS (400, nothing saved, no clamping) a breakpoint whose " +
        "items overlap or exceed its columns, and the error names the breakpoint and the panel " +
        "ids. BREAKING vs. earlier versions: without `breakpoint` only `lg` is set (it no longer " +
        "copies the same placement to all four breakpoints). REQUIRED `expectedLayoutVersion`: the " +
        "`layoutVersion` of the dashboard as you last read it (list_dashboards / get_dashboard, or " +
        "the `layoutVersion` on a previous layout result). If the layout changed since (a browser " +
        "tab or another agent), nothing is saved and you get an error result `layout_conflict` " +
        "carrying the current `dashboard` (with its newer `layoutVersion`): recompute against " +
        "`dashboard.layout` and call again with that version. The write is never retried for you. " +
        "Returns the updated dashboard (including its new `layoutVersion`). " +
        "Create + bind panels first, then call this with their ids. To move or resize only some " +
        "panels without sending the full list or a version, use move_panels.",
      inputSchema: {
        dashboardId: z.string().min(1),
        expectedLayoutVersion: z.number().int().min(0),
        items: z.array(layoutItemSchema).min(1).optional(),
        breakpoint: breakpointSchema.optional(),
        layouts: z
          .object({
            lg: z.array(layoutItemSchema).optional(),
            md: z.array(layoutItemSchema).optional(),
            sm: z.array(layoutItemSchema).optional(),
            xs: z.array(layoutItemSchema).optional(),
          })
          .optional(),
      },
    },
    ({ dashboardId, expectedLayoutVersion, items, breakpoint, layouts }) =>
      guarded(() =>
        updateDashboardLayoutHandler(api, {
          dashboardId,
          expectedLayoutVersion,
          items,
          breakpoint,
          layouts,
        }),
      ),
  );

  server.registerTool(
    "auto_layout_dashboard",
    {
      title: "Auto-pack panel sizes into a non-overlapping layout",
      description:
        "Server-side geometry helper (POST /api/dashboards/:id/auto-layout) that replaces having to " +
        "compute panel positions yourself — pass ONLY sizes ([{panelId,w,h}], no x/y) and the backend " +
        "flows them left-to-right on a 12-column grid (configurable via `cols`), wrapping to a new row " +
        "when one fills, widening a nearly-full row to close a ragged right edge, and clamping any " +
        "out-of-bounds size to its panel kind's readable min/max (e.g. a chart too short to show its " +
        "axis labels). Input order IS visual order. Panels omitted from `items` keep their current " +
        "saved position and packed items are placed below them; a `panelId` not on the target " +
        "dashboard is rejected with 400 (surfaced verbatim, nothing persisted). Breakpoint-aware: " +
        "without `breakpoint`, EVERY breakpoint (lg 12 / md 10 / sm 6 / xs 2 columns) is packed " +
        "independently at its own column count, with `w` given in `cols` units (default 12) and " +
        "scaled per breakpoint, so no item can overflow xs; with `breakpoint` only that breakpoint " +
        "is packed (`w` in its own column units) and the others are untouched. " +
        "Create/place panels first (create_pipeline + place_outputs / create_content_panel), then " +
        "call this with their ids and your chosen sizes — no need to reimplement " +
        "shelf-packing/clamping client-side. OPTIONAL `expectedLayoutVersion`: pass the " +
        "`layoutVersion` you last read when you hold one (each panel create bumps it, so a version " +
        "read before creating panels is stale; use the `layoutVersion` place_outputs returns, or " +
        "re-read). If it no longer matches, nothing is saved and you get an error result " +
        "`layout_conflict` carrying the current `dashboard`; re-plan and call again with its " +
        "`layoutVersion`. Without it the server packs against the live layout and never drops a " +
        "panel you did not name. Never retried for you. Returns the updated dashboard.",
      inputSchema: {
        dashboardId: z.string().min(1),
        items: z
          .array(
            z.object({
              panelId: z.string().min(1),
              w: z.number().int().positive(),
              h: z.number().int().positive(),
            }),
          )
          .min(1),
        cols: z.number().int().positive().optional(),
        breakpoint: breakpointSchema.optional(),
        expectedLayoutVersion: z.number().int().min(0).optional(),
      },
    },
    ({ dashboardId, items, cols, breakpoint, expectedLayoutVersion }) =>
      guarded(() =>
        api.autoLayoutDashboard(dashboardId, items, cols, breakpoint, expectedLayoutVersion),
      ),
  );

  registerMovePanelsTool(server, api);
}
