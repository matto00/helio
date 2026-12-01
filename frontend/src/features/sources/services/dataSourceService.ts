import type {
  DataSource,
  DataSourceKind,
  DatasetSchemaResponse,
  DatasetSchemaUpdateResponse,
  InferredField,
  RowListResponse,
  RowResponse,
  RowWriteResponse,
  SourceReferenceSummary,
  SourceSample,
  SqlSourceConfig,
  StaticColumn,
  UpdateDatasetSchemaRequest,
} from "../types/dataSource";
import type { PagedResult } from "../../../types/models";
import { httpClient } from "../../../services/httpClient";
import type { RestPaginationBody } from "../pagination/restPagination";

// Re-export so existing call sites that imported `SqlSourceConfig` from this
// module (back when the type lived here) keep compiling unchanged.
export type { SqlSourceConfig } from "../types/dataSource";

interface CreateSourceResponse {
  source: DataSource;
  fetchError: string | null;
}

// Wire shape for REST connector config in inference / create-source bodies.
// Backend `RestApiConfigPayload` allows `method` / `auth` / `headers` to be
// optional and adds a `jsonPath` extension used by the AddSourceModal flow.
//
// HEL-824 task 4.8: `url` relaxed to optional and `connectorId` added so this
// same shape can carry a saved-Connector connection-test payload
// (`{ connectorId }`, no `url`) — mirrors `RestApiConfigPayload`'s own
// dual-support shape server-side (design.md Decision 1: exactly one of
// `connectorId`/`url` is provided). `createRestSource`/`inferFromJson`
// callers are unaffected: they always pass `url`, never `connectorId`.
export interface RestApiConfigBody {
  url?: string;
  connectorId?: string;
  // HEL-827: the request path when `connectorId` is set — mutually exclusive
  // with `url` server-side (`SourceService.createRest`); `RestApiConfigPayload`
  // reads the path from `endpoint`, not `url`, on the `connectorId` branch.
  endpoint?: string;
  method?: string;
  headers?: Record<string, string>;
  // HEL-844: query parameters, sent as an ORDERED array of {name, value} pairs —
  // matches the backend's `QueryParams` wire encoding (com.helio.domain.model.QueryParams),
  // which preserves both a repeated key and the order of interleaved keys. Previously a
  // plain `Record<string, string>`, which silently collapsed a duplicate key before the
  // request ever left the browser; `useRestSourceForm`'s `KeyValueEntry[]` state already
  // models duplicates, so this stops collapsing at the wire boundary instead of introducing
  // new UI state. Headers stay `Record<string, string>` — repeated request headers are out
  // of scope for this ticket.
  queryParams?: Array<{ name: string; value: string }>;
  // HEL-826: the wire field is `rootSelector` (matching `RestApiConfigPayload.rootSelector`
  // server-side) — `jsonPath` was never a real field, only ever collected by the form and
  // silently dropped at the backend boundary.
  rootSelector?: string;
  // HEL-1899: paging, present only when the user chose a style (the form never sends a default block).
  pagination?: RestPaginationBody;
  body?: string;
  bodyContentType?: string;
  auth?: object;
  // HEL-827: template-parameter values (HEL-823 `{{name}}` substitution),
  // keyed by placeholder name, resolved only on the `connectorId` path.
  parameters?: Record<string, string>;
}

interface FieldOverride {
  name: string;
  displayName: string;
  dataType: string;
}

interface InferredSchemaResponse {
  fields: InferredField[];
}

/** The backend's CSV caps (`GET /api/data-sources/csv-limits`), the one source of truth for the
 *  client-side size pre-check. */
export interface CsvLimits {
  maxBytes: number;
  maxRows: number;
  maxCells: number;
}

export async function fetchCsvLimits(): Promise<CsvLimits> {
  const response = await httpClient.get<CsvLimits>("/api/data-sources/csv-limits");
  return response.data;
}

/** HEL-1258: the server-computed reference summary for every source the caller owns (only referenced
 *  sources are listed) -- the one truth behind "Used by" and the delete warnings. */
export async function fetchSourceReferences(): Promise<SourceReferenceSummary[]> {
  const response = await httpClient.get<{ items: SourceReferenceSummary[] }>(
    "/api/data-sources/references",
  );
  return response.data.items;
}

export async function fetchSources(): Promise<DataSource[]> {
  const response = await httpClient.get<PagedResult<DataSource>>("/api/data-sources");
  return response.data.items;
}

