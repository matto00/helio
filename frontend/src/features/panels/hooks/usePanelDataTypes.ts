import type { RefObject } from "react";

import type { MappedPanelData } from "../types/panel";
import type { RequestErrorKind } from "../../../services/classifyRequestError";

export interface PanelDataResult {
  data: MappedPanelData | null;
  rawRows: string[][] | null;
  headers: string[] | null;
  isLoading: boolean;
  error: string | null;
  /** Classification of `error` — `null` when there is no error. */
  errorKind: RequestErrorKind | null;
  noData: boolean;
  /** HEL-946 Bug C(2): true when `noData` is caused by the bound Output's
   *  node never having been materialized by a successful pipeline run, as
   *  opposed to a node that ran and legitimately returned zero rows.
   *  Always `false` while `noData` is `false`. */
  neverMaterialized: boolean;
  /** HEL-451 design D4: whether MORE rows exist upstream than are currently
   *  loaded (`paginationEntry?.hasMore`) — branch-independent, unlike
   *  `usingPagination && paginationHasMore` (HEL-448's original predicate),
   *  which is derived from props a `rawRows`-only caller never receives.
   *  Both `rawRows` and any pagination props below are derived from this
   *  SAME `paginationEntry`, so this is true on either branch. See
   *  `PanelDetailModal.tsx`/`PanelCard.tsx`'s `rowsTruncated` wiring. */
  rowsTruncated: boolean;
  /** HEL-1351 design D2 — the loaded row RECORDS `rawRows` is derived from (typed values, `null`
   *  kept), for an aggregated chart Output to group client-side. `null` while nothing is loaded. */
  paginationRows?: Record<string, unknown>[] | null;
  /** HEL-1705 H — the window's column order (the Output's schema names, then other keys by code point); absent for a window
   *  with none (an older server or warm copy), which renders as before. */
  columns?: string[];
  /** Reset the fetch-deduplication key and trigger a fresh data fetch. A
   *  no-op while a fetch for the current key is already in flight (design.md
   *  D2) — guards the manual-refresh, poll, and SSE-fan-out callers uniformly
   *  since all three ultimately call this same closure. */
  refresh: () => void;
  /** HEL-1738: like `refresh`, but a call made while a request is in flight queues exactly ONE refresh,
   *  sent once that request settles (repeat calls coalesce), instead of being dropped. With nothing in
   *  flight it is `refresh`. `isRefreshing` stays true from the queueing until the queued request
   *  settles. Always supplied by `usePanelData`. Used only by the dashboard refresh round; poll, SSE and the per-panel control keep `refresh`. */
  queueRefresh: () => void;
  /** HEL-579 design.md D3: true while ANY fetch (first load or refresh) is
   *  pending for `paginationEntry`. Distinct from `isLoading`, which stays
   *  `false` once a panel has data — `isLoading` gates the full skeleton,
   *  this gates the Refresh control's spinner so a refresh of already-loaded
   *  data never re-triggers the skeleton. */
  isRefreshing: boolean;
}

/** Fetches rows for an output-kind panel's bound Output
 *  (`GET /api/outputs/:id/rows`). Non-output panels never fetch.
 *
 *  HEL-1190 design.md D3/D4 (task 5.3) — `controlFilterOps`, when passed, composes into every
 *  dispatch this hook makes and is folded into the fetch-DEDUPLICATION key itself, so a control
 *  change (not just an output-id change) is treated as needing a fresh fetch. Used directly by
 *  `PanelDetailModal` (which has no sibling `usePanelSortFilter` layering to piggyback on, unlike
 *  `PanelCardBody`'s desktop-grid/mobile-stack path — see that hook's own doc comment for why
 *  composition happens THERE instead for that path). Defaults to `[]` so every pre-existing call
 *  site (none of which passed a 2nd arg) keeps compiling and behaving identically.
 *
 *  HEL-1191 design.md D9a-i/D9a-ii — `crossFilterEq` is the dashboard cross-filter's server-side
 *  `eq` term, a SEPARATE parameter (never concatenated into `controlFilterOps`, C4) that joins the
 *  fetch key and every dispatch. When NEITHER explicit argument is given (the ops-less hosts
 *  `PanelCard`/`MobilePanelStack`, which own no Output), the mount dispatch and `refresh()` REPLAY
 *  the panel's own `paginationState.lastQuery` instead of dispatching an unfiltered read that
 *  would silently drop a server-applied filter/sort — see `replayableQuery` below for the rules. */
export interface UsePanelDataOptions {
  /** HEL-1392 design.md D2 — set by the host card's child (`usePanelSortFilter`) when it owns the
   *  mount's page-0 request (it has a persisted sort/filter default, a URL control op or a
   *  cross-filter term to apply). This hook then makes no mount request of its own. Only the
   *  ops-less hosts (`PanelCard`, the phone stack) pass it; `PanelDetailModal` never does. */
  mountOwnership?: RefObject<boolean>;
}
