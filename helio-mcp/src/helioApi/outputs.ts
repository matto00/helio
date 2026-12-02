/**
 * `HelioApi` methods for Outputs: CRUD, history, insight, rows, previews and capabilities. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import { pathSegment } from "../pathSegment.js";
import type {
  OutputInsightRefreshResponse,
  OutputInsightResponse,
  OutputFilterCapabilitiesResponse,
  Paged,
  UpdateOutputRequest,
  AssertionStatusResponse,
  OutputHistoryResponse,
  OutputProvenanceResponse,
  CreateOutputRequest,
  DeleteOutputResponse,
  NodeCapabilitiesResponse,
  OutputPanelPlacementResponse,
  OutputResponse,
  OutputsResponse,
  PipelinePreviewResponse,
} from "../types.js";
import { HelioApiPipelineRuns } from "./pipelineRuns.js";

export class HelioApiOutputs extends HelioApiPipelineRuns {
  // ── Outputs (HEL-906/HEL-907 task 3.5) ──────────────────────────────────

  /** `POST /api/pipelines/:id/outputs`. `nodeStepId` absent means a root-bound Output --
   *  `req.rootId` (HEL-913, multi-root only) names WHICH root; omitted on a single-root
   *  pipeline (the backend auto-resolves the one root). */
  createOutput(pipelineId: string, req: CreateOutputRequest): Promise<OutputResponse> {
    return this.http.post<OutputResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/outputs`,
      req,
    );
  }

  /** `GET /api/pipelines/:id/outputs?nodeStepId=`. `nodeStepId` omitted lists every Output on
   *  the pipeline; passed, scopes to that one node. */
  listOutputsByPipeline(pipelineId: string, nodeStepId?: string): Promise<OutputsResponse> {
    return this.http.get<OutputsResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/outputs`,
      { nodeStepId },
    );
  }

  /** `GET /api/outputs?offset&limit` — lean, top-level, paginated list of every Output the
   *  caller OWNS (HEL-906 cycle 7, task 2.6, absorbs HEL-722). */
  listAllOutputs(limit = 200, offset = 0): Promise<Paged<OutputResponse>> {
    return this.http.get<Paged<OutputResponse>>("/api/outputs", { limit, offset });
  }

  /** `GET /api/outputs/:id`. Sharing-aware (owner/editor/viewer of the parent pipeline). */
  getOutput(outputId: string): Promise<OutputResponse> {
    return this.http.get<OutputResponse>(`/api/outputs/${pathSegment(outputId, "outputId")}`);
  }

  /** `PATCH /api/outputs/:id`. Owner-only; `config`, when present, is shallow-merged (each
   *  top-level key replaces) rather than replacing wholesale; unknown keys are a 400 (HEL-1313). */
  updateOutput(outputId: string, patch: UpdateOutputRequest): Promise<OutputResponse> {
    return this.http.patch<OutputResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}`,
      patch,
    );
  }

  /** `DELETE /api/outputs/:id`. Owner-only; also deletes every placement Panel bound to this
   *  Output (V94 `panels.output_id ON DELETE CASCADE`, reported back explicitly here). */
  deleteOutput(outputId: string): Promise<DeleteOutputResponse> {
    return this.http.delete<DeleteOutputResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}`,
    );
  }

  /** `GET /api/outputs/:id/panels` — the placements report used before a destructive delete. */
  listOutputPanels(outputId: string): Promise<OutputPanelPlacementResponse[]> {
    return this.http.get<OutputPanelPlacementResponse[]>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/panels`,
    );
  }

  /** `GET /api/outputs/:id/assertion-status`. */
  getOutputAssertionStatus(outputId: string): Promise<AssertionStatusResponse> {
    return this.http.get<AssertionStatusResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/assertion-status`,
    );
  }

  /** `GET /api/outputs/:id/provenance` (`get_output_provenance`, HEL-1206). */
  getOutputProvenance(outputId: string): Promise<OutputProvenanceResponse> {
    return this.http.get<OutputProvenanceResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/provenance`,
    );
  }

  /** `GET /api/outputs/:id/history` (`get_output_history`, HEL-1274). `limit`/`since` are sent
   *  only when defined, so the backend defaults (limit 30) apply otherwise. */
  getOutputHistory(
    outputId: string,
    opts: { limit?: number; since?: string } = {},
  ): Promise<OutputHistoryResponse> {
    const params: Record<string, string | number> = {};
    if (opts.limit !== undefined) params.limit = opts.limit;
    if (opts.since !== undefined) params.since = opts.since;
    return this.http.get<OutputHistoryResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/history`,
      params,
    );
  }

  /** `GET /api/outputs/:id/insight` (`get_output_insight`, HEL-1747): the backend role-shapes it. */
  getOutputInsight(outputId: string): Promise<OutputInsightResponse> {
    return this.http.get<OutputInsightResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/insight`,
    );
  }

  /** `POST /api/outputs/:id/insight/refresh` (`refresh_insight`, HEL-1747): 202, no request body. */
  refreshOutputInsight(outputId: string): Promise<OutputInsightRefreshResponse> {
    return this.http.post<OutputInsightRefreshResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/insight/refresh`,
    );
  }

  /** `GET /api/outputs/:id/rows?offset&limit` — paginated latest-run row snapshot
   *  (`get_output_rows`, replaces the retired `get_data_type_rows`). */
  getOutputRows(
    outputId: string,
    limit = 200,
    offset = 0,
  ): Promise<Paged<Record<string, unknown>>> {
    return this.http.get<Paged<Record<string, unknown>>>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/rows`,
      {
        limit,
        offset,
      },
    );
  }

  /** `POST /api/pipelines/:id/preview?outputId=`. `outputId` absent previews every Output on the
   *  pipeline; passed, scopes to that one. Both arms return the identical
   *  `{outputs: [{outputId, preview}]}` envelope — no branching logic needed here. */
  previewOutputs(pipelineId: string, outputId?: string): Promise<PipelinePreviewResponse> {
    return this.http.post<PipelinePreviewResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/preview`,
      {},
      { outputId },
    );
  }

  /** `GET /api/pipelines/:id/capabilities?stepId=` (`get_output_capabilities`, replaces the
   *  retired `get_panel_capabilities`, which called a route HEL-904 deleted). `stepId` absent
   *  means the pipeline's raw source. */
  getOutputCapabilities(pipelineId: string, stepId?: string): Promise<NodeCapabilitiesResponse> {
    return this.http.get<NodeCapabilitiesResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/capabilities`,
      {
        stepId,
      },
    );
  }

  /** `GET /api/outputs/:id/filter-capabilities` (HEL-1188): per-column filter operators plus
   *  (HEL-1193) the control kinds each column is eligible for. Distinct from
   *  `getOutputCapabilities`, the pipeline-step binding menu. */
  getOutputFilterCapabilities(outputId: string): Promise<OutputFilterCapabilitiesResponse> {
    return this.http.get<OutputFilterCapabilitiesResponse>(
      `/api/outputs/${pathSegment(outputId, "outputId")}/filter-capabilities`,
    );
  }
}
