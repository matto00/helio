import type {
  DataSource,
  DataSourceKind,
  SourceReferenceSummary,
  SourceSample,
} from "../types/dataSource";
import type { PagedResult } from "../../../types/models";
import { httpClient } from "../../../services/httpClient";

// Re-export so existing call sites that imported `SqlSourceConfig` from this
// module (back when the type lived here) keep compiling unchanged.
export type { SqlSourceConfig } from "../types/dataSource";

export {
  createCsvSource,
  createCsvSourceFromUrl,
  createImageSourceUpload,
  createImageSourceUrl,
  createPdfSourceUpload,
  createPdfSourceUrl,
  createRestSource,
  createSqlSource,
  createStaticSource,
  createTextSourceUpload,
  createTextSourceUrl,
  inferFromCsv,
  inferFromJson,
  inferSqlSource,
  testConnection,
} from "./dataSourceServiceCreate";
export type { RestApiConfigBody, TestConnectionResult } from "./dataSourceServiceCreate";
export { createBigQuerySource, inferBigQuerySource } from "./dataSourceServiceBigQuery";
export { createGcsSource, inferGcsSource } from "./dataSourceServiceGcs";
export { createS3Source } from "./dataSourceServiceS3";
export { createTwitchSource } from "./dataSourceServiceTwitch";
export { createSnowflakeSource, inferSnowflakeSource } from "./dataSourceServiceSnowflake";
export {
  appendSourceRows,
  deleteSourceRow,
  fetchDatasetSchema,
  fetchFieldAggregate,
  fetchSourceRows,
  patchSourceRow,
  replaceSourceRows,
  updateDatasetSchema,
  updateSource,
} from "./dataSourceServiceRows";
export type { FieldAggregateResponse } from "./dataSourceServiceRows";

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

export async function deleteSource(sourceId: string): Promise<void> {
  await httpClient.delete(`/api/data-sources/${sourceId}`);
}

/** The kinds whose refresh route is under `/api/sources` (the others use `/api/data-sources`). */
const SOURCES_ROUTE_KINDS: ReadonlySet<DataSourceKind> = new Set<DataSourceKind>([
  "rest_api",
  "sql",
  "bigquery",
  "gcs",
  "s3",
  "twitch",
  "snowflake",
]);

export async function refreshSource(sourceId: string, kind: DataSourceKind): Promise<DataSource> {
  // eslint-disable-next-line no-restricted-syntax -- HEL-2117: passed to httpClient (axios applies the baseURL)
  const base = SOURCES_ROUTE_KINDS.has(kind) ? "/api/sources" : "/api/data-sources";
  const response = await httpClient.post<DataSource>(`${base}/${sourceId}/refresh`);
  return response.data;
}

export interface CsvPreviewResponse {
  headers: string[];
  rows: string[][];
}

export interface RestPreviewResponse {
  rows: Record<string, unknown>[];
  /** HEL-587: the file a `newest` Cloud Storage or S3 source's preview read, and when it was written. */
  newestObject?: { key: string; writtenAt: string };
}

export async function fetchCsvPreview(
  sourceId: string,
  limit?: number,
): Promise<CsvPreviewResponse> {
  /* eslint-disable no-restricted-syntax -- HEL-2117: passed to httpClient (axios applies the baseURL) */
  const url = limit
    ? `/api/data-sources/${sourceId}/preview?limit=${limit}`
    : `/api/data-sources/${sourceId}/preview`;
  /* eslint-enable no-restricted-syntax */
  const response = await httpClient.get<CsvPreviewResponse>(url);
  return response.data;
}

type RestPreviewWire = Omit<RestPreviewResponse, "rows"> & {
  rows: (Record<string, unknown> | null)[];
};

export async function fetchRestPreview(sourceId: string): Promise<RestPreviewResponse> {
  const response = await httpClient.get<RestPreviewWire>(`/api/sources/${sourceId}/preview`);
  // HEL-2329: a `null` item of the reply arrives as `null`; it is a row with no values.
  return { ...response.data, rows: response.data.rows.map((row) => row ?? {}) };
}

/** HEL-1628: the 1,000-row engine-loaded sample. Counts against the source-fetch limiter (30/min per user), so
 *  callers go through the sample store, which captures once and refreshes only on demand. */
export async function fetchSourceSample(
  sourceId: string,
  pipelineId?: string,
  load?: boolean,
): Promise<SourceSample> {
  // HEL-1648: `pipelineId` scopes the request to a pipeline that uses the source (an editor grantee's access).
  // HEL-2288: `load=true` is the user asking for a read of a source that bills for every read.
  const params = [
    ...(pipelineId ? [`pipelineId=${encodeURIComponent(pipelineId)}`] : []),
    ...(load ? ["load=true"] : []),
  ];
  const query = params.length > 0 ? `?${params.join("&")}` : "";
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
