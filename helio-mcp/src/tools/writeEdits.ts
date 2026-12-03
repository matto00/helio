/**
 * `update_panel`, workspace teardown and the edit-in-place tools (HEL-328), plus `delete_dashboard`.
 *
 * A contiguous run of `registerWriteTools`' registrations, split from `write.ts` (HEL-1945) with
 * bodies and order unchanged; `write.ts` calls this at the run's original position.
 */

import { STEP_TYPES_PREFIX } from "./stepTypeDocs.js";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import {
  DELETE_PIPELINE_SCHEDULE_DESCRIPTION,
  deletePipelineScheduleHandler,
  GET_PIPELINE_SCHEDULE_DESCRIPTION,
  getPipelineScheduleHandler,
  SET_PIPELINE_SCHEDULE_DESCRIPTION,
  setPipelineScheduleHandler,
  UPDATE_DASHBOARD_DESCRIPTION,
  updateDashboardHandler,
} from "./scheduleTools.js";
import { buildUpdatePanelBody, buildUpdatePipelineStepBody } from "./updateSchemas.js";
import { guarded } from "./writeResult.js";

export function registerWriteEditTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "update_panel",
    {
      title: "Update panel (title/type/config/appearance) -- placement fields only",
      description:
        "Partially update a panel — title, type, config, and/or appearance — in place " +
        "(PATCH /api/panels/:id), without the delete-and-recreate round trip that churns the " +
        "panel's id and dashboard layout position. `title`/`type`/`config`/`appearance` are each " +
        "independently optional: an OMITTED argument leaves that field unchanged server-side.\n" +
        "`title`, when supplied, is trimmed and rejected (400) if blank.\n" +
        "`type`, when supplied, is validated against the panel's STORED kind: a matching value is a " +
        "harmless no-op, a MISMATCHED value is REJECTED (400, a panel's kind is immutable once " +
        "created) — never silently dropped or applied.\n" +
        "`appearance` is the SAME true partial merge as update_panel_appearance (HEL-362): an " +
        "omitted field keeps its stored value; an explicit `null` clears it. See that tool's " +
        "description for the `chart` sub-object's own field-level merge/clear rules.\n" +
        "`config` is decoded server-side against the panel's EXISTING stored `type` and is ALSO a " +
        "genuine per-field partial merge — the SAME absent/null convention as `appearance`. " +
        "HEL-907: a panel now carries ONLY placement fields — there is no per-bound-kind " +
        "fieldMapping/aggregation config on a panel anymore (that all moved to the Output itself, " +
        '`target.kind: "output"` via update_output). Patchable `config` fields, per the panel\'s ' +
        "stored type:\n" +
        "• output — `outputId` (rebind this placement to a DIFFERENT existing Output; use " +
        "update_output instead if you want to change the CURRENT Output's name/fieldMapping).\n" +
        "• text/markdown — `content`; absent leaves it unchanged, explicit `null` clears it to " +
        '`""` (not "removed").\n' +
        '• image — `imageUrl` clears to "" on `null`; `imageFit` RESETS to the default ' +
        '`"contain"` on `null` (NOT a clear-to-empty) and is enum-validated on a non-null value; ' +
        "`caption` clears on `null` OR a blank/whitespace string.\n" +
        '• divider — `orientation` RESETS to the default `"horizontal"` on `null` (NOT a clear, ' +
        "enum-validated on a non-null value); `weight`/`color` clear on `null`.\n" +
        "Returns the updated panel.",
      inputSchema: {
        panelId: z.string().min(1),
        title: z.string().optional(),
        // Unlike create_content_panel's `type` enum (text/markdown/image/divider/form -- no
        // "output", which place_outputs creates instead), this tool's `type` validates against an
        // EXISTING panel's stored kind, so "output" is included here.
        type: z.enum(["output", "text", "markdown", "image", "divider", "form"]).optional(),
        config: z.record(z.string(), z.unknown()).optional(),
        appearance: z.record(z.string(), z.unknown()).optional(),
      },
    },
    ({ panelId, title, type, config, appearance }) =>
      guarded(() =>
        api.updatePanel(panelId, buildUpdatePanelBody({ title, type, config, appearance })),
      ),
  );

  // ── Workspace tag-teardown (HEL-366) ────────────────────────────────────────

  server.registerTool(
    "teardown_resources",
    {
      title: "Bulk-delete every resource carrying a tag",
      description:
        "Permanently delete every data source, pipeline, and dashboard the caller owns that " +
        "carries `tag` (POST /api/workspace/teardown) — the tag-based replacement for scanning " +
        "resource names to find and delete a workflow run's resources. Give resources this same " +
        "`tag` at create time (create_data_source/create_csv_data_source's `tag`, create_pipeline's " +
        "`tag`, create_dashboard's `tag`) so they can all be torn down together in one call. A " +
        "pipeline's Outputs and their placement panels carry no tag of their own — they cascade " +
        "automatically when their owning pipeline is deleted, and a dashboard's panels cascade " +
        "automatically when it is deleted; neither needs (or accepts) its own separate tag.\n" +
        "**Refuse-on-out-of-batch-dependent**: the WHOLE call is refused (still HTTP 200, " +
        "`blocked: true`, NOTHING deleted — not even the unblocked portion of the tagged set) if " +
        "any tagged data source has a dependent pipeline outside this same tag batch that an " +
        "ordinary single-resource delete's cascade would otherwise reach: a tagged data source " +
        "whose dependent pipeline is untagged OR tagged with a *different* value (e.g. teardown " +
        "tag `T`, dependent pipeline tagged `U`) both block identically — being untagged and being " +
        "tagged into another live batch are treated the same way, neither is silently swept in. " +
        "Dashboards and pipelines carry no analogous guard of their own (nothing else has a hard " +
        "FK dependency requiring a same-batch check). `conflicts` in the response names each " +
        "blocked resource, its kind, and the out-of-batch dependent causing the block; resolve by " +
        "tagging the dependent into this same batch too, or deleting it individually first, then " +
        "retry.\n" +
        "**Always call with `dryRun: true` first** to preview exactly what would be deleted (or " +
        "why it would be blocked) before running for real — the response reports the same " +
        "`sourcesDeleted`/`pipelinesDeleted`/`dashboardsDeleted` counts and/or `conflicts` a real " +
        "call would, but deletes nothing. Idempotent: a repeat call with the same tag after a " +
        "successful teardown reports all-zero counts. Owner-scoped: never discovers, counts, " +
        "reports, or deletes another user's resources, even if they carry the same tag. " +
        "Irreversible once `dryRun` is omitted/false and the call succeeds.",
      inputSchema: {
        tag: z.string().min(1).max(200),
        dryRun: z.boolean().optional(),
      },
    },
    ({ tag, dryRun }) => guarded(() => api.teardownResources({ tag, dryRun })),
  );

  // ── Edit-in-place (HEL-328) ─────────────────────────────────────────────
  // Each PATCHes an existing, unmodified backend endpoint — no backend
  // changes in this ticket. Thin pass-throughs; the two multi-field tools
  // build their PATCH body via `updateSchemas.ts`'s `buildUpdate*Body`
  // before calling `HelioApi`.

  server.registerTool(
    "update_data_source",
    {
      title: "Update data source (rename)",
      description:
        "Rename an existing data source (PATCH /api/data-sources/:id). Rename-only — the backend's " +
        "update surface for a data source has no other mutable field today; there is no way to edit " +
        "connection config (CSV/REST/SQL) in place via this tool, only its name. `name` is required " +
        "(there is nothing else to patch, so an all-omitted call would be a pointless no-op). " +
        "Returns the updated data source.",
      inputSchema: {
        dataSourceId: z.string().min(1),
        name: z.string().min(1),
      },
    },
    ({ dataSourceId, name }) => guarded(() => api.updateDataSource(dataSourceId, name)),
  );

  server.registerTool(
    "update_pipeline",
    {
      title: "Update pipeline (rename)",
      description:
        "Rename an existing pipeline (PATCH /api/pipelines/:id). Rename-only — the backend's update " +
        "surface for a pipeline has exactly one, required field; there is no way to edit its " +
        "source/output-type wiring in place via this tool, only its name. Returns the updated " +
        "pipeline summary.",
      inputSchema: {
        pipelineId: z.string().min(1),
        name: z.string().min(1),
      },
    },
    ({ pipelineId, name }) => guarded(() => api.updatePipeline(pipelineId, name)),
  );

  server.registerTool(
    "update_dashboard",
    {
      title: "Update dashboard (name and/or appearance)",
      description: UPDATE_DASHBOARD_DESCRIPTION,
      inputSchema: {
        dashboardId: z.string().min(1),
        name: z.string().min(1).optional(),
        appearance: z
          .strictObject({ background: z.string(), gridBackground: z.string() })
          .optional(),
      },
    },
    ({ dashboardId, name, appearance }) =>
      guarded(() => updateDashboardHandler(api, { dashboardId, name, appearance })),
  );

  server.registerTool(
    "get_pipeline_schedule",
    {
      title: "Get pipeline schedule",
      description: GET_PIPELINE_SCHEDULE_DESCRIPTION,
      inputSchema: {
        pipelineId: z.string().min(1),
      },
    },
    ({ pipelineId }) => guarded(() => getPipelineScheduleHandler(api, pipelineId)),
  );

  server.registerTool(
    "set_pipeline_schedule",
    {
      title: "Set pipeline schedule (create or replace)",
      description: SET_PIPELINE_SCHEDULE_DESCRIPTION,
      inputSchema: {
        pipelineId: z.string().min(1),
        kind: z.enum(["cron", "interval"]),
        expression: z.string().min(1),
        timezone: z.string().min(1),
        enabled: z.boolean().optional(),
      },
    },
    ({ pipelineId, kind, expression, timezone, enabled }) =>
      guarded(() =>
        setPipelineScheduleHandler(api, { pipelineId, kind, expression, timezone, enabled }),
      ),
  );

  server.registerTool(
    "delete_pipeline_schedule",
    {
      title: "Delete pipeline schedule",
      description: DELETE_PIPELINE_SCHEDULE_DESCRIPTION,
      inputSchema: {
        pipelineId: z.string().min(1),
      },
    },
    ({ pipelineId }) => guarded(() => deletePipelineScheduleHandler(api, pipelineId)),
  );

  server.registerTool(
    "update_pipeline_step",
    {
      title: "Update pipeline step",
      description:
        STEP_TYPES_PREFIX +
        "Edit an existing pipeline transform step's config and/or position in place " +
        "(PATCH /api/pipeline-steps/:id) — without the delete_pipeline_step + add_pipeline_step " +
        "round trip, which loses the step's original position in the ordering. `config` and " +
        "`position` are each independently optional: an OMITTED argument leaves that field " +
        "unchanged server-side. There is deliberately NO `type` field on this tool — the backend " +
        "always 400s if a PATCH `type` differs from the step's existing kind ('delete the step and " +
        "create a new one instead'), and a matching `type` is accepted but does nothing, so " +
        "exposing it would only invite a dead-end call; a step's type is immutable once created. " +
        "`config`, when provided, is decoded against the step's EXISTING kind — same shape/" +
        "validation as add_pipeline_step's `config` for that type (see that tool's description for " +
        "the full per-type config catalogue). The step's id and ordering (unless you explicitly set " +
        "`position`) are unchanged. Call analyze_pipeline afterward to see the edited step's config " +
        "reflected in the pipeline's projected schema.",
      inputSchema: {
        stepId: z.string().min(1),
        config: z.record(z.string(), z.unknown()).optional(),
        position: z.number().int().optional(),
      },
    },
    ({ stepId, config, position }) =>
      guarded(() =>
        api.updatePipelineStep(stepId, buildUpdatePipelineStepBody({ config, position })),
      ),
  );

  // ── Delete tools ──────────────────────────────────────────────────────────
  // Each wraps a backend DELETE (204 No Content). Deletion is PERMANENT and
  // owner-scoped; the backend's 404 (not owner or unknown id, indistinguishable; a grantee without owner rights gets 403) is surfaced
  // verbatim by `guarded`. On success the tool returns `{ deleted: true, id }`.

  server.registerTool(
    "delete_dashboard",
    {
      title: "Delete dashboard",
      description:
        "Permanently delete a dashboard (DELETE /api/dashboards/:id). This CASCADES: all of the " +
        "dashboard's panels are deleted with it. Data sources, pipelines, and Outputs are NOT " +
        "affected. Owner-only — a non-owner and an unknown id both get 404 (a grantee without owner rights gets 403). Irreversible.",
      inputSchema: { dashboardId: z.string().min(1) },
    },
    ({ dashboardId }) => guarded(() => api.deleteDashboard(dashboardId)),
  );
}
