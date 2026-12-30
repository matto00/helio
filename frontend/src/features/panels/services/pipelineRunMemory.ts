// What this page knows about each pipeline's runs. It outlives the shared stream (`pipelineRunFanout.ts`), so a
// resubscribe compares with it instead of starting over, and it is forgotten on a session reset.

import { declareSessionResetCoverage } from "../../../shared/session/sessionReset";
import { onFreshnessReset } from "../state/outputFreshness";

// HEL-1392 design.md D5: the last terminal run id observed per pipeline. Without it a run that finished while no card
// was subscribed would go unnoticed. Its presence is also the "run baseline" row reuse requires (`hasRunBaseline`).
const lastObservedRunIdByPipeline = new Map<string, string>();
// Pipelines for which a `runs/latest` read was answered (a run, or none): later answers are comparisons (HEL-2269).
const answeredPipelines = new Set<string>();
type ToldBy = "record" | "event";

// HEL-2276 D8: every run the page has taken as known, so a snapshot naming it again is not news; and, for one that
// listeners were told about, what told them (HEL-2269).
const knownRuns = new Map<string, ToldBy | null>();
// The order they were learned in, per pipeline and apart for successes, to keep only the newest few of each: a snapshot
// names the newest succeeded and the newest finished run, so neither can be pushed out by the other outcomes.
const knownOrder = new Map<string, string[]>();
const KEPT_PER_OUTCOME = 8;

function know(pipelineId: string, runId: string, status: string, by: ToldBy | null): void {
  knownRuns.set(runId, by ?? knownRuns.get(runId) ?? null);
  const key = `${pipelineId} ${status === "succeeded" ? "succeeded" : "other"}`;
  const order = (knownOrder.get(key) ?? []).filter((id) => id !== runId);
  order.push(runId);
  if (order.length > KEPT_PER_OUTCOME) knownRuns.delete(order.shift() as string);
  knownOrder.set(key, order);
}

function forgetRuns(): void {
  lastObservedRunIdByPipeline.clear();
  answeredPipelines.clear();
  knownRuns.clear();
  knownOrder.clear();
}
// Logout (and every test) forgets them with the rest of the freshness state.
onFreshnessReset(forgetRuns);
declareSessionResetCoverage(
  "features/panels/services/pipelineRunMemory.ts",
  ["lastObservedRunIdByPipeline", "answeredPipelines", "knownRuns", "knownOrder"],
  "outputFreshness",
);

export function rememberObservedRun(pipelineId: string, runId: string, status = "succeeded"): void {
  lastObservedRunIdByPipeline.set(pipelineId, runId);
  know(pipelineId, runId, status, null);
}

/** True when the page has adopted or announced `runId`. */
export function isRunKnown(runId: string): boolean {
  return knownRuns.has(runId);
}

export function markRunsAnswered(pipelineId: string): void {
  answeredPipelines.add(pipelineId);
}

export function wereRunsAnswered(pipelineId: string): boolean {
  return answeredPipelines.has(pipelineId);
}

export function announcedBy(runId: string): ToldBy | undefined {
  return knownRuns.get(runId) ?? undefined;
}

export function markAnnounced(pipelineId: string, runId: string, status: string, by: ToldBy): void {
  know(pipelineId, runId, status, by);
}

/** True once a terminal run id has been recorded for `pipelineId` in this page's lifetime. */
export function hasRunBaseline(pipelineId: string): boolean {
  return lastObservedRunIdByPipeline.has(pipelineId);
}

/** HEL-1575 D5: the last terminal run id observed for `pipelineId`, for capturing a warm entry. */
export function getObservedRunId(pipelineId: string): string | undefined {
  return lastObservedRunIdByPipeline.get(pipelineId);
}

/** HEL-1575 D5 step 4: seeds a run id captured before a reload, so the first reconcile after the reload
 *  is a real comparison (a run that finished meanwhile bumps the generation) rather than a silent first
 *  observation. Never overwrites an id already observed in this page's lifetime. */
export function seedObservedRun(pipelineId: string, runId: string): void {
  if (!lastObservedRunIdByPipeline.has(pipelineId)) {
    rememberObservedRun(pipelineId, runId);
  }
}

/** Test helper: forgets every recorded run. */
export function resetRunBaselines(): void {
  forgetRuns();
}
