/**
 * `HelioApi` methods for proposal validation/apply, patch sets, teardown and agent preferences/memory. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import { LONG_REQUEST_TIMEOUT_SECONDS } from "../httpClient.js";
import { pathSegment } from "../pathSegment.js";
import type {
  AgentMemoryEntryResponse,
  AgentPreferencesResponse,
  CombinedProposal,
  CombinedProposalApplyResponse,
  DashboardProposal,
  DashboardResponse,
  PanelResponse,
  PatchSet,
  PatchSetApplyResponse,
  PatchSetUndoResponse,
  PipelineProposal,
  PipelineProposalApplyResponse,
  RefinementResult,
  TeardownResponse,
} from "../types.js";
import { HelioApiOutputs } from "./outputs.js";

export class HelioApiProposals extends HelioApiOutputs {
  // HEL-907 task 3.6: createBoundPanel REMOVED outright -- its own backend route
  // (POST /api/panels/bound) no longer exists (retired during the Outputs remodel); every call
  // has 404'd since then, undetected because no test covered it. Its replacement is a genuine
  // client-side composition (create_pipeline with outputs[], then place_outputs), not a single
  // backend call -- there is no equivalent one-POST primitive in the new model.

  /** Propose-side dry run of a dashboard proposal (HEL-1638, `POST /api/dashboards/validate-proposal`): runs the
   *  checks apply runs before writing and writes nothing. Resolves `{valid: true}`; a rejection is apply's own
   *  error status and message, thrown as a `HelioApiError`. */
  validateDashboardProposal(proposal: DashboardProposal): Promise<{ valid: true }> {
    return this.http.post<{ valid: true }>("/api/dashboards/validate-proposal", proposal);
  }

  /** Propose-side dry run of a pipeline proposal (HEL-1638, `POST /api/pipelines/validate-proposal`); same contract
   *  as `validateDashboardProposal`. */
  validatePipelineProposal(proposal: PipelineProposal): Promise<{ valid: true }> {
    return this.http.post<{ valid: true }>("/api/pipelines/validate-proposal", proposal);
  }

  /** Apply a reviewed proposal (HEL-225). Server validates + creates the
   *  dashboard + panels atomically via the existing services (RLS + V41). */
  applyProposal(
    proposal: DashboardProposal,
  ): Promise<{ dashboard: DashboardResponse; panels: PanelResponse[] }> {
    return this.http.post<{ dashboard: DashboardResponse; panels: PanelResponse[] }>(
      "/api/dashboards/apply-proposal",
      proposal,
    );
  }

  /** `POST /api/refinements` (HEL-411) — grounds Claude in a target dashboard/pipeline's live
   *  state and returns a validated `PatchSet`; writes NOTHING (mirrors `updatePanel`, HEL-627 — a
   *  thin pass-through, no client-side composition). `conversationId` (design.md D3), when given,
   *  continues that SAME conversation across turns; omitted starts a fresh one. */
  proposePatchSet(input: {
    target: { kind: "dashboard" | "pipeline"; id: string };
    message: string;
    conversationId?: string;
  }): Promise<RefinementResult> {
    return this.http.post<RefinementResult>("/api/refinements", input, undefined, {
      minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS,
    });
  }

  /** Apply an accepted `PatchSet` atomically (HEL-406, `POST /api/patch-sets/apply`) — the SAME
   *  reviewed-artifact write path `applyProposal` uses for dashboards, reused verbatim here so a
   *  refinement applies through the one atomic, reviewable primitive instead of N raw per-resource
   *  PATCH calls. Thin pass-through, mirrors `applyProposal`'s style — no client-side
   *  re-validation or retry. */
  applyPatchSet(patchSet: PatchSet): Promise<PatchSetApplyResponse> {
    return this.http.post<PatchSetApplyResponse>("/api/patch-sets/apply", patchSet);
  }

  /** Undo a previously-applied, journaled patch set (HEL-413, `POST /api/patch-sets/:id/undo`) —
   *  restores every edit in the named application to its pre-apply state via the SAME per-resource
   *  services `applyPatchSet` uses, or restores none of them (a conflict or a
   *  structurally-unrecoverable delete edit rejects the whole call with an error, surfaced via
   *  `HelioApiError` like any other non-2xx response). Thin pass-through, mirrors
   *  `applyPatchSet`'s style — no client-side re-validation or retry. */
  undoPatchSet(applicationId: string): Promise<PatchSetUndoResponse> {
    return this.http.post<PatchSetUndoResponse>(
      `/api/patch-sets/${pathSegment(applicationId, "applicationId")}/undo`,
    );
  }

  /** Apply a reviewed `PipelineProposal` atomically (HEL-383,
   *  `POST /api/pipelines/apply-proposal`) — the same reviewed-artifact write
   *  path `applyProposal` uses for dashboards. Every guardrail (SQL
   *  read-only, inline-source name/config presence, mutual-exclusivity,
   *  source-fetch failure) is enforced server-side and surfaced as an
   *  ordinary non-2xx response; thin pass-through, mirrors `applyProposal`'s
   *  style — no client-side re-validation or retry. The server runs the new pipeline
   *  synchronously before answering, so the request gets the 120 s floor (HEL-1927). */
  applyPipelineProposal(proposal: PipelineProposal): Promise<PipelineProposalApplyResponse> {
    return this.http.post<PipelineProposalApplyResponse>(
      "/api/pipelines/apply-proposal",
      proposal,
      undefined,
      { minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS },
    );
  }

  /** Apply a combined pipeline+dashboard proposal atomically (HEL-387,
   *  `POST /api/proposals/apply`) — the server applies `pipeline` via
   *  `applyPipelineProposal`'s own atomic path, resolves any `"$pipelineOutput"`
   *  sentinel in `dashboard`'s panels to the pipeline's real output DataType
   *  id, then applies `dashboard` via `applyProposal`'s own atomic path,
   *  rolling back the pipeline (and its inline source, if any) if the
   *  dashboard phase fails. Thin pass-through, mirrors `applyProposal`'s
   *  style — no client-side re-validation or retry; the sentinel-position
   *  guardrail is enforced server-side only. The pipeline phase runs the pipeline
   *  synchronously, so the request gets the 120 s floor (HEL-1927). */
  applyCombinedProposal(combined: CombinedProposal): Promise<CombinedProposalApplyResponse> {
    return this.http.post<CombinedProposalApplyResponse>(
      "/api/proposals/apply",
      combined,
      undefined,
      { minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS },
    );
  }

  /** Bulk-delete every data source, pipeline, and dashboard owned by the caller that carries
   *  `tag` (HEL-366, extended to dashboards HEL-907 V95; `POST /api/workspace/teardown`). A
   *  pipeline's Outputs/placements and a dashboard's panels carry no tag of their own -- they
   *  cascade automatically with their owning resource. Refuses the WHOLE call (200, `blocked:
   *  true`, nothing deleted) if any tagged DATA SOURCE has a dependent pipeline outside this same
   *  tag batch — untagged, OR tagged into a different, live batch — that an ordinary
   *  single-resource delete's cascade would otherwise reach; dashboards and pipelines carry no
   *  analogous guard of their own. The response's `conflicts` names each blocked resource and
   *  why. All-or-nothing: on success every resource tagged `tag` is deleted; on a block, NOTHING
   *  is deleted, not even the unblocked portion. Idempotent — a repeat call with the same tag
   *  after success reports all-zero counts. Pass `dryRun: true` to compute and return the
   *  identical plan (same counts/conflicts shape) without deleting anything — ALWAYS call with
   *  `dryRun: true` first to verify scope before a real teardown, since deletion is permanent. */
  teardownResources(input: { tag: string; dryRun?: boolean }): Promise<TeardownResponse> {
    return this.http.post<TeardownResponse>("/api/workspace/teardown", input);
  }

  // ── Agent preferences + memory (HEL-521, 420-C) ─────────────────────────

  /** Get the authenticated token owner's agent-authoring preferences
   *  (`GET /api/preferences`, HEL-472 / 420-A). Thin pass-through, no
   *  reshaping — consumed by `buildWorkspaceContext`'s `agentContext`. */
  getAgentPreferences(): Promise<AgentPreferencesResponse> {
    return this.http.get<AgentPreferencesResponse>("/api/preferences");
  }

  /** List the authenticated token owner's stored agent-memory entries
   *  (`GET /api/agent/memory`, HEL-478 / 420-B), newest-`createdAt`-first.
   *  Thin pass-through, no reshaping — `buildWorkspaceContext` re-sorts and
   *  caps this itself (design.md Decision 6); this method never writes
   *  (never calls `touch`). */
  listAgentMemory(): Promise<AgentMemoryEntryResponse[]> {
    return this.http.get<AgentMemoryEntryResponse[]>("/api/agent/memory");
  }
}
