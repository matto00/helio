/**
 * `run_pipeline`, dashboard creation/replacement and image upload.
 *
 * A contiguous run of `registerWriteTools`' registrations, split from `write.ts` (HEL-1945) with
 * bodies and order unchanged; `write.ts` calls this at the run's original position.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import type { ProposalPanel } from "../types.js";
import { CONTROLS_COPY, panelSchema } from "./proposal.js";
import { guarded } from "./writeResult.js";

export function registerWriteDashboardTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "run_pipeline",
    {
      title: "Run pipeline",
      description:
        "Run a pipeline to completion and write rows to its Output(s). The run is " +
        "SYNCHRONOUS: this returns only once rows exist, so it is safe to bind a panel immediately " +
        "after. Returns { pipelineId, status, rowCount, primarySourceRowCount, truncated, " +
        "primaryAvailableRowCount, truncationNotice, truncatedReads, runId, stepRowCounts, " +
        "stepCountsAvailable, warnings } -- call list_outputs(pipelineId) " +
        "afterward for the produced Output id(s). stepRowCounts maps each step id to the rows it " +
        "produced (disabled steps have no entry); warnings (HEL-1069) flags every counted step that " +
        "produced 0 rows from a non-empty input (e.g. a join whose key types mismatch) -- a prompt " +
        "to check that step, not proof of a bug (a filter that matches nothing also warns), and " +
        "counts cannot reveal wrong VALUES, only emptiness. When the backend reports no per-step " +
        "counts, stepCountsAvailable is false and warnings is absent -- absence is NOT a clean bill. " +
        "rowCount is NOT guaranteed to be the source's " +
        "complete row count: every run caps EACH source read (primary and any join/union/lookup " +
        "secondary) at 1000 rows. truncated is RUN-WIDE: true if ANY source was capped, primary or " +
        "secondary. primarySourceRowCount/primaryAvailableRowCount describe the PRIMARY source ONLY " +
        "-- do not read them as run-wide, and do not conclude 'nothing was lost' just because they " +
        "look complete when a secondary was the one truncated. truncatedReads names EVERY truncated " +
        "source (rows read vs. rows available) -- the primary is included in it when the primary " +
        "itself was truncated, so a one-entry array is not necessarily a secondary. An entry with " +
        "`objectsRead` is a Cloud Storage or S3 prefix/glob source that left matching objects out (or may " +
        "have) because one read covers a bounded number of objects and bytes, not because of the row cap. An entry with " +
        "`olderRowsDropped` is a webhook source that adds each delivery's rows: every row it holds was read (rowCap is the " +
        "number it keeps, and reading again returns no more), but that many older rows had been dropped as newer ones " +
        "arrived, so results describe only the newest rows. An entry with `moreRowsWaiting` is a SQL source that keeps the rows " +
        "it has read and has more new ones than one run reads; the next run reads on. It is present " +
        "and empty ([]) when nothing was truncated. truncationNotice is a prose sentence covering the " +
        "same information — read truncatedReads for the machine-readable per-source detail before " +
        "treating a filter/sort/aggregate result as complete. Set dry=true to validate without " +
        "persisting rows. pagingStops lists the paged sources whose read stopped after page 1 without an " +
        "error in THIS run (the server clamped the page size, or the next-page path was missing); each " +
        "entry's `reason` is page_size_clamped or next_path_missing and its `message` says what to change. " +
        "[] means none stopped early; the key ABSENT means not known and is never 'none'.",
      inputSchema: {
        pipelineId: z.string().min(1),
        dry: z.boolean().default(false),
      },
    },
    ({ pipelineId, dry }) => guarded(() => api.runPipeline(pipelineId, dry)),
  );

  server.registerTool(
    "create_dashboard",
    {
      title: "Create dashboard",
      description:
        "Create an empty dashboard. Returns its id (add panels with place_outputs for Output " +
        "data or create_content_panel for text/markdown/image). Pass " +
        'ifExists:"return" (HEL-363) for idempotent get-or-create: an owner-scoped, ' +
        "case-insensitive/trimmed name match is returned instead (200, same dashboard id as any " +
        "prior call) rather than creating a duplicate — useful for a scheduled rebuild script that " +
        "targets a stable dashboard without first listing + scanning for a name match. Omit " +
        "ifExists for the original behavior: always creates a new dashboard (201), even if a " +
        "same-named one already exists. Note: this is a sequential-call idempotency guarantee, not " +
        "a hard uniqueness constraint — two truly concurrent calls with the same name can both create. " +
        "Optional `tag` (HEL-366 convention, free-form, max 200 chars, set only at create time) lets " +
        "this dashboard be torn down together with a tagged workflow's other resources via " +
        "teardown_resources — a dashboard created with no tag is not reachable by tag-scoped teardown.",
      inputSchema: {
        name: z.string().min(1),
        ifExists: z.literal("return").optional(),
        tag: z.string().min(1).max(200).optional(),
      },
    },
    ({ name, ifExists, tag }) => guarded(() => api.createDashboard({ name, ifExists, tag })),
  );

  server.registerTool(
    "replace_dashboard_contents",
    {
      title: "Atomically replace a dashboard's panels",
      description:
        "Replace ALL of an existing dashboard's panels with the supplied set, atomically " +
        "(PUT /api/dashboards/:id/contents, HEL-363) — in one server-side transaction, instead of " +
        "hand-rolling delete_panel-per-panel followed by place_outputs-per-panel (which leaves the " +
        "live dashboard observably half-empty mid-rebuild and is not atomic). Every panel is " +
        "validated (structure + Output binding, RLS-owner-scoped) BEFORE any write: on " +
        "any invalid panel, the response is a 400 naming the offending panel by index/title and " +
        "NOTHING is deleted or created — the dashboard's existing panel set is left byte-for-byte " +
        "unchanged. On success, every prior panel is gone and every supplied panel exists; the " +
        "response is the rebuilt dashboard + panels (same shape as apply_proposal). Panels use the " +
        "exact same shape as propose_dashboard/apply_proposal's `panels` array (see those tools' " +
        "descriptions for the full per-type config/binding rules) — no pre-existing panel id is " +
        "needed since every panel gets a freshly minted id; per-panel `layout` (if given) is applied " +
        "on the rebuilt dashboard. " +
        CONTROLS_COPY +
        " Two overlapping calls for the SAME dashboard are last-writer-" +
        "wins (each still returns 200 for the write it made, but the later commit's panel set is " +
        "what survives) — call this serially per dashboard, as a scheduled rebuild naturally would.",
      inputSchema: {
        dashboardId: z.string().min(1),
        panels: z.array(panelSchema),
      },
    },
    ({ dashboardId, panels }) =>
      guarded(() => api.replaceDashboardContents(dashboardId, panels as ProposalPanel[])),
  );

  server.registerTool(
    "upload_image",
    {
      title: "Upload an image",
      description:
        "Upload an image (POST /api/uploads/image, single `file` multipart part — the same pattern " +
        "as create_csv_data_source). `content` is the image bytes, base64-encoded by default " +
        '(images are binary); pass encoding:"utf8" only for text content. Returns { id, url, ' +
        "markdownRef }: `url` is the Bearer-free served path (/api/uploads/image/<id>) usable as an " +
        "image panel's config.imageUrl; `markdownRef` is `helio://uploads/image/<id>` to embed in a " +
        "markdown panel's config.content (e.g. `![caption](helio://uploads/image/<id>)`). The " +
        "backend's 413 (image exceeds the configured max size) is surfaced verbatim.",
      inputSchema: {
        content: z.string().min(1),
        filename: z.string().min(1),
        mime: z.string().optional(),
        encoding: z.enum(["base64", "utf8"]).optional(),
      },
    },
    ({ content, filename, mime, encoding }) =>
      guarded(() => api.uploadImage({ content, filename, mime, encoding })),
  );

  // HEL-907 task 3.6: create_panel/create_panels/bind_panel/create_bound_panel REMOVED from
  // here (no alias) -- replaced by place_outputs/create_content_panel in tools/placements.ts
  // (registerPlacementTools). create_bound_panel's own backend route (POST /api/panels/bound)
  // no longer exists (retired during the Outputs remodel) -- every call has 404'd since then,
  // undetected because no test covered it; bind_panel's PATCH body (config: {dataTypeId,
  // fieldMapping}) is also meaningless against an output-kind panel's real config shape
  // (OutputPanelConfig only has outputId).
}
