/**
 * Propose → Review → Apply tools for conversational refinement over LIVE state (HEL-411).
 *
 * - `propose_patch_set` calls `POST /api/refinements`: grounds Claude in a target
 *   dashboard/pipeline's REAL current live state + workspace-wide context, and returns a
 *   validated `PatchSet` as JSON, writing NOTHING.
 * - `apply_patch_set` posts an accepted `PatchSet` to `POST /api/patch-sets/apply` (HEL-406,
 *   already shipped) — the SAME atomic, reviewable primitive `PatchSetReviewPage`'s own Accept
 *   action uses, so an external agent refines through one atomic call instead of firing raw
 *   per-resource PATCH tool calls (`update_panel`, etc.) one-by-one.
 */

import { STEP_TYPES_PREFIX } from "./stepTypeDocs.js";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { HelioApiError } from "../httpClient.js";
import type { PatchSet } from "../types.js";
import { patchSetSchema } from "./refinementSchemas.js";
import { OUTPUT_CONFIG_POINTER_DOC } from "./outputs.js";
import {
  applyPatchSetHandler,
  proposePatchSetHandler,
  undoPatchSetHandler,
} from "./refinementHandlers.js";

function jsonResult(value: unknown): CallToolResult {
  return { content: [{ type: "text", text: JSON.stringify(value, null, 2) }] };
}

async function guarded(produce: () => Promise<unknown>): Promise<CallToolResult> {
  try {
    return jsonResult(await produce());
  } catch (err) {
    const message =
      err instanceof HelioApiError
        ? `${err.name} (status ${err.status}) for ${err.url}: ${err.message}`
        : `${(err as Error)?.name ?? "Error"}: ${(err as Error)?.message ?? String(err)}`;
    return { content: [{ type: "text", text: message }], isError: true };
  }
}

