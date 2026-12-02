/**
 * `HelioApi` methods for pipeline structure: roots, steps, shapes, analyze and run history. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import { pathSegment } from "../pathSegment.js";
import type {
  PipelineAnalyzeConciseResponse,
  PipelineAnalyzeProposalResponse,
  PipelineAnalyzeResponse,
  PipelineProposal,
  PipelineRunRecordResponse,
  PipelineShapeCatalogEntryResponse,
  PipelineContextAnalyzeResponse,
  PipelineContextDetailsResponse,
  PipelineStepResponse,
  PipelineSummaryResponse,
  ExpandPipelineShapeResponse,
  ShapeStepExpansionResponse,
  UpdatePipelineStepRequest,
  PipelineProposalOutput,
  PipelineProposalStep,
  CreatePipelineRootRequest,
  PipelineRootSummaryResponse,
  RemovePipelineRootResponse,
} from "../types.js";
import type { PipelineWithSteps } from "./types.js";
import { HelioApiSources } from "./sources.js";

export class HelioApiPipelines extends HelioApiSources {
  // HEL-907 evaluator-final non-blocking note 1: `listDataTypes` (GET /api/types) REMOVED --
  // zero call sites since cycle 10 (`/api/types` itself was deleted by HEL-904; this was a
  // dead client-side method calling a dead route, never caught because nothing exercised it).

  /** `tag` (HEL-366), when given, restricts results to the caller's pipelines whose `tag`
   *  exactly matches — an owner-scoped exact-match filter, not a search. */
  listPipelines(tag?: string): Promise<PipelineSummaryResponse[]> {
    return this.http.get<PipelineSummaryResponse[]>("/api/pipelines", { tag });
  }

  /** Compose: summary (`/:id`) + ordered steps (`/:id/steps`). */
  async getPipeline(pipelineId: string): Promise<PipelineWithSteps> {
    const [summary, steps] = await Promise.all([
      this.http.get<PipelineSummaryResponse>(
        `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}`,
      ),
      this.http.get<PipelineStepResponse[]>(
        `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/steps`,
      ),
    ]);
    return { ...summary, steps };
  }

  /** `concise` (HEL-865 design.md D5): opt-in, forwarded as a query param, mirroring
   *  `runPipeline`'s `dry ? { dry: "true" } : undefined` precedent. The two modes return WHOLLY
   *  DIFFERENT top-level shapes (`PipelineAnalyzeConciseResponse` `{nodes}` vs
   *  `PipelineAnalyzeResponse` `{id,name,sourceSchemas,steps}`), hence the overload rather than a
   *  merely widened parameter — absent/false keeps today's return type and byte-identical
   *  response, matching HEL-914's precedent for the REST half. */
  analyzePipeline(pipelineId: string, concise?: false): Promise<PipelineAnalyzeResponse>;
  analyzePipeline(pipelineId: string, concise: true): Promise<PipelineAnalyzeConciseResponse>;
  analyzePipeline(
    pipelineId: string,
    concise?: boolean,
  ): Promise<PipelineAnalyzeResponse | PipelineAnalyzeConciseResponse> {
    return this.http.get<PipelineAnalyzeResponse | PipelineAnalyzeConciseResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/analyze`,
      concise ? { concise: "true" } : undefined,
    );
  }

  /** Persisted run history for a pipeline, most-recent-first (`startedAt
   *  DESC`), each entry carrying its own `assertions` summary (HEL-576/
   *  HEL-581, `GET /api/pipelines/:id/run-history`). Thin pass-through,
   *  mirrors `analyzePipeline`'s style — no reshaping. */
  getPipelineRunHistory(pipelineId: string): Promise<PipelineRunRecordResponse[]> {
    return this.http.get<PipelineRunRecordResponse[]>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/run-history`,
    );
  }

  /** HEL-1939: ONE persisted run record by id (`GET /api/pipelines/:id/run-history/:runId`), the same shape
   *  and access rule as a `getPipelineRunHistory` entry, without reading the pipeline's other runs. */
  getPipelineRunRecord(pipelineId: string, runId: string): Promise<PipelineRunRecordResponse> {
    return this.http.get<PipelineRunRecordResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/run-history/${pathSegment(runId, "runId")}`,
    );
  }

  /** Dry-analyze a not-yet-created `PipelineProposal` (HEL-381,
   *  `POST /api/pipelines/analyze-proposal`) — projects the source/step
   *  schema without writing anything (no ids minted). Thin pass-through,
   *  mirrors `analyzePipeline`'s style. */
  analyzePipelineProposal(proposal: PipelineProposal): Promise<PipelineAnalyzeProposalResponse> {
    return this.http.post<PipelineAnalyzeProposalResponse>(
      "/api/pipelines/analyze-proposal",
      proposal,
    );
  }

  /** List every registered smart pipeline shape with its catalog metadata (HEL-391/402) —
   *  id/label/description/paramsSchema/outputContract, sorted by id. `outputContract.rowCount`/
   *  `description` carry the real signal. Thin pass-through, no reshaping. */
  listPipelineShapes(): Promise<PipelineShapeCatalogEntryResponse[]> {
    return this.http.get<PipelineShapeCatalogEntryResponse[]>("/api/pipeline-shapes");
  }

  /** `POST /api/pipelines` -- HEL-907 task 3.2 retargeted this onto the single-call
   *  transactional shape (HEL-906): `steps`/`outputs` are OPTIONAL (absent/empty preserves the
   *  simple `{name, roots}` create); non-empty builds the pipeline, its steps
   *  (resolving `parentStepId` against earlier `clientId`s in the SAME call), and its Outputs
   *  (resolving `nodeStepClientId` the same way) in ONE transaction. An implicit single output
   *  from the retired DataType/Metric model is no longer created at all -- pass `outputs` if any
   *  are wanted.
   *
   *  HEL-913 task 9.1: `roots` REPLACES the retired scalar `sourceDataSourceId` outright -- the
   *  backend hard-rejects (400) a body naming the old scalar field or omitting `roots` (design.md
   *  decision 11, "no deprecation"). `create_pipeline` itself stays single-root (one caller-
   *  resolved source, wrapped in a one-element `roots` array) -- multi-root pipeline creation is
   *  not this tool's scope; `add_root`/`remove_root` (below) are the multi-root entry points. */
  createPipeline(input: {
    name: string;
    roots: CreatePipelineRootRequest[];
    tag?: string;
    steps?: PipelineProposalStep[];
    outputs?: PipelineProposalOutput[];
  }): Promise<PipelineSummaryResponse> {
    return this.http.post<PipelineSummaryResponse>("/api/pipelines", input);
  }

  /** `POST /api/pipelines/:id/roots` (`add_root`, HEL-913 R6) -- appends a new root at the next
   *  available position. `req` is the SAME `CreatePipelineRootRequest` shape `roots[]` uses at
   *  create time -- an existing `sourceId` OR an inline source spec (`csv` not supported
   *  inline, same constraint as `create_pipeline`'s inline branch). */
  addPipelineRoot(
    pipelineId: string,
    req: CreatePipelineRootRequest,
  ): Promise<PipelineRootSummaryResponse> {
    return this.http.post<PipelineRootSummaryResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/roots`,
      req,
    );
  }

  /** `DELETE /api/pipelines/:id/roots/:rootId` (`remove_root`, HEL-913 R7) -- refuses to remove
   *  the pipeline's LAST root, and refuses when a surviving lane still references a node that
   *  would be deleted (both named 400s, nothing partially applied). On success, deletes every
   *  step descending from this root and reports the counts. */
  removePipelineRoot(pipelineId: string, rootId: string): Promise<RemovePipelineRootResponse> {
    return this.http.delete<RemovePipelineRootResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/roots/${pathSegment(rootId, "rootId")}`,
    );
  }

  /** Append a step (`POST /api/pipelines/:id/steps`). `config` shape is keyed by `type` (e.g.
   *  limit → {count}). `parentStepId` (HEL-907 task 3.3), when present, splices the new step in
   *  directly after that EXISTING step id -- an alternative to `position` that can express
   *  placements `position` cannot, most notably branching a new tail off any existing node;
   *  absent extends the trunk (unchanged pre-existing default). */
  addPipelineStep(
    pipelineId: string,
    step: {
      type: string;
      config: Record<string, unknown>;
      parentStepId?: string;
      position?: number;
      enabled?: boolean;
      /** HEL-913 task 9.5: the alternative anchor to `parentStepId` -- names WHICH root a
       *  PARENTLESS step attaches to (extending THAT root's trunk). Mutually exclusive with
       *  `parentStepId` (both -> 400); unnecessary on a single-root pipeline. */
      rootId?: string;
      /** `true` = new sibling lane (needs `parentStepId`), nothing re-parented. */
      attachAsTail?: boolean;
      /** HEL-1069: opt-in backend guard -- 422 naming the steps instead of splicing over them. */
      rejectIfReparents?: boolean;
    },
  ): Promise<PipelineStepResponse> {
    return this.http.post<PipelineStepResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/steps`,
      step,
    );
  }

  /** Expand a shape's params into an ordered list of step create-payloads (HEL-402, the first
   *  HTTP caller of `PipelineShape.expand`). Pure — no persistence. A 404 (unknown shapeId) or 422
   *  (the shape's own params-validation failure, message verbatim) surfaces as a `HelioApiError`
   *  via the shared `describeError`/`guarded` path — never swallowed.
   *
   *  HEL-934/HEL-907 task 3.12: the real wire response is `ExpandPipelineShapeResponse`
   *  (`{steps, outputs?}`), NOT a bare `ShapeStepExpansionResponse[]` -- this method used to claim
   *  the bare-array shape and return the raw HTTP body unchanged, which is a live bug: every
   *  caller that iterated the result directly as an array (e.g. `for (const step of expansions)`)
   *  would throw at runtime the first time a shape expanded to any steps at all, since the real
   *  body is `{steps: [...], outputs: null}`. Unwraps `.steps` here so the external contract
   *  (`Promise<ShapeStepExpansionResponse[]>`) stays exactly what every existing caller already
   *  expects -- the fix is entirely internal to this method. */
  async expandPipelineShape(
    shapeId: string,
    params: Record<string, unknown>,
  ): Promise<ShapeStepExpansionResponse[]> {
    const response = await this.http.post<ExpandPipelineShapeResponse>(
      `/api/pipeline-shapes/${pathSegment(shapeId, "shapeId")}/expand`,
      { params },
    );
    return response.steps;
  }

  /** `GET /api/pipelines/context-details` (HEL-1619) -- every pipeline `listPipelines` returns,
   *  each with its steps and latest-run assertion summary, in ONE request. 404 on an older server. */
  getPipelineContextDetails(): Promise<PipelineContextDetailsResponse> {
    return this.http.get<PipelineContextDetailsResponse>("/api/pipelines/context-details");
  }

  /** `GET /api/pipelines/context-analyze` (HEL-1625) -- every pipeline `listPipelines` returns, each with the
   *  `steps` and `warnings` its `GET /api/pipelines/:id/analyze` returns, in ONE request. 404 on an older server. */
  getPipelineContextAnalyze(): Promise<PipelineContextAnalyzeResponse> {
    return this.http.get<PipelineContextAnalyzeResponse>("/api/pipelines/context-analyze");
  }

  /** `GET /api/pipelines/:id/steps` -- the pipeline's steps (each with `parentStepId`/`rootId`). */
  listPipelineSteps(pipelineId: string): Promise<PipelineStepResponse[]> {
    return this.http.get<PipelineStepResponse[]>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}/steps`,
    );
  }

  /** `PATCH /api/pipeline-steps/:id`. `patch` is the already-built wire body
   *  (see section note above) — `config`/`position` each independently
   *  patchable; NEVER carries a `type` key (design.md D2 — the backend always
   *  400s on a mismatched type and no-ops on a matching one, so it is
   *  deliberately not exposed by this tool at all). `config`, when provided,
   *  is decoded server-side against the step's EXISTING kind. */
  updatePipelineStep(
    stepId: string,
    patch: UpdatePipelineStepRequest,
  ): Promise<PipelineStepResponse> {
    return this.http.patch<PipelineStepResponse>(
      `/api/pipeline-steps/${pathSegment(stepId, "stepId")}`,
      patch,
    );
  }

  /** `DELETE /api/pipelines/:id`. Owner-only. Cascades to the pipeline's
   *  steps, run history, AND its Outputs (and their placements) -- unlike the
   *  retired DataType model, an Output has no independent lifecycle from its
   *  producing pipeline. */
  async deletePipeline(pipelineId: string): Promise<{ deleted: true; id: string }> {
    await this.http.delete(`/api/pipelines/${pathSegment(pipelineId, "pipelineId")}`);
    return { deleted: true, id: pipelineId };
  }

  /** `DELETE /api/pipeline-steps/:stepId`. Note the flat top-level path — a
   *  step is addressed by its own id, NOT nested under its pipeline. Removes a
   *  single transform step; re-run the pipeline to reflect the change.
   *
   *  HEL-934/HEL-907 task 3.12: this route answers `200 OK` with a real
   *  `{removedTailStepCount}` splice-on-delete report (HEL-906 task 3.2 --
   *  deleting a mid-tree step also removes every descendant step under the
   *  HEL-904 tree model), NOT an empty `204` like every other delete
   *  endpoint in this class. Previously discarded that body entirely
   *  (`await this.http.delete(...)`, never reading the response) -- an
   *  agent deleting one step in the middle of a branch had no way to learn
   *  it silently took N descendant steps with it. Surfaced explicitly now. */
  async deletePipelineStep(
    stepId: string,
  ): Promise<{ deleted: true; id: string; removedTailStepCount: number }> {
    const response = await this.http.delete<{ removedTailStepCount: number }>(
      `/api/pipeline-steps/${pathSegment(stepId, "stepId")}`,
    );
    return { deleted: true, id: stepId, removedTailStepCount: response.removedTailStepCount };
  }

  /** `PATCH /api/pipelines/:id`. Rename-only (design.md D1) — the backend's
   *  `UpdatePipelineRequest` has exactly one, required field. */
  updatePipeline(pipelineId: string, name: string): Promise<PipelineSummaryResponse> {
    return this.http.patch<PipelineSummaryResponse>(
      `/api/pipelines/${pathSegment(pipelineId, "pipelineId")}`,
      { name },
    );
  }
}
