/** `move_panels` registration (HEL-1768); the logic is `movePanelsHandler.ts`. */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { LAYOUT_BREAKPOINTS, type LayoutBreakpoint } from "./layoutHandlers.js";
import { movePanelsHandler } from "./movePanelsHandler.js";
import { guarded, jsonResult } from "./writeResult.js";

const moveItemSchema = z.object({
  panelId: z.string().min(1),
  x: z.number().int().min(0).optional(),
  y: z.number().int().min(0).optional(),
  w: z.number().int().positive().optional(),
  h: z.number().int().positive().optional(),
});

export function registerMovePanelsTool(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "move_panels",
    {
      title: "Move or resize only the named panels",
      description:
        "Patch a dashboard's layout: change `x`/`y`/`w`/`h` of ONLY the panels you name; every " +
        "other panel keeps its stored placement (no need to send the full panel list, unlike " +
        "update_dashboard_layout). Pass `items` [{panelId, x?, y?, w?, h?}] with an optional " +
        "`breakpoint` (default `lg`), or `layouts` {lg?,md?,sm?,xs?} of the same items for several " +
        "breakpoints; unnamed breakpoints are untouched. Each item must change at least one field; " +
        "an omitted field keeps its stored value. A panel with no stored placement in a breakpoint " +
        "needs all four fields. Every panelId must be a live panel of the dashboard (an unknown or " +
        "deleted id is an error, nothing written). No version needed: the tool reads the live " +
        "layout and writes against it. If another writer changes the layout meanwhile it re-applies " +
        "only your named changes to the new layout and retries (at most 3 writes); if a panel you " +
        "named was changed by someone else it stops with error `layout_conflict` (reason " +
        "`named_panel_changed`, `attempts_exhausted` or `version_mismatch`) carrying the current " +
        "`dashboard`: re-plan and call move_panels again. Optional `expectedLayoutVersion` makes " +
        "the call strict (one attempt, never retried). The server rejects (400, nothing saved) a " +
        "breakpoint that overlaps or exceeds its columns (lg 12, md 10, sm 6, xs 2); because the " +
        "whole named breakpoint is rewritten, an existing overlap between OTHER panels in it also " +
        "400s and names them. Returns the updated dashboard with its new `layoutVersion`. To size " +
        "or arrange many new panels at once use auto_layout_dashboard.",
      inputSchema: {
        dashboardId: z.string().min(1),
        items: z.array(moveItemSchema).min(1).optional(),
        breakpoint: z
          .enum(LAYOUT_BREAKPOINTS as [LayoutBreakpoint, ...LayoutBreakpoint[]])
          .optional(),
        layouts: z
          .object({
            lg: z.array(moveItemSchema).optional(),
            md: z.array(moveItemSchema).optional(),
            sm: z.array(moveItemSchema).optional(),
            xs: z.array(moveItemSchema).optional(),
          })
          .optional(),
        expectedLayoutVersion: z.number().int().min(0).optional(),
      },
    },
    async (args) => {
      let conflictResult: ReturnType<typeof jsonResult> | undefined;
      const out = await guarded(async () => {
        const result = await movePanelsHandler(api, args);
        if ("conflict" in result) {
          conflictResult = { ...jsonResult(result.conflict), isError: true };
          return undefined;
        }
        return result.dashboard;
      });
      return conflictResult ?? out;
    },
  );
}
