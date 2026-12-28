/**
 * Data-source, inferred-schema, source-preview/creation, REST pagination input and dataset row/schema response shapes.
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

import type { PagingWarning } from "./pipelines.js";

/** DataSource is a discriminated union on `type` (csv/rest_api/sql/static). */
export interface InferredFieldResponse {
  name: string;
  displayName: string;
  dataType: string;
  nullable: boolean;
}

/** The CREATE/infer envelope only (`POST /api/data-sources`, `/api/sources`, `/infer`): `{fields, pagingNotice?}`
 *  (HEL-904, moved from the retired `DataTypeProtocol`). A LISTED source's `inferredSchema` is NOT this type: it is a
 *  plain `InferredFieldResponse[]` (see `DataSourceResponse.inferredSchema`; HEL-1940). */
export interface InferredSchemaResponse {
  fields: InferredFieldResponse[];
  /** HEL-1013: set on create/infer when an UNCONFIGURED REST response looks paged (a `Link: rel="next"`
   *  header or a paging body field), so the source may be limited to its first page. Non-blocking;
   *  omitted when absent. Never set for a source that configures `pagination`. */
  pagingNotice?: string;
  /** HEL-583, HEL-2284: set on infer of a Cloud Storage or S3 source (one object, prefix or glob) whose read
   *  left rows or objects out; omitted when absent. */
  readNotice?: string;
}

export interface DataSourceResponse {
  id: string;
  name: string;
  type: string;
  createdAt: string;
  updatedAt: string;
  config?: unknown;
  /** HEL-366: optional free-form grouping tag, set only at create time. Omitted on the wire
   *  when null (spray-json drops `Option = None`) — read as `tag ?? null`. */
  tag?: string | null;
  /** HEL-907 design.md Decision 6 / HEL-1940: the source's own inferred schema, exactly as
   *  `GET /api/data-sources` sends it: a plain array of fields (`DataSourceResponses.scala`
   *  `inferredSchema: Vector[InferredFieldResponse]`; `schemas/sources/data-source.schema.json`), `[]` when none
   *  was inferred. Never the create envelope's `{fields}` (`InferredSchemaResponse`). The type is required to match
   *  the contract; the context reader still defaults an absent value to `[]` defensively. */
  inferredSchema: InferredFieldResponse[];
  /** HEL-1901/HEL-1932: present on a REST source only while its last conclusive paged read stopped
   *  after page one without an error; its rows are then incomplete. Omitted otherwise. */
  pagingWarning?: PagingWarning;
}

export interface DataFieldResponse {
  name: string;
  displayName: string;
  dataType: string;
  nullable: boolean;
}

export interface ComputedFieldResponse {
  name: string;
  displayName: string;
  expression: string;
  dataType: string;
}

export interface DataTypeResponse {
  id: string;
  /** Omitted on the wire when null (spray-json drops `None`): a MISSING
   *  sourceId means a pipeline-output DataType (panel-bindable). Always read it
   *  as `sourceId ?? null`, never `=== null`. */
  sourceId?: string | null;
  name: string;
  fields: DataFieldResponse[];
  computedFields: ComputedFieldResponse[];
  version: number;
  createdAt: string;
  updatedAt: string;
  /** HEL-366: optional free-form grouping tag — for a source-companion DataType, mirrors its
   *  owning DataSource's tag; for a pipeline-output DataType, mirrors its producing Pipeline's
   *  tag. Omitted on the wire when null (spray-json drops `Option = None`) — read as
   *  `tag ?? null`. */
  tag?: string | null;
}

/** HEL-982 (closes the agent-path gap left open by HEL-844): a single query-param name may
 *  legitimately repeat (`?tag=a&tag=b`), which a plain `Record<string, string>` cannot express
 *  at all. `QueryParamsInput` is a union so BOTH encodings the backend dual-reads
 *  (`QueryParams`'s companion `RootJsonFormat`, HEL-844 design D2) stay reachable from every
 *  call site: the ordered `{name, value}[]` array form preserves duplicates and authored order
 *  exactly as written; the legacy `Record<string, string>` object form keeps working unchanged
 *  for existing callers (unique keys only, and decoded key-sorted by the backend's legacy
 *  branch -- no order is recoverable from an object, so none is asserted here either). Never
 *  normalize between the two encodings at any site that uses this type -- forward exactly what
 *  was authored (design.md D3). */
export interface QueryParamPair {
  name: string;
  value: string;
}
export type QueryParamsInput = QueryParamPair[] | Record<string, string>;

/** HEL-1013: how a REST source pages, mirroring the backend's `RestPagination` and `schemas/sources`'s
 *  `RestPagination` (one variant per style). `maxRequests` is 1..100, default 20. Forward exactly what was
 *  authored: the backend validates and rejects an unknown key inside this object. */
export type RestPaginationInput =
  | { style: "link"; maxRequests?: number }
  | { style: "next_url"; nextUrlPath: string; maxRequests?: number }
  | { style: "cursor"; cursorPath: string; cursorParam: string; maxRequests?: number }
  | {
      style: "page";
      pageParam?: string;
      startPage?: number;
      pageSizeParam?: string;
      pageSize?: number;
      maxRequests?: number;
    }
  | {
      style: "offset";
      limit: number;
      offsetParam?: string;
      limitParam?: string;
      maxRequests?: number;
    };

