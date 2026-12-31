// The paged-rows thunk and its cross-filter rejection code (split out of `panelThunks.ts`, which re-exports them).

import { createAsyncThunk } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import { noteRowsColumns } from "./columnWatch";
import { currentGeneration } from "./outputFreshness";
import { MAX_KEPT_ROWS, readRowsFromStart, type ReadRows, type RowsChunk } from "./panelRowsWindow";
import { getOutputMetaCached } from "./outputMetaCache";
import { fetchPublicPanelRows } from "../../dashboards/services/publicDashboardService";
import { panelReadScopeFor } from "./panelReadScope";
import { panelControlColumns } from "./panelControlColumns";
import { splitForPanelScope } from "./splitForPanelScope";

import { serverNowMs } from "../../dashboards/tabs/serverClock";

import {
  composeOutputRowsFilter,
  getOutputRows,
  type FilteredMetric,
  type OutputRowsFilter,
  type OutputRowsSort,
} from "../../pipelines/services/outputService";
import {
  classifyRequestError,
  type RequestErrorKind,
} from "../../../services/classifyRequestError";
import type { RootState } from "../../../store/store";
import { invalidateCapabilities, panelCapabilitiesKey } from "./filterCapabilitiesStore";
import type { CrossFilterEq } from "../types/panel";

/** HEL-1191 design.md D3a — rejection code for a cross-filter `eq` the server refused (HTTP 400,
 *  the eq/in cardinality cap grew past its limit). Callers ignore it (no toast, no error state):
 *  the capabilities store has already flipped the Output to client-fallback, which re-derives the
 *  panel's mode and refetches without the `eq`. */
export const CROSS_FILTER_EQ_REJECTED = "cross-filter-eq-rejected" as const;

// An output-kind panel reads rows from its bound Output
// (`GET /api/outputs/:id/rows`); pagination is sliced on the client.
//
// HEL-1027 design.md D1/D4 (task 4.3) — `sort`/`filter` are optional so every pre-existing
// dispatch (`usePanelData`'s own initial fetch) keeps compiling and behaving identically;
// `usePanelSortFilter` is the caller that passes them, on a (debounced) sort/filter change,
// always paired with `page: 0`. `PanelCardBody.tsx`'s "Load more" (page > 0) also carries them, so an
// appended page never silently reverts to the raw/unfiltered default. skeptic-final-1.md CR2 —
// this thunk does NOT itself sequence responses; staleness is discarded downstream in
// `panelsSlice.ts`'s `.fulfilled`/`.rejected` via `latestFetchRequestId`.
export const fetchPanelPage = createAsyncThunk<
  {
    panelId: string;
    page: number;
    rows: Record<string, unknown>[];
    hasMore: boolean;
    materialized: boolean;
    total: number;
    metric?: FilteredMetric | null;
    /** HEL-1705 H: the page's column order, and the Output's declared schema names (from its cached meta) the reducer merges
     *  pages with. */
    columns?: string[];
    schemaNames?: string[];
    /** HEL-1392 — `outputFreshness` generation at the moment this request started. */
    generation?: number;
    /** HEL-2258: the saved table the rows came from. */
    version?: string;
    /** HEL-2258: the saved table kept changing between the reads; the window is left as it is. */
    unchanged?: boolean;
  },
  {
    panelId: string;
    /** HEL-1780: the panel's own dashboard, which decides the read route (never the selected dashboard). */
    dashboardId: string;
    outputId: string;
    page: number;
    pageSize: number;
    sort?: OutputRowsSort;
    filter?: OutputRowsFilter;
    /** HEL-1191 design.md D9a-i — the dashboard cross-filter's `eq` term, folded into
     *  `filter.ops` HERE (the single compose point, via `composeOutputRowsFilter`) and never
     *  concatenated into a caller's control ops (C4). */
    crossFilterEq?: CrossFilterEq | null;
    /** HEL-2276 D10: a refresh (run, poll or button) may join the page's joint read; a person's own query never does. */
    refresh?: boolean;
    /** HEL-2258: where a later page starts: the number of rows already loaded. Default `page * pageSize`. */
    offset?: number;
    /** HEL-2258: a page-0 refresh that reads this many rows again (see `panelRowsWindow`). */
    rowCount?: number;
    /** HEL-2258: nobody asked for this request (a run, a poll): it shows no busy state. */
    background?: boolean;
  },
  {
    state: RootState;
    rejectValue: {
      message: string;
      kind: RequestErrorKind;
      code?: typeof CROSS_FILTER_EQ_REJECTED;
    };
    /** HEL-1575 D4 -- the server-time instant the request started. */
    pendingMeta: { capturedAt: number };
  }
