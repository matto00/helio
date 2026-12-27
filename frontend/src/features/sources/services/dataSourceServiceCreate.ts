import type {
  BigQuerySourceConfigBody,
  DataSource,
  GcsSourceConfigBody,
  InferredField,
  S3SourceConfigBody,
  SnowflakeSourceConfigBody,
  SqlSourceConfig,
  StaticColumn,
} from "../types/dataSource";
import { httpClient } from "../../../services/httpClient";
import type { RestPaginationBody } from "../pagination/restPagination";
import { withSourceColumns } from "./createEnvelope";

interface CreateSourceResponse {
  source: DataSource;
  /** Present when the first read succeeded (HEL-2240). */
  inferredSchema?: InferredSchemaResponse;
  fetchError: string | null;
  /** HEL-861: set when the source holds more rows than a run reads; absent otherwise (never null). */
  rowCapNotice?: string;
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
  return withSourceColumns(response.data);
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
  return withSourceColumns(response.data);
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
  type: "sql" | "rest_api" | "bigquery" | "gcs" | "s3" | "snowflake",
  config:
    | SqlSourceConfig
    | RestApiConfigBody
    | BigQuerySourceConfigBody
    | GcsSourceConfigBody
    | S3SourceConfigBody
    | SnowflakeSourceConfigBody,
): Promise<TestConnectionResult> {
  const body = type === "rest_api" ? config : { type, config };
  const response = await httpClient.post<TestConnectionWireResponse>("/api/sources/test", body);
  return { ok: response.data.ok, error: response.data.error ?? null };
}
