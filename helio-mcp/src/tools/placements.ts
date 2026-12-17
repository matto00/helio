/**
 * `place_outputs`/`create_content_panel` (HEL-907 task 3.6) — replace
 * `create_panel`/`create_panels`/`bind_panel`/`create_bound_panel`. This
 * file is a thin shell (mirrors `pipelineProposal.ts`'s design.md D4b
 * split): zod `inputSchema` declarations + `guarded(() =>
 * xHandler(api, ...))` one-liners, with no business logic of its own —
 * `placementsHandlers.ts` holds that.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { HelioApiError } from "../httpClient.js";
import { layoutConflictResult } from "./layoutConflict.js";
import { createContentPanelHandler, placeOutputsHandler } from "./placementsHandlers.js";

function jsonResult(value: unknown): CallToolResult {
  return { content: [{ type: "text", text: JSON.stringify(value, null, 2) }] };
}

async function guarded(produce: () => Promise<unknown>): Promise<CallToolResult> {
  try {
    return jsonResult(await produce());
  } catch (err) {
    const conflict = layoutConflictResult(err);
    if (conflict) return conflict;
    const message =
      err instanceof HelioApiError
        ? `${err.name} (status ${err.status}) for ${err.url}: ${err.message}`
        : `${(err as Error)?.name ?? "Error"}: ${(err as Error)?.message ?? String(err)}`;
    return { content: [{ type: "text", text: message }], isError: true };
  }
}

export function registerPlacementTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "place_outputs",
    {
      title: "Place one or more Outputs onto a dashboard",
      description:
        "Create a placement panel for each of one or more Outputs on ONE dashboard, in a single " +
        "all-or-nothing call (POST /api/panels/batch) — replaces create_panel/create_panels/" +
        "bind_panel/create_bound_panel for the data-bound case. Each item's `outputId` MUST be a " +
        "real, existing Output id (create it first with create_pipeline's outputs[], add_output, " +
        "or add_outputs_from_shape) — a placement carries ONLY `config.outputId`; there is no " +
        "fieldMapping/aggregation on a panel anymore, that all lives on the Output itself " +
        "(update_output to change it). A placement also stores no chart type, so a chart " +
        "renders with the chart type resolved as: the panel's own appearance.chart.chartType " +
        "if set, else the Output's config.chartType, else line. Change it for every placement " +
        "with update_output (config.chartType), or for one panel with update_panel_appearance " +
        "({chart: {chartType}}). Optional per-item `w`/`h` (12-column grid units) " +
        "position that item via a follow-up auto_layout_dashboard call — omit both on an item to " +
        "leave it at its auto/default position; if only one of w/h is given the other defaults to " +
        "4. Each item may carry an optional `appearance` (same shape as update_panel_appearance: " +
        "background/color/transparency and a partial `chart`), created with the panel in the same " +
        "batch request — no follow-up update_panel_appearance call. A partial `chart` is completed " +
        "with the backend defaults and never sets a chartType or a legend unless you supply " +
        "`chart.chartType` / `chart.legend` (otherwise the Output's chart type and the automatic " +
        "legend apply); a null chart key is treated as omitted. " +
        "Returns every created panel, with ids, in the same order supplied. To arrange or size " +
        "several panels at once use auto_layout_dashboard; to move or resize individual panels " +
        "use move_panels.",
      inputSchema: {
        dashboardId: z.string().min(1),
        items: z
          .array(
            z.object({
              outputId: z.string().min(1),
              title: z.string().optional(),
              w: z.number().int().positive().optional(),
              h: z.number().int().positive().optional(),
              appearance: z.record(z.string(), z.unknown()).optional(),
            }),
          )
          .min(1),
      },
    },
    ({ dashboardId, items }) => guarded(() => placeOutputsHandler(api, { dashboardId, items })),
  );

  server.registerTool(
    "create_content_panel",
    {
      title: "Create a content or form panel (text/markdown/image/divider/form)",
      description:
        "Create ONE non-Output panel: text/markdown/image/divider content, or a source-bound " +
        "`form` (use place_outputs for an Output-bound panel instead). config by type:\n" +
        "• text/markdown — `content` (literal/static text). In markdown `content`, reference an " +
        "uploaded image with the `helio://uploads/image/<id>` scheme (get <id> from upload_image).\n" +
        "• image — `imageUrl` (use an uploaded image's served `url`, or its " +
        "`helio://uploads/image/<id>` ref), optional `imageFit` (contain|cover|fill), and optional " +
        "`caption` (static string) rendered as a strip beneath the image; omit it for no caption.\n" +
        "• divider — optional `orientation` (horizontal|vertical, default horizontal), `weight`, " +
        "`color`.\n" +
        "• form — `config.dataSourceId` (an existing dataset source you own; it goes INSIDE " +
        "`config`, never at the top level), `fields` (array of `{sourceField, control, label?, placeholder?, " +
        "helpText?, required?, initialValue?, step?, options?}`; only those keys. Each " +
        "`sourceField` must be a column the dataset declares and `control` (REQUIRED) is one of " +
        "text|textarea|number|date|select|checkbox|file|counter), and optional `submit` " +
        '(`{writeMode: "append", label?, resetOnSuccess?}`; only those keys). Omitting `fields` ' +
        "is accepted (an empty form). An invalid config is an error naming the backend's status " +
        "and reason: 400 for a bad config (missing `dataSourceId`, undeclared field, invalid " +
        "control, non-dataset source), 404 for an unknown or unowned source; no panel is created.\n" +
        "`appearance` is an optional passthrough (same shape as update_panel_appearance) — " +
        "background/color/transparency; its `chart` sub-object has no meaningful effect on a " +
        "content panel (there is no chart-shaped kind to decorate here). Returns the created " +
        "panel. Optional `w`/`h` (12-column units; the other defaults to 4) size the new panel " +
        "(otherwise it lands at the bottom at a small default size), and the result then carries " +
        "the current `layoutVersion`. To arrange several panels use auto_layout_dashboard; to " +
        "move or resize afterwards use move_panels. `w`/`h` are raised or clamped to the panel kind's " +
        "readable min/max, so the stored size may differ from what you asked for.",
      inputSchema: {
        dashboardId: z.string().min(1),
        title: z.string().optional(),
        type: z.enum(["text", "markdown", "image", "divider", "form"]),
        config: z.record(z.string(), z.unknown()).optional(),
        appearance: z.record(z.string(), z.unknown()).optional(),
        w: z.number().int().positive().optional(),
        h: z.number().int().positive().optional(),
      },
    },
    ({ dashboardId, title, type, config, appearance, w, h }) =>
      guarded(() =>
        createContentPanelHandler(api, { dashboardId, title, type, config, appearance, w, h }),
      ),
  );
}