export async function createRestSource(
  name: string,
  config: RestApiConfigBody,
  fieldOverrides?: FieldOverride[],
): Promise<CreateSourceResponse> {
  const response = await httpClient.post<CreateSourceResponse>("/api/sources", {
    name,
    type: "rest_api",
    config,
    fieldOverrides,
  });
  return response.data;
}

export async function createCsvSource(
  name: string,
  file: File,
  fieldOverrides?: FieldOverride[],
): Promise<DataSource> {
  const formData = new FormData();
  formData.append("name", name);
  formData.append("file", file);
  if (fieldOverrides && fieldOverrides.length > 0) {
    formData.append("fields", JSON.stringify(fieldOverrides));
  }
  const response = await httpClient.post<DataSource>("/api/data-sources", formData, {
    headers: { "Content-Type": "multipart/form-data" },
  });
  return response.data;
}

/** URL path: the server fetches the CSV (https-only, SSRF-guarded, size-limited) and stores it
 *  exactly like an upload. */
export async function createCsvSourceFromUrl(name: string, url: string): Promise<DataSource> {
  const response = await httpClient.post<DataSource>("/api/data-sources", {
    name,
    type: "csv",
    config: { url },
  });
  return response.data;
}

export async function createStaticSource(
  name: string,
  columns: StaticColumn[],
  rows: unknown[][],
): Promise<DataSource> {
  const response = await httpClient.post<DataSource>("/api/data-sources", {
    name,
    type: "dataset",
    columns,
    rows,
  });
  return response.data;
}

// HEL-215: plain text / Markdown connector — file upload and URL-based
// ingestion, mirroring the CSV / REST create paths respectively.
export async function createTextSourceUpload(name: string, file: File): Promise<DataSource> {
  const formData = new FormData();
  formData.append("name", name);
  formData.append("type", "text");
  formData.append("file", file);
  const response = await httpClient.post<DataSource>("/api/data-sources", formData, {
    headers: { "Content-Type": "multipart/form-data" },
  });
  return response.data;
}

export async function createTextSourceUrl(name: string, url: string): Promise<DataSource> {
  const response = await httpClient.post<DataSource>("/api/data-sources", {
    name,
    type: "text",
    config: { url },
  });
  return response.data;
}

// HEL-214: PDF connector — file upload and URL-based ingestion, mirroring
// the text/Markdown create paths above.
export async function createPdfSourceUpload(name: string, file: File): Promise<DataSource> {
  const formData = new FormData();
  formData.append("name", name);
  formData.append("type", "pdf");
  formData.append("file", file);
  const response = await httpClient.post<DataSource>("/api/data-sources", formData, {
    headers: { "Content-Type": "multipart/form-data" },
  });
  return response.data;
}

export async function createPdfSourceUrl(name: string, url: string): Promise<DataSource> {
  const response = await httpClient.post<DataSource>("/api/data-sources", {
    name,
    type: "pdf",
    config: { url },
  });
  return response.data;
}

// HEL-216: image connector — file upload and URL-based ingestion, mirroring
// the text/Markdown create paths respectively.
export async function createImageSourceUpload(name: string, file: File): Promise<DataSource> {
  const formData = new FormData();
  formData.append("name", name);
  formData.append("type", "image");
  formData.append("file", file);
  const response = await httpClient.post<DataSource>("/api/data-sources", formData, {
    headers: { "Content-Type": "multipart/form-data" },
  });
  return response.data;
}

export async function createImageSourceUrl(name: string, url: string): Promise<DataSource> {
  const response = await httpClient.post<DataSource>("/api/data-sources", {
    name,
    type: "image",
    config: { url },
  });
  return response.data;
}

export async function deleteSource(sourceId: string): Promise<void> {
  await httpClient.delete(`/api/data-sources/${sourceId}`);
}

export async function refreshSource(sourceId: string, kind: DataSourceKind): Promise<DataSource> {
  const base = kind === "rest_api" || kind === "sql" ? "/api/sources" : "/api/data-sources";
  const response = await httpClient.post<DataSource>(`${base}/${sourceId}/refresh`);
  return response.data;
}

export async function inferFromJson(config: RestApiConfigBody): Promise<InferredField[]> {
  const response = await httpClient.post<InferredSchemaResponse>("/api/sources/infer", config);
  return response.data.fields;
}

export async function inferFromCsv(file: File): Promise<InferredField[]> {
  const formData = new FormData();
  formData.append("file", file);
  const response = await httpClient.post<InferredSchemaResponse>(
    "/api/data-sources/infer",
    formData,
    {
      headers: { "Content-Type": "multipart/form-data" },
    },
  );
  return response.data.fields;
}

