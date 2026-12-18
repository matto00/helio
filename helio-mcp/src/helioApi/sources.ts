/**
 * `HelioApi` methods for data sources, dataset rows/schema and CSV/SQL source creation. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import { HelioApiError, LONG_REQUEST_TIMEOUT_SECONDS } from "../httpClient.js";
import { pathSegment } from "../pathSegment.js";
import type {
  CreateSourceResult,
  CsvPreview,
  DataSourceResponse,
  Paged,
  RowsPreview,
  RowListResponse,
  RowWriteResponse,
  RowResponse,
  DatasetSchemaResponse,
  DatasetSchemaUpdateResponse,
} from "../types.js";
import type { RawCreateSourceResponse, StaticColumn, SourceObjects } from "./types.js";
import { HelioApiPanels } from "./panels.js";

// HEL-1073: the API now returns "dataset" (renamed from "static"); "static" is kept here too
// since a not-yet-refreshed client or stored proposal may still carry it.
const CSV_LIKE_TYPES = new Set(["csv", "static", "dataset"]);

export class HelioApiSources extends HelioApiPanels {
  /** `tag` (HEL-366), when given, restricts results to the caller's resources whose `tag`
   *  exactly matches — an owner-scoped exact-match filter, not a search. */
  listDataSources(limit = 200, offset = 0, tag?: string): Promise<Paged<DataSourceResponse>> {
    return this.http.get<Paged<DataSourceResponse>>("/api/data-sources", { limit, offset, tag });
  }

  /** No `/data-sources/:id/sources` endpoint exists — surface the source's
   *  preview instead, choosing the CSV vs REST/SQL endpoint by source type. */
  async listSourceObjects(sourceId: string): Promise<SourceObjects> {
    pathSegment(sourceId, "sourceId"); // reject a bad id before the list call
    const page = await this.listDataSources();
    const source = page.items.find((s) => s.id === sourceId);
    if (!source) {
      throw new HelioApiError(
        404,
        `/api/data-sources/${pathSegment(sourceId, "sourceId")}`,
        `No data source with id ${sourceId} is visible to this token.`,
      );
    }
    if (CSV_LIKE_TYPES.has(source.type)) {
      const preview = await this.http.get<CsvPreview>(
        `/api/data-sources/${pathSegment(sourceId, "sourceId")}/preview`,
      );
      return {
        sourceId,
        sourceName: source.name,
        sourceType: source.type,
        previewKind: "csv",
        preview,
      };
    }
    const preview = await this.http.get<RowsPreview>(
      `/api/sources/${pathSegment(sourceId, "sourceId")}/preview`,
    );
    return {
      sourceId,
      sourceName: source.name,
      sourceType: source.type,
      previewKind: "rows",
      preview,
    };
  }

  // ── Write / composition (Phase 3) ────────────────────────────────────────

  /** Create a `dataset` data source (inline columns + rows). Returns the flat
   *  DataSourceResponse -- creates no pipeline and no Output; a pipeline over this source
   *  (create_pipeline, with an `outputs[]` entry) produces a panel-bindable Output. `tag`
   *  (HEL-366, optional) is a free-form grouping key -- see `teardown_resources`. Each
   *  column's `required`/`default` (HEL-1081) forward unchanged, using `"default" in c`
   *  (not `c.default !== undefined`) so an explicit `default: null` (a real declared null
   *  default) is distinguished from an absent `default` key (no default at all) -- both
   *  would otherwise collapse to the same `undefined` check. */
  createDataSource(input: {
    name: string;
    columns: StaticColumn[];
    rows: unknown[][];
    tag?: string;
  }): Promise<DataSourceResponse> {
    return this.http.post<DataSourceResponse>("/api/data-sources", {
      name: input.name,
      type: "dataset",
      columns: input.columns.map((c) => ({
        name: c.name,
        type: c.type,
        ...(c.required !== undefined ? { required: c.required } : {}),
        ...("default" in c ? { default: c.default } : {}),
      })),
      rows: input.rows,
      tag: input.tag,
    });
  }

  // ── Dataset rows/schema (HEL-1081) ──────────────────────────────────────
  //
  // Every method below is a thin pass-through to the already-shipped
  // `/api/data-sources/:id/{rows,rows/:rowId,schema}` surface -- see
  // `DataSourceRoutes.scala:89-193`. Rows are POSITIONAL arrays everywhere
  // (design.md Decision 2) -- never a keyed-object convenience shape.

  /** `POST /api/data-sources/:id/rows` -- append rows to a `dataset` source,
   *  validated against its declared schema. Returns only the newly appended
   *  rows (never the full set) plus the source's resulting `updatedAt`. */
  appendDatasetRows(dataSourceId: string, rows: unknown[][]): Promise<RowWriteResponse> {
    return this.http.post<RowWriteResponse>(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/rows`,
      { rows },
    );
  }

  /** `PUT /api/data-sources/:id/rows` -- replace ALL rows in a `dataset`
   *  source. Returns the full new row set plus the source's resulting
   *  `updatedAt`. */
  replaceDatasetRows(dataSourceId: string, rows: unknown[][]): Promise<RowWriteResponse> {
    return this.http.put<RowWriteResponse>(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/rows`,
      { rows },
    );
  }

  /** `GET /api/data-sources/:id/rows` -- paged row read, ordered by ascending
   *  `seq`. `cursor` (a row seq, NOT an opaque string token) is the previous
   *  page's `nextCursor`; omit for the first page. `nextCursor` is genuinely
   *  ABSENT on the last page, never `null`. */
  getDatasetRows(dataSourceId: string, cursor?: number, limit?: number): Promise<RowListResponse> {
    return this.http.get<RowListResponse>(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/rows`,
      {
        cursor,
        limit,
      },
    );
  }

  /** `GET /api/data-sources/:id/schema` -- the source's declared dataset
   *  schema (field name/type/required/default). */
  getDatasetSchema(dataSourceId: string): Promise<DatasetSchemaResponse> {
    return this.http.get<DatasetSchemaResponse>(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/schema`,
    );
  }

  /** `PATCH /api/data-sources/:id/schema` -- FULL-REPLACEMENT of the declared
   *  schema (design.md Decision applies verbatim: a field omitted from
   *  `fields` is dropped). `previousName` on a field expresses a rename;
   *  dropping a field that already has data requires `confirmDrop: true` or
   *  the backend answers `409` with the rejected fields named. */
  updateDatasetSchema(
    dataSourceId: string,
    fields: Array<{
      name: string;
      previousName?: string;
      type: string;
      required?: boolean;
      default?: unknown;
    }>,
    confirmDrop = false,
  ): Promise<DatasetSchemaUpdateResponse> {
    return this.http.patch<DatasetSchemaUpdateResponse>(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/schema`,
      { fields, confirmDrop },
    );
  }

  /** `PATCH /api/data-sources/:id/rows/:rowId` -- edit one row's full
   *  positional `data`, guarded by the row's current `updatedAt` (obtained
   *  from a prior read/write call, never auto-fetched). A stale `updatedAt`
   *  is a precondition conflict the backend returns verbatim -- never retry
   *  it silently, that would risk a lost-update bug. */
  updateDatasetRow(
    dataSourceId: string,
    rowId: string,
    updatedAt: string,
    data: unknown[],
  ): Promise<RowResponse> {
    return this.http.patch<RowResponse>(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/rows/${pathSegment(rowId, "rowId")}`,
      {
        updatedAt,
        data,
      },
    );
  }

  /** `DELETE /api/data-sources/:id/rows/:rowId` -- the `updatedAt`
   *  precondition is a QUERY parameter here (unlike the PATCH sibling above,
   *  which takes it in the body), matching the backend route exactly. */
  async deleteDatasetRow(
    dataSourceId: string,
    rowId: string,
    updatedAt: string,
  ): Promise<{ deleted: true; id: string }> {
    await this.http.delete(
      `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}/rows/${pathSegment(rowId, "rowId")}`,
      { updatedAt },
    );
    return { deleted: true, id: rowId };
  }

  /** Create a `csv` data source, from EITHER inline CSV text content (no
   *  filesystem access from the MCP process — the agent has content, not a
   *  path) OR an HTTPS `sourceUrl` the backend fetches and re-fetches on
   *  refresh/schedule (HEL-862). Mutual exclusion between the two is enforced
   *  by the caller (`registerWriteTools`'s tool handler) BEFORE this method
   *  is ever called — a single HTTP request is either multipart or JSON and
   *  can never carry both, so there is no state here in which both are
   *  present.
   *
   *  `content` posts `multipart/form-data` to the same route the UI's
   *  file-upload flow uses, byte-for-byte unchanged from before HEL-862.
   *  `sourceUrl` posts a JSON `{name, type: "csv", config: {url}, tag?}` body
   *  to the same `/api/data-sources` endpoint, hitting the backend's new
   *  `csv`-via-URL JSON branch (mirrors `createDataSource`'s JSON POST).
   *
   *  Returns the flat `DataSourceResponse` -- creates no pipeline and no Output; a pipeline
   *  over this source (create_pipeline, with an `outputs[]` entry) produces a panel-bindable
   *  Output. `tag` (HEL-366, optional) is a free-form grouping key -- see `teardown_resources`. */
  createCsvDataSource(input: {
    name: string;
    content?: string;
    sourceUrl?: string;
    tag?: string;
  }): Promise<DataSourceResponse> {
    if (input.sourceUrl !== undefined) {
      return this.http.post<DataSourceResponse>("/api/data-sources", {
        name: input.name,
        type: "csv",
        config: { url: input.sourceUrl },
        tag: input.tag,
      });
    }
    const form = new FormData();
    form.set("name", input.name);
    form.set("file", new Blob([input.content ?? ""], { type: "text/csv" }), `${input.name}.csv`);
    if (input.tag) form.set("tag", input.tag);
    return this.http.postMultipart<DataSourceResponse>("/api/data-sources", form, {
      minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS,
    });
  }

  /** Create a `sql` data source. Same create → initial-query → inferredSchema-or-fetchError
   *  contract as `createRestDataSource`. The backend rejects DDL/DML query keywords, more than one statement,
   *  write/session statements, INTO clauses and (mysql) executable comments, and
   *  redacts the password server-side — neither is re-implemented here. */
  async createSqlDataSource(input: {
    name: string;
    dialect: string;
    host: string;
    port: number;
    database: string;
    user: string;
    password: string;
    query: string;
    rowCap?: number;
    /** HEL-1864: `verify` (the default when absent) or the owner-only opt-out `insecure`. */
    tlsMode?: "verify" | "insecure";
  }): Promise<CreateSourceResult> {
    const raw = await this.http.post<RawCreateSourceResponse>("/api/sources", {
      name: input.name,
      type: "sql",
      config: {
        dialect: input.dialect,
        host: input.host,
        port: input.port,
        database: input.database,
        user: input.user,
        password: input.password,
        query: input.query,
        rowCap: input.rowCap,
        tlsMode: input.tlsMode,
      },
    });
    return {
      source: raw.source,
      inferredSchema: raw.inferredSchema ?? null,
      rowCapNotice: raw.rowCapNotice ?? null,
      pagingNotice: null,
      fetchError: raw.fetchError ?? null,
    };
  }

  /** HEL-527: create a `bigquery` data source. Same create → initial-read → inferredSchema-or-fetchError contract as
   *  `createSqlDataSource`. The service-account key travels once, in the request, and is stored encrypted server-side; no
   *  response carries it, and the backend refuses a malformed key or a non-SELECT query without echoing either. */
  async createBigQueryDataSource(input: {
    name: string;
    projectId: string;
    serviceAccountKey: string;
    dataset?: string;
    table?: string;
    query?: string;
    location?: string;
    rowCap?: number;
  }): Promise<CreateSourceResult> {
    const raw = await this.http.post<RawCreateSourceResponse>("/api/sources", {
      name: input.name,
      type: "bigquery",
      config: {
        projectId: input.projectId,
        serviceAccountKey: input.serviceAccountKey,
        dataset: input.dataset,
        table: input.table,
        query: input.query,
        location: input.location,
        rowCap: input.rowCap,
      },
    });
    return {
      source: raw.source,
      inferredSchema: raw.inferredSchema ?? null,
      rowCapNotice: raw.rowCapNotice ?? null,
      pagingNotice: null,
      fetchError: raw.fetchError ?? null,
    };
  }

  // ── Edit-in-place (HEL-328) ──────────────────────────────────────────────
  // Each PATCHes an existing, unmodified backend endpoint (no backend changes
  // in this ticket). Following `updateMetric`'s convention: the `patch`
  // argument on the two multi-field methods is the ALREADY-BUILT wire body —
  // `write.ts`'s body-builders (`updateSchemas.ts`) do the omit-vs-absent
  // encoding before calling these methods, so each method itself is a pure
  // pass-through, same as every other method on this class.

  /** `PATCH /api/data-sources/:id` (HEL-1907). A body with no `config` is the rename it always was and returns the data source; with
   *  `config` (a merge-patch of a REST/SQL source's settings, already validated by `buildUpdateDataSourceBody`) the backend answers the
   *  create envelope, normalized exactly like `createRestDataSource`'s (an absent `Option` becomes `null`). */
  updateDataSource(
    dataSourceId: string,
    body: { name: string; config?: undefined },
  ): Promise<DataSourceResponse>;
  updateDataSource(
    dataSourceId: string,
    body: { name?: string; config: Record<string, unknown> },
  ): Promise<CreateSourceResult>;
  updateDataSource(
    dataSourceId: string,
    body: { name?: string; config?: Record<string, unknown> },
  ): Promise<DataSourceResponse | CreateSourceResult>;
  async updateDataSource(
    dataSourceId: string,
    body: { name?: string; config?: Record<string, unknown> },
  ): Promise<DataSourceResponse | CreateSourceResult> {
    const path = `/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}`;
    if (body.config === undefined) return this.http.patch<DataSourceResponse>(path, body);
    const raw = await this.http.patch<RawCreateSourceResponse>(path, body);
    return {
      source: raw.source,
      inferredSchema: raw.inferredSchema ?? null,
      rowCapNotice: raw.rowCapNotice ?? null,
      pagingNotice: raw.inferredSchema?.pagingNotice ?? null,
      fetchError: raw.fetchError ?? null,
    };
  }

  /** `DELETE /api/data-sources/:id`. HEL-989: a 409 (nothing deleted) whenever ANY pipeline roots
   *  on the source; the body's `message` names the visible referencing pipelines, which the
   *  tool's `guarded` handler surfaces verbatim. Only an unreferenced source deletes. */
  async deleteDataSource(dataSourceId: string): Promise<{ deleted: true; id: string }> {
    await this.http.delete(`/api/data-sources/${pathSegment(dataSourceId, "dataSourceId")}`);
    return { deleted: true, id: dataSourceId };
  }
}
