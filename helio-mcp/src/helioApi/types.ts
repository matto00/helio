/**
 * Result/helper types of the `HelioApi` methods, split from `helioApi.ts` (HEL-1945). `helioApi.ts`
 * re-exports every type here except `RawCreateSourceResponse`, the internal wire shape of `POST /api/sources`.
 */

import { type RunWarning } from "../runWarnings.js";
import type {
  PagingStop,
  CsvPreview,
  DashboardResponse,
  DashboardSnapshot,
  DataSourceResponse,
  InferredSchemaResponse,
  PipelineStepResponse,
  PipelineSummaryResponse,
  RowsPreview,
} from "../types.js";

/** Raw `POST /api/sources` wire shape, before the missing-Option → `null`
 *  normalization described on `CreateSourceResult`. Exported only for the `helioApi/` modules (not re-exported from `helioApi.ts`) — an
 *  implementation detail of `createRestDataSource`/`createSqlDataSource`.
 *  HEL-907 evaluator-final-1: `dataType` (dead since HEL-904) replaced with the field the
 *  backend actually sends, `inferredSchema`; `rowCapNotice` added (was silently dropped too). */
export interface RawCreateSourceResponse {
  source: DataSourceResponse;
  inferredSchema?: InferredSchemaResponse;
  fetchError?: string;
  rowCapNotice?: string;
}

/** Inline column spec for a static data source. `required`/`default` (HEL-1081/1076
 *  design.md Decision 6) forward unchanged to the backend's `StaticColumnPayload` —
 *  an absent `default` means "no default", not the same as an explicit `null`. */
export interface StaticColumn {
  name: string;
  type: string;
  required?: boolean;
  default?: unknown;
}

/** run_pipeline outcome. The run is synchronous on `main`: a 200 already means completion and
 *  rows are written to the pipeline's Output(s) — nothing to poll. HEL-907 evaluator-final
 *  round-2 CR2: `outputDataTypeId` REMOVED — it hasn't existed on the wire since HEL-904 (this
 *  interface mapped it from `PipelineSummaryResponse.outputDataTypeId`, a field that field itself
 *  never had either — `JSON.stringify` silently dropped the resulting `undefined`, so no agent
 *  ever actually received it despite the tool description promising it). Call
 *  `list_outputs(pipelineId)` afterward for the produced Output id(s). */
/** HEL-890: one truncated read on a `run_pipeline` result -- mirrors the backend's
 *  `TruncatedReadResponse` exactly. `availableRowCount` is `undefined` only when the source's own
 *  driver cannot measure a true total (SQL never can; REST always can). */
export interface TruncatedRead {
  dataSourceName: string;
  rowsRead: number;
  availableRowCount?: number;
  /** HEL-1013: present only for a paged read that stopped at the row cap -- the pages fetched. */
  pagesFetched?: number;
  /** HEL-1012: the row cap this read was held to (the source's `rowCap`, else the default 1000). */
  rowCap: number;
  /** HEL-583: present only when a prefix/glob source left matching objects out; the objects read. */
  objectsRead?: number;
  /** HEL-606: present only for a webhook source in `incremental` mode that had dropped older rows. Everything it holds was read; this
   *  many rows were dropped earlier as newer ones arrived. */
  olderRowsDropped?: number;
  /** HEL-2279: present only for an incremental SQL source whose database holds new rows its last sync did not read; the next run
   *  reads on. */
  moreRowsWaiting?: boolean;
}

export interface RunOutcome {
  pipelineId: string;
  status: string;
  rowCount: number;
  /** HEL-890: renamed from `sourceRowCount` -- scoped to the PRIMARY source only, never a
   *  run-wide total. Do not compare against `truncated` (run-wide) as if they described the same
   *  scope. */
  primarySourceRowCount: number;
  /** HEL-861: `true` when the run's source read (or a join/union/lookup secondary source read)
   *  was capped by the 1000-row run limit — ALWAYS `false`, never `undefined`, so a truncated run
   *  is never indistinguishable from a missing field. `guarded`/`jsonResult` stringify this object
   *  verbatim (no bespoke formatter), so this is exactly what an agent reads. RUN-WIDE: `true` if
   *  ANY source (primary or secondary) was truncated -- see `truncatedReads` for which one(s).
   *  HEL-606: also `true` for an incremental webhook source that had dropped older rows (`olderRowsDropped`). */
  truncated: boolean;
  /** HEL-890: renamed from `availableRowCount` -- scoped to the PRIMARY source only. A secondary
   *  source's truncation is NOT reflected here; consult `truncatedReads`. */
  primaryAvailableRowCount?: number;
  truncationNotice?: string;
  /** HEL-890: per-source truncation detail, one entry per truncated read -- PRIMARY included
   *  when the primary itself was truncated (so a one-entry array is not necessarily a secondary).
   *  Always present, defaulted to `[]` when nothing was truncated -- never `undefined`, for the
   *  same reason `truncated` is never `undefined` (HEL-861). */
  truncatedReads: TruncatedRead[];
  /** HEL-1932: paged sources that stopped after page one without an error in THIS run, read from the
   *  persisted run record. `[]` = recorded, none stopped; ABSENT = not known (never "none"). */
  pagingStops?: PagingStop[];
  /** HEL-1069: the persisted run id, when the backend reports one. */
  runId?: string;
  /** HEL-1069: step id -> rows that step produced (disabled steps have no entry). Empty when the
   *  backend reported no per-step counts. */
  stepRowCounts: Record<string, number>;
  /** HEL-1069: `false` when `stepRowCounts` is empty, so an absent `warnings` is never mistaken
   *  for a healthy run; `true` otherwise. */
  stepCountsAvailable: boolean;
  /** HEL-1069: counted steps that produced 0 rows from a non-empty input. Present (possibly `[]`)
   *  only when `stepCountsAvailable`; prompts to check, not proof of a defect. */
  warnings?: RunWarning[];
}

/** Composed dashboard view: the list record plus its panels from the snapshot. */
export interface DashboardWithPanels extends DashboardResponse {
  panels: DashboardSnapshot["panels"];
}

/** Result of `upload_image`: the stored id, its served (Bearer-free) url, and
 *  the `helio://` markdown reference an agent drops into a markdown panel. */
export interface ImageUploadOutcome {
  id: string;
  url: string;
  markdownRef: string;
}

/** Composed pipeline view: summary plus its ordered steps. */
export interface PipelineWithSteps extends PipelineSummaryResponse {
  steps: PipelineStepResponse[];
}

/** Source preview, tagged with which endpoint produced it. */
export interface SourceObjects {
  sourceId: string;
  sourceName: string;
  sourceType: string;
  /** `"csv"` → headers+rows; `"rows"` → row objects. */
  previewKind: "csv" | "rows";
  preview: CsvPreview | RowsPreview;
}
