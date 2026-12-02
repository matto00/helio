/**
 * `HelioApi` methods for pipeline runs and schedules. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import { LONG_REQUEST_TIMEOUT_SECONDS } from "../httpClient.js";
import { pathSegment } from "../pathSegment.js";
import { computeRunWarnings } from "../runWarnings.js";
import type {
  PipelineScheduleResponse,
  PipelineSummaryResponse,
  PutPipelineScheduleRequest,
  RunResultResponse,
} from "../types.js";
import type { RunOutcome } from "./types.js";
import { HelioApiPipelines } from "./pipelines.js";

export class HelioApiPipelineRuns extends HelioApiPipelines {
  // HEL-907 task 3.4: createPipelineFromShape REMOVED outright -- its only caller
  // (create_pipeline_from_shape) is retired; replaced by addOutputsFromShapeHandler
  // (tools/pipelinesHandlers.ts), which expands a shape onto an EXISTING pipeline node instead
  // of always creating a brand-new pipeline, composing expandPipelineShape/addPipelineStep/
  // createOutput directly rather than through a dedicated helioApi method.

  /** Run a pipeline to completion. Synchronous on `main`: the POST returns only
   *  after the in-process engine finishes and writes rows to its Output(s) —
   *  no polling, no race. Re-reads the summary for persisted status so the
   *  result chains directly into place_outputs. */
  async runPipeline(pipelineId: string, dry = false): Promise<RunOutcome> {
    const result = await this.http.post<RunResultResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/run`,
      undefined,
      dry ? { dry: "true" } : undefined,
      { minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS },
    );
    const summary = await this.http.get<PipelineSummaryResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}`,
    );
    return {
      pipelineId,
      status: summary.lastRunStatus ?? "succeeded",
      rowCount: result.rowCount,
      primarySourceRowCount: result.sourceRowCount ?? 0,
      // HEL-861: default to `false`, never `undefined` — see RunOutcome's doc comment.
      truncated: result.sourceTruncated ?? false,
      primaryAvailableRowCount: result.sourceAvailableRowCount,
      truncationNotice: result.truncationNotice,
      // HEL-890 (design.md D2): default to `[]`, never `undefined` — same reasoning as `truncated`.
      truncatedReads: result.truncatedReads ?? [],
      runId: result.runId,
      ...(await this.stepCountFields(pipelineId, summary, result)),
      ...(await this.pagingStopFields(pipelineId, result.runId)),
    };
  }

  /** HEL-1932: `pagingStops` of the run's persisted record. HEL-1939: ONE bounded read of that run's record by id
   *  (never the pipeline's full history, and no fallback to it when the route is missing: an older backend's 404
   *  leaves `pagingStops` absent). Every other case (no run id, a record for another id, no recorded value, any
   *  error) yields no key. Swallows EVERY error on purpose: the run has already completed, so a read failure must
   *  never fail or alter its outcome. */
  private async pagingStopFields(
    pipelineId: string,
    runId: string | undefined,
  ): Promise<Pick<RunOutcome, "pagingStops">> {
    if (!runId) return {};
    try {
      const record = await this.getPipelineRunRecord(pipelineId, runId);
      if (record?.id !== runId) return {};
      const stops = record.truncation?.pagingStops;
      return Array.isArray(stops) ? { pagingStops: stops } : {};
    } catch {
      return {};
    }
  }

  /** HEL-1069: `stepRowCounts`/`stepCountsAvailable`/`warnings` for a run result. Reads the step
   *  graph only when counts exist; a step-graph read that does not return an array (never the case
   *  against the real backend) degrades to no warnings rather than failing the run. */
  private async stepCountFields(
    pipelineId: string,
    summary: PipelineSummaryResponse,
    result: RunResultResponse,
  ): Promise<Pick<RunOutcome, "stepRowCounts" | "stepCountsAvailable" | "warnings">> {
    const stepRowCounts = result.stepRowCounts ?? {};
    if (Object.keys(stepRowCounts).length === 0) {
      return { stepRowCounts, stepCountsAvailable: false };
    }
    const steps = await this.listPipelineSteps(pipelineId);
    return {
      stepRowCounts,
      stepCountsAvailable: true,
      warnings: Array.isArray(steps)
        ? computeRunWarnings({
            steps,
            stepRowCounts,
            sourceRowCount: result.sourceRowCount ?? 0,
            primaryRootId: summary.roots?.[0]?.id,
          })
        : [],
    };
  }

  /** `GET /api/pipelines/:id/schedule` (HEL-415). A pipeline with no
   *  schedule 404s server-side (`PipelineScheduleService`) — surfaced
   *  verbatim by the tool's `guarded` handler, never converted into an
   *  absent/empty success value here. */
  getPipelineSchedule(pipelineId: string): Promise<PipelineScheduleResponse> {
    return this.http.get<PipelineScheduleResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/schedule`,
    );
  }

  /** `PUT /api/pipelines/:id/schedule` (HEL-415) — a genuine upsert: the
   *  backend reuses the existing schedule's id/createdAt when one already
   *  exists, so calling this twice for the same pipeline PUTs to the same
   *  path rather than forking into a create-vs-update case. `body` is the
   *  ALREADY-BUILT wire body (`buildSetPipelineScheduleBody` in
   *  `tools/scheduleTools.ts` does the omit-vs-absent `enabled` encoding
   *  before calling this method), matching this class's established
   *  already-built-patch convention (`updatePipelineStep`/`updatePanel`). */
  setPipelineSchedule(
    pipelineId: string,
    body: PutPipelineScheduleRequest,
  ): Promise<PipelineScheduleResponse> {
    return this.http.put<PipelineScheduleResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/schedule`,
      body,
    );
  }

  /** `DELETE /api/pipelines/:id/schedule` (HEL-415). The route is
   *  `ServiceResponse.runNoContent` — an empty 204 body — so, exactly like
   *  `deleteDashboard`/`deletePipeline`, a synthesised acknowledgement is
   *  returned rather than `void`: `guarded()`'s `JSON.stringify(value, null,
   *  2)` yields `undefined` (not a string at all) for an actual `undefined` return,
   *  which would be a broken tool result. Deliberately `{ pipelineId }`, NOT
   *  `{ id }` (design.md D11): the caller addresses the schedule by its
   *  PIPELINE id and never sees the schedule's own id, so echoing it back
   *  under the `id` key would misrepresent whose id it is. */
  async deletePipelineSchedule(pipelineId: string): Promise<{ deleted: true; pipelineId: string }> {
    await this.http.delete(`/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/schedule`);
    return { deleted: true, pipelineId };
  }
}
