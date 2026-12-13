// Pipeline run, run-history, analyze and step-preview API calls (split out of pipelineService.ts, HEL-1966; moved verbatim).

import { invalidatePipeline } from "../../panels/state/outputFreshness";
import type {
  AssertionSummary,
  PipelineAnalyzeResponse,
  PipelineRunRecord,
  RunStatusResponse,
} from "../types/pipelineStep";
import { httpClient } from "../../../services/httpClient";

export interface RunResult {
  rowCount: number;
  rows: Record<string, unknown>[];
  stepRowCounts: Record<string, number>;
  sourceRowCount: number;
  /** HEL-861: `true` when this run's source read (or a join/union/lookup secondary source read)
   *  was capped by the backend's 1000-row run limit — the run's rowCount/results describe only a
   *  partial population, not the full source. */
  sourceTruncated?: boolean;
  sourceAvailableRowCount?: number;
  /** Server-composed, ready-to-render sentence explaining exactly what was read vs. what exists.
   *  Render verbatim — do not re-derive wording client-side. */
  truncationNotice?: string;
  /** HEL-1696: `rows` is a preview of at most 10 rows; `rowCount` is the true total and this is `true` when they differ.
   *  Optional so a client tolerates an older server that never sends it. */
  rowsTruncated?: boolean;
}

export async function runPipeline(pipelineId: string, dryRun?: boolean): Promise<RunResult> {
  /* eslint-disable no-restricted-syntax -- HEL-2117: passed to httpClient (axios applies the baseURL) */
  const url = dryRun
    ? `/api/pipelines/${pipelineId}/run?dry=true`
    : `/api/pipelines/${pipelineId}/run`;
  /* eslint-enable no-restricted-syntax */
  const response = await httpClient.post<RunResult>(url);
  invalidatePipeline(pipelineId);
  return response.data;
}

export async function fetchRunStatus(
  pipelineId: string,
  runId: string,
): Promise<RunStatusResponse> {
  const response = await httpClient.get<RunStatusResponse>(
    `/api/pipelines/${pipelineId}/runs/${runId}`,
  );
  return response.data;
}

/** Zero-valued fallback for a run's `assertions` summary — mirrors the
 *  backend's own `AssertionSummary()` default (HEL-576, design.md Decision 1). */
const EMPTY_ASSERTION_SUMMARY: AssertionSummary = {
  passed: 0,
  warnFailed: 0,
  errorFailed: 0,
  failures: [],
};

/** HEL-417: `triggerSource` is server-side-defaulted and non-optional in the
 *  Scala wire shape, so a compliant backend always sends it — but normalize
 *  defensively at this boundary anyway (a legacy/mocked response omitting the
 *  field would otherwise surface as `undefined` in the UI) rather than trust
 *  every caller to special-case it, mirroring `normalizeSchedule`'s
 *  Option=None-omission precedent above. `assertions` (HEL-576) gets the same
 *  defensive treatment. */
export function normalizeRunRecord(run: PipelineRunRecord): PipelineRunRecord {
  return {
    ...run,
    triggerSource: run.triggerSource ?? "manual",
    // The route omits these when unset (no explicit nulls on the wire); the client type is `T | null`.
    completedAt: run.completedAt ?? null,
    rowCount: run.rowCount ?? null,
    errorLog: run.errorLog ?? null,
    assertions: run.assertions ?? EMPTY_ASSERTION_SUMMARY,
  };
}

export async function fetchRunHistory(pipelineId: string): Promise<PipelineRunRecord[]> {
  const response = await httpClient.get<PipelineRunRecord[]>(
    `/api/pipelines/${pipelineId}/run-history`,
  );
  return response.data.map(normalizeRunRecord);
}

export async function analyzePipeline(pipelineId: string): Promise<PipelineAnalyzeResponse> {
  const response = await httpClient.get<PipelineAnalyzeResponse>(
    `/api/pipelines/${pipelineId}/analyze`,
  );
  return response.data;
}

export interface StepPreviewResponse {
  rows: Record<string, unknown>[];
  rowCount: number;
}

export async function fetchStepPreview(
  pipelineId: string,
  stepId: string,
): Promise<StepPreviewResponse> {
  const response = await httpClient.get<StepPreviewResponse>(
    `/api/pipelines/${pipelineId}/steps/${stepId}/preview`,
  );
  return response.data;
}