/** HEL-597: how a REST source copes with a rate-limited API, mirroring the backend's `RestRateLimit` and
 *  `schemas/sources`'s `RestRateLimit`. Every field is optional (absent means the backend defaults); the backend
 *  validates the bounds and rejects an unknown key inside this object. */
export interface RestRateLimitInput {
  /** Retries of a 429 (and of a 503 when `retryOn503`), 0..10, default 3; 0 disables retrying. */
  maxRetries?: number;
  /** Total seconds waited across one request's retries, 1..120, default 60. */
  maxWaitSeconds?: number;
  /** Also retry HTTP 503; default false. */
  retryOn503?: boolean;
  /** Minimum milliseconds between the starts of one read's requests (a client-side throttle), 0..60000, default 0. */
  minIntervalMs?: number;
}

/** CSV/static source preview (`GET /api/data-sources/:id/preview`). */
export interface CsvPreview {
  headers: string[];
  rows: string[][];
}

/** REST/SQL/object source preview (`GET /api/sources/:id/preview`). `newestObject` (HEL-587) is
 *  present only for a `gcs` or `s3` source with `refreshMode: "newest"`: the object read and when
 *  it was written. */
export interface RowsPreview {
  rows: unknown[];
  evaluationErrors?: string[];
  newestObject?: { key: string; writtenAt: string };
}

/** `POST /api/sources` response (REST/SQL create) — mirrors the backend's
 *  `CreateSourceResponse` (`DataSourceRequestModels.scala`). HEL-907 evaluator-final-1: this
 *  interface used to declare a `dataType` field the backend has not sent since HEL-904 (the
 *  real field is `inferredSchema: Option[InferredSchemaResponse]`, a SIBLING of `source`, not
 *  nested inside it) -- every create silently reported `dataType: null`, which callers could
 *  misread as "the initial fetch failed" when it was actually just a dead field that was
 *  ALWAYS null. On the wire, `inferredSchema`/`fetchError`/`rowCapNotice` are Scala `Option`s
 *  and are OMITTED entirely when `None` (spray-json drops `None` fields); the `helioApi.ts`
 *  wrappers normalize a missing field to `null` before returning this shape, so callers can
 *  always rely on each field being present (never `undefined`). HEL-2240: when `inferredSchema`
 *  is present the server sends `source.inferredSchema` as `[]`, so read the columns from
 *  `inferredSchema.fields`. */
export interface CreateSourceResult {
  source: DataSourceResponse;
  inferredSchema: InferredSchemaResponse | null;
  fetchError: string | null;
  /** HEL-861 design D6: a forward-looking advisory, populated when the connector's inference
   *  measured a true row total exceeding the run-time row cap -- that a future run over this
   *  source will be truncated. Not a report that creation itself applied a cap. `null` when the
   *  total is unknown (SQL) or under the cap. */
  rowCapNotice: string | null;
  /** HEL-1013: relayed from `inferredSchema.pagingNotice` -- `null` when the response did not look paged,
   *  the source configures `pagination`, or it is not a REST source. */
  pagingNotice: string | null;
}

// ── Dataset rows/schema (HEL-1081) — mirrors backend's
// `DataSourceRequestModels.scala` `RowResponseRow`/`RowListResponse`/`RowWriteResponse`/
// `RowResponse`/`DatasetFieldResponse`/`DatasetSchemaResponse`/`DatasetSchemaUpdateResponse`.
// Rows are POSITIONAL arrays (`data: unknown[]`), never keyed objects — see design.md
// Decision 2.

/** One row's identity/version metadata plus its full positional `data`. */
export interface RowResponseRow {
  id: string;
  seq: number;
  updatedAt: string;
  data: unknown[];
}

/** `GET /api/data-sources/:id/rows` response — `nextCursor` is a NUMBER (the
 *  backend's cursor is a row seq, not an opaque string token) and is genuinely
 *  ABSENT (never `null`) on the last page. */
export interface RowListResponse {
  rows: RowResponseRow[];
  nextCursor?: number;
  total: number;
}

/** One affected row from an append/replace write — deliberately omits `data`
 *  (unlike `RowResponseRow`), matching the backend's `RowWriteRowResponse`. */
export interface RowWriteRowResponse {
  id: string;
  seq: number;
  updatedAt: string;
}

/** `POST`/`PUT /api/data-sources/:id/rows` response. */
export interface RowWriteResponse {
  rows: RowWriteRowResponse[];
  updatedAt: string;
}

/** `PATCH /api/data-sources/:id/rows/:rowId` response — the edited row
 *  (including its full post-write `data`) plus the source-level `updatedAt`. */
export interface RowResponse {
  row: RowResponseRow;
  sourceUpdatedAt: string;
}

/** One declared dataset field, mirroring `DatasetFieldResponse`. `default` is
 *  OMITTED on the wire (never `null`) when the field has no declared default —
 *  forward it unchanged, an absent key and an explicit `null` are different. */
export interface DatasetFieldResponse {
  name: string;
  type: string;
  required: boolean;
  default?: unknown;
}

/** `GET /api/data-sources/:id/schema` response. */
export interface DatasetSchemaResponse {
  fields: DatasetFieldResponse[];
}

/** `PATCH /api/data-sources/:id/schema`'s `200` response — a full-replacement
 *  result, distinct from `DatasetSchemaResponse` (`GET`'s response). */
export interface DatasetSchemaUpdateResponse {
  fields: DatasetFieldResponse[];
  rowsMigrated: number;
}
