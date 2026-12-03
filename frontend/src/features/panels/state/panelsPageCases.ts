import type { ActionReducerMapBuilder } from "@reduxjs/toolkit";

import { mergeColumns } from "./columnOrder";
import { CROSS_FILTER_EQ_REJECTED, fetchPanelPage } from "./panelThunks";
import type { PanelsState } from "./panelsSliceState";

/** The `fetchPanelPage` `extraReducers` cases (the last `addCase` group of `panelsSlice`). */
export function addPanelPageCases(builder: ActionReducerMapBuilder<PanelsState>): void {
  builder
    .addCase(fetchPanelPage.pending, (state, action) => {
      const { panelId, outputId, page, sort, filter, crossFilterEq } = action.meta.arg;
      // HEL-1027 skeptic-final-1.md CR2 — records this dispatch as the latest for this panel,
      // UNCONDITIONALLY (never gated on the previous latest) -- a `.pending` is always the
      // newest thing dispatched at the moment it fires, by construction (dispatch order IS
      // registration order here; see the field's own doc comment).
      state.latestFetchRequestId[panelId] = action.meta.requestId;
      const existing = state.paginationState[panelId];
      // Keeps the PREVIOUSLY loaded rows/page visible (isLoadingMore: true is the existing
      // "refreshing" signal `usePanelData.isRefreshing` already exposes) rather than emptying
      // them -- for a sort/filter-driven page-0 refetch (`usePanelSortFilter`, no
      // `resetPanelPagination` call anymore -- see that hook's own doc comment) this is what
      // keeps `TableRenderer` (and the filter textbox itself) mounted through the request
      // instead of `usePanelData`'s `isLoading` flipping back to true and swapping in the full
      // skeleton mid-keystroke (skeptic-final-1.md Defect 1).
      state.paginationState[panelId] = {
        currentPage: existing?.currentPage ?? 0,
        hasMore: existing?.hasMore ?? true,
        isLoadingMore: true,
        rows: existing?.rows ?? [],
        materialized: existing?.materialized ?? true,
        columns: existing?.columns,
        total: existing?.total ?? 0,
        metric: existing?.metric,
        // HEL-1191 design.md D9a-i — ONLY a page-0 request (re)writes `lastQuery`; a load-more
        // (page > 0) carries the existing one forward so a replay always describes the window's
        // own query, never an appended page's.
        lastQuery:
          page === 0
            ? { outputId, sort, filter, crossFilterEq: crossFilterEq ?? null }
            : existing?.lastQuery,
        // HEL-1392 design.md D2 — a pending page-0 request is not reusable; a load-more leaves
        // the window's own bookkeeping alone.
        lastFetchOk: page === 0 ? undefined : existing?.lastFetchOk,
        generation: existing?.generation,
        lastError: page === 0 ? null : existing?.lastError,
        capturedAt: page === 0 ? action.meta.capturedAt : existing?.capturedAt,
      };
    })
    .addCase(fetchPanelPage.fulfilled, (state, action) => {
      const {
        panelId,
        page,
        rows,
        hasMore,
        materialized,
        total,
        metric,
        generation,
        columns,
        schemaNames,
      } = action.payload;
      // HEL-1027 skeptic-final-1.md CR2 (Defect 2) — a response whose OWN dispatch is no
      // longer the latest one recorded for this panel is STALE (a newer request has already
      // superseded it, regardless of which one's promise happens to settle first) and must
      // never be allowed to overwrite the newer request's eventual result. Concretely: React
      // StrictMode's mount-effect double-invoke of `usePanelData`'s own unfiltered fetch can
      // resolve AFTER a `usePanelSortFilter`-driven filtered refetch that was dispatched LATER
      // -- without this guard, the stale unfiltered response would silently win, settling the
      // displayed `total`/`hasMore` on the wrong (raw, unfiltered) values while the rows
      // visibly shown remain correctly filtered via `TableRenderer`'s own client-side masking
      // (D7) -- live-reproduced and screenshotted in skeptic-final-1.md.
      if (state.latestFetchRequestId[panelId] !== action.meta.requestId) return;
      const existing = state.paginationState[panelId];
      // Append rows on page > 0 (load more), replace on page 0 (initial/reset)
      const updatedRows = page > 0 && existing ? [...existing.rows, ...rows] : rows;
      state.paginationState[panelId] = {
        currentPage: page,
        hasMore,
        isLoadingMore: false,
        rows: updatedRows,
        materialized,
        columns: page > 0 ? mergeColumns(existing?.columns, columns, schemaNames) : columns,
        total,
        // HEL-1326 design.md D6 — only a page-0 response (re)writes the filtered metric, and one
        // WITHOUT it clears it (no stale value after a filter is removed); a load-more keeps it.
        metric: page === 0 ? metric : existing?.metric,
        lastQuery: existing?.lastQuery,
        lastFetchOk: page === 0 ? true : existing?.lastFetchOk,
        generation: page === 0 ? generation : existing?.generation,
        lastError: page === 0 ? null : existing?.lastError,
        capturedAt: existing?.capturedAt,
      };
    })
    .addCase(fetchPanelPage.rejected, (state, action) => {
      const { panelId, page } = action.meta.arg;
      // Same staleness guard as `.fulfilled` above -- a superseded request's FAILURE must not
      // clear `isLoadingMore` out from under the newer request that's still legitimately in
      // flight.
      if (state.latestFetchRequestId[panelId] !== action.meta.requestId) return;
      const existing = state.paginationState[panelId];
      if (existing) {
        // HEL-1392 design.md D2 — a failed page-0 request is never reusable. Its failure is kept
        // (with the request id) for a card that waited on it, except a cross-filter `eq`
        // rejection, which self-heals through its own path and is never an error state.
        const failedPage0 = (page ?? 0) === 0;
        const selfHealing = action.payload?.code === CROSS_FILTER_EQ_REJECTED;
        state.paginationState[panelId] = {
          ...existing,
          isLoadingMore: false,
          lastFetchOk: failedPage0 ? false : existing.lastFetchOk,
          lastError:
            failedPage0 && !selfHealing
              ? {
                  requestId: action.meta.requestId,
                  message: action.payload?.message ?? "Failed to load data.",
                  kind: action.payload?.kind ?? "error",
                }
              : existing.lastError,
        };
      }
    });
}