export function registerRefinementTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "propose_patch_set",
    {
      title: "Propose a patch set over a live dashboard/pipeline (no writes)",
      description:
        "Turn a natural-language refinement message into a reviewable PatchSet, grounded in the " +
        "target dashboard/pipeline's REAL current live state (its panel/step ids) plus " +
        "workspace-wide pipeline-output DataTypes and their panel-capability menus — writes " +
        "NOTHING. Calls POST /api/refinements: the returned PatchSet is already proven valid " +
        "(run through the SAME PatchSetPreviewService.preview check the apply path itself uses) " +
        "before it is ever returned, so a follow-up apply_patch_set call should succeed as-is. " +
        "Pass the SAME conversationId back on a follow-up call to continue refining the same " +
        "target across turns — history is server-owned, never re-send it. Review the patch set " +
        "(in-app at /patch-sets/review, or by inspection), then apply it with apply_patch_set. " +
        "The preview check does NOT evaluate output-panel controls: a `config.controls` edit is " +
        "validated only when applied. When you later edit a dashboard `layout` through the patch " +
        "set, include `expectedLayoutVersion` in that edit's `patch` (see apply_patch_set). " +
        "This calls the model, so it is tier-gated exactly like the workspace assistant " +
        "(observed live): a `free`-tier account is refused with HTTP 403 and code " +
        "TIER_FORBIDDEN; a `beta` account is capped per UTC day (shared with chat) and, once the " +
        "cap is spent, is refused with HTTP 429 and code CHAT_LIMIT_REACHED (with `limit`), which " +
        "is NOT retried and will not clear until the next UTC day — stop calling instead of " +
        "retrying; `owner` is uncounted. Each call counts as one message.",
      inputSchema: {
        target: z.object({
          kind: z.enum(["dashboard", "pipeline"]),
          id: z.string().min(1),
        }),
        message: z.string().min(1),
        conversationId: z.string().optional(),
      },
    },
    ({ target, message, conversationId }) =>
      guarded(() => proposePatchSetHandler(api, { target, message, conversationId })),
  );

  server.registerTool(
    "apply_patch_set",
    {
      title: "Apply a patch set atomically",
      description:
        STEP_TYPES_PREFIX +
        "Apply an accepted PatchSet via POST /api/patch-sets/apply — the SAME atomic, reviewable " +
        "primitive apply-proposal uses for dashboards, applying every edit in order and rolling " +
        "back everything already applied if a mid-set edit fails (nothing is left half-applied). " +
        "Does NOT decompose the patch set into individual per-resource PATCH tool calls — pass " +
        "the exact PatchSet propose_patch_set returned (or one built/edited by hand matching the " +
        "same shape: { summary?, edits: [{ target: {kind, id?, parentId?, ref?, fingerprint?}, " +
        "op: update|delete|create, patch? }] }, where `patch` reuses each kind's existing " +
        "PATCH/create request shape verbatim and is absent entirely for op: delete). " +
        "target.parentId is REQUIRED for a pipelineStep or output create (the existing parent " +
        "pipeline's id), must be OMITTED for update/delete, and is never used on a panel create " +
        "(its dashboard is patch.dashboardId). An output create is { name, kind, nodeStepId, " +
        "config }; give it a target.ref and a LATER panel create in the same set can bind to it " +
        'with patch.config.outputId = "$ref:<ref>". A pipelineStep create\'s patch must ALSO set attachAsTail: true to ' +
        "add a SIBLING lane off patch.parentStepId — omitting it instead SPLICES the new step in " +
        "directly after patch.parentStepId, reparenting that step's existing children onto the " +
        "new step (a trunk insertion, not a new lane). Keep each update/delete target's " +
        "`fingerprint` exactly as propose_patch_set returned it: if any such target changed since " +
        "the patch set was proposed, apply answers HTTP 409 with code PATCH_SET_STALE, names every " +
        "stale edit (index, kind, id) in the error message, and applies NOTHING — do not retry " +
        "the same patch set; call propose_patch_set again so it is built on the current state. " +
        "Returns the PatchSetApplyResponse " +
        "verbatim (per-edit status/newId/priorState/resultingState, plus `failure` when a " +
        "rollback happened). An output-panel edit whose `patch.config.controls` holds a control the " +
        "Output's contract disallows is NOT rejected at propose time; apply_patch_set answers HTTP " +
        "200 with `edits: []` and `failure: \"control not eligible: column '<c>', kind '<k>'\"`, " +
        "and every earlier edit in the set is rolled back (observed live). For an `output` " +
        "update edit, `patch` is `{ name?, config? }` and `patch.config` is shallow-merged. " +
        'A dashboard `update` edit whose `patch` sets `layout` SHOULD also carry `expectedLayoutVersion` (the `layoutVersion` you last read via get_dashboard/list_dashboards) so a layout changed since is refused instead of overwritten. On a stale version apply answers HTTP 200 with no `applicationId` (omitted, not null) and `failure: "This dashboard\'s layout was changed elsewhere; the layout was not saved."`, the WHOLE set is rolled back, and no dashboard is returned: re-read with get_dashboard, rebuild the layout patch, and resubmit with the new `layoutVersion`. ' +
        OUTPUT_CONFIG_POINTER_DOC,
      inputSchema: {
        patchSet: patchSetSchema,
      },
    },
    ({ patchSet }) => guarded(() => applyPatchSetHandler(api, patchSet as PatchSet)),
  );

  server.registerTool(
    "undo_patch_set",
    {
      title: "Undo a previously-applied patch set",
      description:
        "Undo a previously-applied PatchSet via POST /api/patch-sets/:id/undo, using the " +
        "applicationId returned by a prior apply_patch_set call (present on its response exactly " +
        "when that apply succeeded and was journaled). Restores every edit in that application to " +
        "its pre-apply state, or restores NONE of them: if any touched resource changed since the " +
        "apply, or the application contains a delete edit with no restoring create API " +
        "(dashboard/dataSource/dataType/pipeline), the whole undo is refused and nothing is " +
        "touched. Returns the PatchSetUndoResponse verbatim (per-edit status/newId/resultingState) " +
        "— never attempts a partial or manual per-resource restore itself.",
      inputSchema: {
        applicationId: z.string().min(1),
      },
    },
    ({ applicationId }) => guarded(() => undoPatchSetHandler(api, applicationId)),
  );
}