>(
  "panels/fetchPanelPage",
  async (args, { rejectWithValue, getState }) => {
    const { panelId, dashboardId, outputId, page, pageSize, sort, filter, crossFilterEq, refresh } =
      args;
    const generation = currentGeneration(outputId);
    try {
      const offset = args.offset ?? page * pageSize;
      // HEL-1773/HEL-1780: a panel on a dashboard the caller does not own is read through the dashboard-scoped per-panel
      // route (admitted by the caller's grant), never `GET /api/outputs/:id/rows`. The decision is the panel's OWN
      // dashboard's (`panelReadScopeFor`, fail-closed, one rule for the hooks and this thunk). The route accepts a sort or
      // filter only on the panel's own control columns and rejects `quick`, so only that part of the intent is sent
      // (`splitForPanelScope`); the rest is applied in the browser over the loaded rows. A panel not in state sends
      // neither (still per-panel).
      const state = getState();
      const readScope = panelReadScopeFor(state, dashboardId, panelId);
      let read: ReadRows;
      if (readScope.kind === "panel") {
        const scopedPanel = state.panels.items.find((p) => p.id === panelId);
        const { server } = splitForPanelScope(
          { sort, filter, crossFilterEq },
          panelControlColumns(scopedPanel),
        );
        read = async (from, limit) => ({
          ...(await fetchPublicPanelRows(
            dashboardId,
            panelId,
            undefined,
            from,
            limit,
            server.sort,
            server.filter,
          )),
          // The per-panel route answers 200 with `items: []` for an Output that never ran; it carries no flag for it.
          materialized: true,
        });
      } else {
        const effectiveFilter = crossFilterEq
          ? composeOutputRowsFilter(filter, [
              ...(filter?.ops ?? []),
              { column: crossFilterEq.column, op: "eq", value: crossFilterEq.value },
            ])
          : filter;
        read = (from, limit) =>
          getOutputRows(
            outputId,
            from,
            limit,
            sort,
            effectiveFilter,
            ...(refresh === true ? [true] : []),
          );
      }
      const schemaNames = getOutputMetaCached(outputId)?.schema.map((f) => f.name);
      const window = state.panels.paginationState[panelId];
      // What the answer is: a later page to append, or (`from` 0) the whole window up to `end`.
      let from = offset;
      let end = offset + pageSize;
      let result: RowsChunk | null;
      if (page === 0) {
        end = args.rowCount ?? pageSize;
        result =
          args.rowCount === undefined
            ? await read(0, pageSize)
            : await readRowsFromStart(read, args.rowCount, schemaNames);
      } else {
        result = await read(offset, pageSize);
        // HEL-2258: a run saved the table since the loaded rows were read, so they are read again with the new page.
        const saved =
          window !== undefined &&
          (result.version !== window.rowsVersion || result.total !== window.total);
        if (saved && end <= MAX_KEPT_ROWS) {
          from = 0;
          result = await readRowsFromStart(read, end, schemaNames);
        }
      }
      if (result === null) {
        return {
          panelId,
          page,
          rows: [],
          hasMore: false,
          materialized: true,
          total: 0,
          unchanged: true,
        };
      }
      // HEL-2276 D12: changed columns re-read the metadata at once.
      if (page === 0 && readScope.kind !== "panel") {
        noteRowsColumns(panelId, outputId, result.columns, refresh === true);
      }
      return {
        panelId,
        page: from === 0 ? 0 : page,
        rows: result.items,
        hasMore: end < result.total,
        materialized: result.materialized,
        total: result.total,
        metric: result.metric,
        columns: result.columns,
        schemaNames,
        generation,
        version: result.version,
      };
    } catch (err: unknown) {
      // HEL-1191 design.md D3a — read the raw HTTP status BEFORE `classifyRequestError` (which
      // maps only 403/404 and drops 400). The trigger is the explicit `crossFilterEq` arg, never
      // an inference from `filter.ops`, so a same-column viewer-control `eq` that 400s is not
      // misread as a cardinality-cap rejection.
      if (crossFilterEq != null && isAxiosError(err) && err.response?.status === 400) {
        invalidateCapabilities(
          panelReadScopeFor(getState(), dashboardId, panelId).kind === "panel"
            ? panelCapabilitiesKey(dashboardId, panelId)
            : outputId,
        );
        return rejectWithValue({
          ...classifyRequestError(err, "Failed to load panel data."),
          code: CROSS_FILTER_EQ_REJECTED,
        });
      }
      return rejectWithValue(classifyRequestError(err, "Failed to load panel data."));
    }
  },
  { getPendingMeta: () => ({ capturedAt: serverNowMs() }) },
);