export async function inferSqlSource(config: SqlSourceConfig): Promise<InferredField[]> {
  const response = await httpClient.post<InferredSchemaResponse>("/api/sources/infer", {
    type: "sql",
    config,
  });
  return response.data.fields;
}

export async function createSqlSource(
  name: string,
  config: SqlSourceConfig,
): Promise<CreateSourceResponse> {
  const response = await httpClient.post<CreateSourceResponse>("/api/sources", {
    name,
    type: "sql",
    config,
  });
  return response.data;
}

export interface TestConnectionResult {
  ok: boolean;
  error: string | null;
}

// Wire response for POST /api/sources/test — spray-json omits `error` from the
// body entirely (not `null`) when the backend's `Option[String]` is `None`, so
// `error` must be read as possibly-absent here rather than assumed present.
interface TestConnectionWireResponse {
  ok: boolean;
  error?: string;
}

/** HEL-480: cheap pre-flight connectivity check, backed by `POST /api/sources/test`. Mirrors
 *  `inferSqlSource`/`inferFromJson`'s existing, deliberately asymmetric request-body shapes: the
 *  SQL config is nested under `{ type: "sql", config }`; the REST config is posted flat, as the
 *  request body itself, with no wrapper and no `type` field (the route falls back to `rest_api`
 *  for an absent/unrecognized `type`). Normalizes the response's possibly-absent `error` key to
 *  `null` so callers never have to distinguish "key omitted" from "key null". */
export async function testConnection(
  type: "sql" | "rest_api",
  config: SqlSourceConfig | RestApiConfigBody,
): Promise<TestConnectionResult> {
  const body = type === "sql" ? { type: "sql", config } : config;
  const response = await httpClient.post<TestConnectionWireResponse>("/api/sources/test", body);
  return { ok: response.data.ok, error: response.data.error ?? null };
}

export interface CsvPreviewResponse {
  headers: string[];
  rows: string[][];
}

export interface RestPreviewResponse {
  rows: Record<string, unknown>[];
}

export async function fetchCsvPreview(
  sourceId: string,
  limit?: number,
): Promise<CsvPreviewResponse> {
  const url = limit
    ? `/api/data-sources/${sourceId}/preview?limit=${limit}`
    : `/api/data-sources/${sourceId}/preview`;
  const response = await httpClient.get<CsvPreviewResponse>(url);
  return response.data;
}

export async function fetchRestPreview(sourceId: string): Promise<RestPreviewResponse> {
  const response = await httpClient.get<RestPreviewResponse>(`/api/sources/${sourceId}/preview`);
  return response.data;
}

/** HEL-1628: the 1,000-row engine-loaded sample. Counts against the source-fetch limiter (30/min per user), so
 *  callers go through the sample store, which captures once and refreshes only on demand. */
export async function fetchSourceSample(
  sourceId: string,
  pipelineId?: string,
): Promise<SourceSample> {
  // HEL-1648: `pipelineId` scopes the request to a pipeline that uses the source (an editor grantee's access).
  const query = pipelineId ? `?pipelineId=${encodeURIComponent(pipelineId)}` : "";
  const response = await httpClient.get<SourceSample>(
    `/api/data-sources/${sourceId}/sample${query}`,
  );
  const body = response.data as Partial<SourceSample> | undefined;
  // The label and the evaluator both index `rows` and format `capturedAt`; refuse a body that is not a sample
  // (a proxy error page, a stale server) here rather than crash a render later.
  if (!body || !Array.isArray(body.rows) || typeof body.capturedAt !== "string") {
    throw new Error("Unexpected sample response.");
  }
  return response.data;
}

export async function updateSource(sourceId: string, name: string): Promise<DataSource> {
  const response = await httpClient.patch<DataSource>(`/api/data-sources/${sourceId}`, { name });
  return response.data;
}

// HEL-1077: append/replace a `dataset`-kind source's rows. No UI consumer yet (HEL-1080 is
// downstream) -- these exist so the wire contract is typed end-to-end in this change.

/** Appends `rows` to a dataset source's existing rows. `rows` must be non-empty -- the backend
 *  rejects an empty array with 400 (an append that appends nothing is not a meaningful request). */
export async function appendSourceRows(
  sourceId: string,
  rows: unknown[][],
): Promise<RowWriteResponse> {
  const response = await httpClient.post<RowWriteResponse>(`/api/data-sources/${sourceId}/rows`, {
    rows,
  });
  return response.data;
}

