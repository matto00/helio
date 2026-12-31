import type { RequestErrorKind } from "../../../services/classifyRequestError";
import type {
  FilteredMetric,
  OutputRowsFilter,
  OutputRowsSort,
} from "../../pipelines/services/outputService";

// HEL-572 — the reusable click→selection descriptor originated by
// chart-drilldown-inspect (design.md D1 / "SelectionDescriptor field
// semantics"), also consumed by HEL-588 (cross-filtering). `dimension` is
// the SOURCE COLUMN NAME the selection is keyed on (e.g. `"quarter"`),
// `value` is the clicked category/label itself (e.g. `"Q1"`), and `series`
// identifies the clicked measure/group (the y-column's name for a single
// series, or the clicked group's value when grouped).
export interface SelectionDescriptor {
  panelId: string;
  dimension: string;
  value: string;
  series: string;
}

/** HEL-1191 design.md D9a-i — the cross-filter `eq` term a page-0 request carried, kept SEPARATE
 *  from `filter.ops` (which holds only the viewer-control terms) so it can be reconciled against
 *  the live `state.panels.crossFilter` before a replay. */
export interface CrossFilterEq {
  column: string;
  value: string;
}

/** HEL-1191 design.md D9a-i — the most recent PAGE-0 request's query, recorded by
 *  `fetchPanelPage.pending` so ops-less hosts (`usePanelData`'s mount dispatch and `refresh()`)
 *  can replay it instead of silently dispatching an unfiltered read. `filter` excludes the
 *  cross-filter term (that is `crossFilterEq`). */
export interface PanelLastQuery {
  outputId: string;
  sort?: OutputRowsSort;
  filter?: OutputRowsFilter;
  crossFilterEq: CrossFilterEq | null;
}

export interface PanelPaginationState {
  currentPage: number;
  hasMore: boolean;
  isLoadingMore: boolean;
  rows: Record<string, unknown>[];
  /** HEL-946 Bug C(2): `false` means the bound Output's node has never had a
   *  successful pipeline run since the Output was added — distinct from a
   *  genuine empty result (`materialized: true`, `rows` still empty).
   *  Defaults to `true` before the first fetch resolves, so nothing flashes
   *  a "run the pipeline" prompt while loading. */
  materialized: boolean;
  /** HEL-1705 H: the window's column order (schema names, then other keys by code point), merged across pages. Absent for a
   *  window fetched from an older server or restored from an older warm copy: it then renders as before. */
  columns?: string[];
  /** HEL-1027 design.md D5/D7 — the server's row count for the CURRENT `sort`/`filter` (the
   *  Output's raw row count when no filter is active, the filtered count otherwise) — the same
   *  value `hasMore` is derived from. Distinct from `rows.length`, which is only how many rows
   *  have been PAGED IN so far; `total` is the true Output-wide count even before every page has
   *  been loaded. Defaults to `0` before the first fetch resolves. */
  total: number;
  /** HEL-1326 design.md D6 — the filtered full-set metric the LAST page-0 response carried, or
   *  `undefined` when it carried none (so a removed filter clears it). Never set by a load-more. */
  metric?: FilteredMetric | null;
  /** HEL-1191 design.md D9a-i — see `PanelLastQuery`. Absent until the first page-0 request. */
  lastQuery?: PanelLastQuery;
  /** HEL-1392 design.md D2 — whether the most recent page-0 request succeeded: `true` once it
   *  fulfilled, `false` once it failed, `undefined` while it is pending. A window is reusable by a
   *  remounting card only when this is `true`. A load-more (page > 0) leaves it unchanged. */
  lastFetchOk?: boolean;
  /** HEL-1392 design.md D1/D2 — the `outputFreshness` generation the window was fetched under. */
  generation?: number;
  /** HEL-1392 design.md D2 — the failure of the latest page-0 request, with that request's id so a
   *  card that waited on it can tell its failure from a later, unrelated one. */
  lastError?: PanelFetchError | null;
  /** HEL-1575 D4 -- the SERVER-time instant (epoch ms) at the start of the window's latest page-0
   *  request (`fetchPanelPage.pending`). A warm tab's window is invalidated only when its Output's
   *  `dataUpdatedAt` is later than this, so a run observed while the tab was active leaves it warm. */
  capturedAt?: number;
  /** HEL-2258: the saved table the rows came from (the rows read's `version`). */
  rowsVersion?: string;
  /** HEL-2258: while a request is under way, how many rows the window will hold once it is answered. */
  pendingRows?: number;
  /** HEL-2258: true while the request under way is one nobody asked for (a run, a poll): it shows no busy state. */
  background?: boolean;
  /** HEL-2258: `background`, over a window that was last read successfully: an empty table stays on screen too. */
  quiet?: boolean;
}

export interface PanelFetchError {
  requestId: string;
  message: string;
  kind: RequestErrorKind;
}
