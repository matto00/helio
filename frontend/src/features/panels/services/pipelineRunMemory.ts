// What this page knows about each pipeline's runs. It outlives the shared stream (`pipelineRunFanout.ts`), so a
// resubscribe compares with it instead of starting over, and it is forgotten on a session reset.

import { declareSessionResetCoverage } from "../../../shared/session/sessionReset";
import { onFreshnessReset } from "../state/outputFreshness";

// HEL-1392 design.md D5: the last terminal run id observed per pipeline. Without it a run that finished while no card
// was subscribed would go unnoticed. Its presence is also the "run baseline" row reuse requires (`hasRunBaseline`).
const lastObservedRunIdByPipeline = new Map<string, string>();
// Pipelines for which a `runs/latest` read was answered (a run, or none): later answers are comparisons (HEL-2269).
const answeredPipelines = new Set<string>();
// Runs that listeners were told about, by what told them: a live event, or the persisted record (HEL-2269).
const announcedRuns = new Map<string, "record" | "event">();

function forgetRuns(): void {
  lastObservedRunIdByPipeline.clear();
  answeredPipelines.clear();
  announcedRuns.clear();
}
// Logout (and every test) forgets them with the rest of the freshness state.
onFreshnessReset(forgetRuns);
declareSessionResetCoverage(
  "features/panels/services/pipelineRunMemory.ts",
  ["lastObservedRunIdByPipeline", "answeredPipelines", "announcedRuns"],
  "outputFreshness",
);

export function rememberObservedRun(pipelineId: string, runId: string): void {
  lastObservedRunIdByPipeline.set(pipelineId, runId);
}

export function markRunsAnswered(pipelineId: string): void {
  answeredPipelines.add(pipelineId);
}

export function wereRunsAnswered(pipelineId: string): boolean {
  return answeredPipelines.has(pipelineId);
}

export function announcedBy(runId: string): "record" | "event" | undefined {
  return announcedRuns.get(runId);
}

export function markAnnounced(runId: string, by: "record" | "event"): void {
  announcedRuns.set(runId, by);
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
    lastObservedRunIdByPipeline.set(pipelineId, runId);
  }
}

/** Test helper: forgets every recorded run. */
export function resetRunBaselines(): void {
  forgetRuns();
}
