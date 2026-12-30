// HEL-1907: wire types of the source config edit (`PATCH /api/data-sources/:id` with `config`). Contracts:
// schemas/sources/patch-data-source-request.schema.json and schemas/sources/create-source-response.schema.json.
// Kept apart from `dataSource.ts`, which is already over its size budget.

import type { DataSource, InferredField } from "./dataSource";
import type { RestPaginationBody } from "../pagination/restPagination";

/** A merge-patch over the stored config: an absent key keeps its stored value, an explicit `null` clears an optional one. Only the keys
 *  the user changed are present. REST keys: endpoint, method, queryParams, headers, body, bodyContentType, rootSelector, parameters,
 *  pagination, rateLimit, rowCap, maxResponseBytes. SQL keys: query, rowCap, tlsMode (HEL-1864). BigQuery: query or table, rowCap;
 *  Snowflake: query, database, schema, rowCap (HEL-2321). */
export type SourceConfigPatch = Record<string, unknown>;

/** The wire `rateLimit` object: only the sub-fields the user filled. */
export interface RestRateLimitBody {
  maxRetries?: number;
  maxWaitSeconds?: number;
  retryOn503?: boolean;
  minIntervalMs?: number;
}

/** The stored REST config as a source read returns it (the narrower `RestApiSourceConfig` predates the paging and limit keys). */
export interface RestConfigRead {
  connectorId?: string;
  endpoint?: string;
  method?: string;
  queryParams?: Array<{ name: string; value: string }> | Record<string, string>;
  headers?: Record<string, string>;
  body?: string;
  bodyContentType?: string;
  rootSelector?: string;
  parameters?: Record<string, string>;
  pagination?: RestPaginationBody;
  rateLimit?: RestRateLimitBody;
  rowCap?: number;
  maxResponseBytes?: number;
}

/** The create response envelope, also the answer to a `config` patch. `inferredSchema` is present only when the source was re-read;
 *  `fetchError` when that read failed (the edit is saved and the previous schema kept). */
export interface EditSourceResult {
  source: DataSource;
  inferredSchema?: { fields: InferredField[]; pagingNotice?: string };
  fetchError?: string;
  rowCapNotice?: string;
}
