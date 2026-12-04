import type {
  DataSource,
  DatasetSchemaResponse,
  DatasetSchemaUpdateResponse,
  RowListResponse,
  RowResponse,
  RowWriteResponse,
  UpdateDatasetSchemaRequest,
} from "../types/dataSource";
import { httpClient } from "../../../services/httpClient";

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
