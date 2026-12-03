import type { CrossFilterEq, PanelLastQuery, SelectionDescriptor } from "../types/panel";
import type { OutputRowsFilter, OutputRowsSort } from "../../pipelines/services/outputService";

/** design.md D9a-i — the query an ops-less host may replay from `paginationState.lastQuery`:
 *  (0) a refresh replays the whole query, a mount only the terms that outlive the component;
 *  (1) only when it was recorded for the panel's CURRENT Output (`paginationState` is keyed by
 *  panel and is not reset on a rebind); (2) its `crossFilterEq` only while it still equals the
 *  live `state.panels.crossFilter` (and this panel isn't the originating one) — a cross-filter
 *  cleared or changed while the panel was unmounted must never replay a stale `eq`. */
export function replayableQuery(
  lastQuery: PanelLastQuery | undefined,
  outputId: string,
  panelId: string,
  activeCrossFilter: SelectionDescriptor | null,
  full: boolean,
): {
  sort?: OutputRowsSort;
  filter?: OutputRowsFilter;
  crossFilterEq: CrossFilterEq | null;
} | null {
  if (!lastQuery || lastQuery.outputId !== outputId) return null;
  const eq = lastQuery.crossFilterEq;
  const stillActive =
    eq !== null &&
    activeCrossFilter !== null &&
    activeCrossFilter.panelId !== panelId &&
    activeCrossFilter.dimension === eq.column &&
    activeCrossFilter.value === eq.value;
  if (full) {
    return {
      sort: lastQuery.sort,
      filter: lastQuery.filter,
      crossFilterEq: stillActive ? eq : null,
    };
  }
  // A mount/remount: the table's own sort/column-filter live in `usePanelSortFilter`'s local state,
  // which does NOT survive a remount (it re-seeds from the Output's persisted defaults), so
  // replaying them would desync the rows from the remounted table's controls. Only the terms held
  // OUTSIDE component state (viewer-control ops in the URL, the Redux cross-filter) replay.
  const controlOps = lastQuery.filter?.ops;
  return {
    filter: controlOps && controlOps.length > 0 ? { ops: controlOps } : undefined,
    crossFilterEq: stillActive ? eq : null,
  };
}