/** Atomically replaces a dataset source's full row set with `rows`. An empty array is valid and
 *  clears the source to zero rows. */
export async function replaceSourceRows(
  sourceId: string,
  rows: unknown[][],
): Promise<RowWriteResponse> {
  const response = await httpClient.put<RowWriteResponse>(`/api/data-sources/${sourceId}/rows`, {
    rows,
  });
  return response.data;
}

// HEL-1121: GET /api/data-sources/:id/rows -- paged row listing with identity (id/seq/updatedAt),
// for HEL-1080's grid to drive HEL-1078's PATCH/DELETE precondition header. No UI consumer yet.

/** Fetches one page of a dataset source's rows, ordered by ascending `seq`. `cursor`/`limit` are
 *  omitted entirely from the request when not provided -- the backend applies its own defaults
 *  (design.md D2/D3). */
export async function fetchSourceRows(
  sourceId: string,
  options?: { cursor?: number; limit?: number },
): Promise<RowListResponse> {
  const response = await httpClient.get<RowListResponse>(`/api/data-sources/${sourceId}/rows`, {
    params: {
      cursor: options?.cursor,
      limit: options?.limit,
    },
  });
  return response.data;
}

// HEL-1078: per-row edit/delete, guarded by an `updatedAt` precondition (design.md D2/D3). No
// UI consumer yet -- for HEL-1080's grid to consume once it also gets a row-read path (see
// proposal.md's Non-goals).

/** Replaces one row's full data, rejecting with a `409`-shaped `AxiosError` if `updatedAt` does
 *  not match the row's current stored value (design.md D2: `data` is the row's complete new
 *  value, not a partial/sparse update). */
export async function patchSourceRow(
  sourceId: string,
  rowId: string,
  updatedAt: string,
  data: unknown[],
): Promise<RowResponse> {
  const response = await httpClient.patch<RowResponse>(
    `/api/data-sources/${sourceId}/rows/${rowId}`,
    { updatedAt, data },
  );
  return response.data;
}

/** Deletes one row, rejecting with a `409`-shaped `AxiosError` if `updatedAt` does not match the
 *  row's current stored value. The precondition is a query parameter, not a body (design.md D3). */
export async function deleteSourceRow(
  sourceId: string,
  rowId: string,
  updatedAt: string,
): Promise<void> {
  await httpClient.delete(`/api/data-sources/${sourceId}/rows/${rowId}`, {
    params: { updatedAt },
  });
}

// HEL-1122: GET /api/data-sources/:id/schema -- the declared field list HEL-1080's grid uses to
// render typed columns/editors.

/** Fetches a dataset source's declared field schema (name/type/required/default). Rejects with a
 *  `400`-shaped `AxiosError` naming the actual kind if the source is not `dataset`-kind. */
export async function fetchDatasetSchema(sourceId: string): Promise<DatasetSchemaResponse> {
  const response = await httpClient.get<DatasetSchemaResponse>(
    `/api/data-sources/${sourceId}/schema`,
  );
  return response.data;
}

// HEL-1124: PATCH /api/data-sources/:id/schema -- full-replacement declared-schema write.
// Resolves with the new declaration + rowsMigrated on success; rejects with an `AxiosError`
// carrying a `400` (structural) or `409` (`SchemaUpdateConflictResponse`) body on failure --
// callers inspect `error.response.data` to render HEL-1079's block/warn/migrate UI.
export async function updateDatasetSchema(
  sourceId: string,
  request: UpdateDatasetSchemaRequest,
): Promise<DatasetSchemaUpdateResponse> {
  const response = await httpClient.patch<DatasetSchemaUpdateResponse>(
    `/api/data-sources/${sourceId}/schema`,
    request,
  );
  return response.data;
}

// HEL-1095 design.md D2: GET /api/data-sources/:id/rows/aggregate -- a dataset-kind source's
// server-computed sum for one declared numeric field, computed fresh on every request. Only
// `op=sum` is supported today (design.md D1/D2); the compact counter's reconciliation path
// (FormPanelView.tsx) is the only caller so far.
export interface FieldAggregateResponse {
  field: string;
  op: string;
  value: number;
}

export async function fetchFieldAggregate(
  sourceId: string,
  field: string,
): Promise<FieldAggregateResponse> {
  const response = await httpClient.get<FieldAggregateResponse>(
    `/api/data-sources/${sourceId}/rows/aggregate`,
    { params: { field, op: "sum" } },
  );
  return response.data;
}
