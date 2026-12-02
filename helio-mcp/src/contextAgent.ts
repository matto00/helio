/**
 * The `agentContext` section of the workspace context: preferences plus the top-ranked memory entries.
 *
 * Split from `context.ts` (HEL-1945), moved verbatim; `context.ts` re-exports the public names.
 */

import type { HelioApi } from "./helioApi.js";
import type { AgentMemoryEntryResponse, AgentPreferencesResponse } from "./types.js";
import type { WorkspaceContext } from "./context.js";

// ── Agent context (HEL-521, 420-C) ───────────────────────────────────────
//
// An INDEPENDENT TypeScript implementation of the identical top-N ranking
// `WorkspaceContextService.rankMemoryEntries`/`AgentMemoryTopN` (Scala)
// enforces — no shared runtime between the backend and helio-mcp, so parity
// is achieved by duplicating the rule (same N, independently defined, design.md
// Decision 6) and testing each side separately. This path NEVER calls a write
// endpoint against `/api/agent/memory` — touching a surfaced entry's
// `lastUsedAt` is reserved for the backend NL-authoring grounding path only
// (design.md Decision 4).

/** Surfaced-memory cap — mirrors the backend's `WorkspaceContextService.AgentMemoryTopN`
 *  (same value, independently defined per design.md Decision 6). */
const AGENT_MEMORY_TOP_N = 20;

/** The all-empty `agentContext.preferences` default — used when the preferences fetch fails
 *  (design.md Decision 6's "degrade that one section to empty" contract), mirroring the
 *  backend's `WorkspaceContextAgentSection.empty.preferences`. */
const AGENT_PREFERENCES_EMPTY: AgentPreferencesResponse = { extras: {} };

/** Ranks `entries` most-recently-useful first: entries with a `lastUsedAt` sorted descending by
 *  that timestamp, followed by never-used (`lastUsedAt` absent) entries in their incoming order
 *  (mirrors the backend's `rankMemoryEntries` — "nulls-last"; `listAgentMemory` already returns
 *  newest-`createdAt`-first). Does NOT truncate to `AGENT_MEMORY_TOP_N` itself — callers
 *  `.slice()` separately, so this stays independently unit-testable against an unbounded input. */
export function rankMemoryEntries(entries: AgentMemoryEntryResponse[]): AgentMemoryEntryResponse[] {
  const touched: AgentMemoryEntryResponse[] = [];
  const neverUsed: AgentMemoryEntryResponse[] = [];
  for (const entry of entries) {
    if (entry.lastUsedAt !== undefined) touched.push(entry);
    else neverUsed.push(entry);
  }
  touched.sort((a, b) => Date.parse(b.lastUsedAt as string) - Date.parse(a.lastUsedAt as string));
  return [...touched, ...neverUsed];
}

/** Fetches `agentContext`'s two sources via their OWN separate, independently `.catch`-guarded
 *  calls (design.md Decision 6) — explicitly NOT folded into `buildWorkspaceContext`'s existing
 *  fail-fast `Promise.all([...])`, since a rejection there would fail the WHOLE
 *  `get_workspace_context` call instead of degrading only this section (mirrors the existing
 *  per-pipeline `stepsError` degrade-not-fail precedent, also its own isolated `catch`, not
 *  inside that same `Promise.all`). Never calls `touch` — this is a pure read. */
export async function buildAgentContext(api: HelioApi): Promise<WorkspaceContext["agentContext"]> {
  const [preferences, rawMemory] = await Promise.all([
    api.getAgentPreferences().catch(() => AGENT_PREFERENCES_EMPTY),
    api.listAgentMemory().catch(() => [] as AgentMemoryEntryResponse[]),
  ]);
  return {
    preferences,
    memory: rankMemoryEntries(rawMemory).slice(0, AGENT_MEMORY_TOP_N),
  };
}
