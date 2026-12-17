import {
  useEffect,
  useRef,
  type Dispatch,
  type MutableRefObject,
  type SetStateAction,
} from "react";

import type { ColumnDef } from "../../../../shared/ui/index";
import type { SortState } from "../../../../shared/ui/useSortedRows";
import type { TableColumnFilters } from "../../../pipelines/ui/outputEditor/outputConfigTypes";
import { normalizeColumnFiltersForWrite } from "./tableFilterPredicate";
import { UNSORTED_SENTINEL, leadingPinnedCount } from "./tableRendererModel";
import type { TableRendererProps } from "./tableRendererProps";
import type { SavedConfigTracker } from "./useSavedConfigTracker";

/** A timer and the write it will send, for one field. */
interface Pending<T> {
  timer: MutableRefObject<ReturnType<typeof setTimeout> | null>;
  value: MutableRefObject<T>;
}

export interface AdoptParams extends Pick<
  TableRendererProps,
  | "columnSort"
  | "columnFilters"
  | "pinnedColumns"
  | "refreshSeq"
  | "onSortChange"
  | "onFilterChange"
> {
  tracker: SavedConfigTracker;
  columns: ColumnDef[];
  sortState: SortState<string>;
  filters: TableColumnFilters;
  setSort: (next: SortState<string>) => void;
  setFilters: Dispatch<SetStateAction<TableColumnFilters>>;
  setPinnedCount: (count: number) => void;
  pinnedCountRef: MutableRefObject<number>;
  lastPersistedPinnedKeyRef: MutableRefObject<string>;
  sortPending: Pending<SortState<string> | null>;
  filterPending: Pending<TableColumnFilters | null | undefined>;
  pinPending: Pending<string[] | null>;
}

export const sortKey = (s: SortState<string> | null | undefined) => JSON.stringify(s ?? null);
export const filterKey = (f: TableColumnFilters | null | undefined) =>
  JSON.stringify(normalizeColumnFiltersForWrite(f ?? {}) ?? null);
export const pinsKey = (p: string[] | null | undefined) => JSON.stringify(p ?? []);

function drop<T>(pending: Pending<T>, none: T) {
  if (pending.timer.current) clearTimeout(pending.timer.current);
  pending.timer.current = null;
  pending.value.current = none;
}

/** HEL-2043 (evaluation-8 CR1/CR2, cycle 9): a saved sort, filter or pin set that arrives with an apply's or an Undo's re-read of the
 *  Output (`refreshSeq` changed) is adopted PER FIELD, and an adoption never writes.
 *   - the saved value equals what the table knows the server holds, or an own write still in flight: nothing happens (typed
 *     filter, own sort, scroll, page, widths and selection stay; a write pending for it stays);
 *   - otherwise it is an applied change: if it differs from what the reader sees, the applied value wins: the pending write for
 *     THAT field is dropped (so neither the debounce nor the unmount flush can put the old value back), the table takes the value
 *     and tells the parent (rows are requested with it). A pending write for ANOTHER field is kept.
 *  Not keyed on the saved value: a refresh can bring back the value the table was mounted with after the reader saved another. */
export function useAdoptRefreshedConfig(p: AdoptParams): void {
  const seen = useRef(p.refreshSeq ?? 0);
  useEffect(() => {
    const seq = p.refreshSeq ?? 0;
    if (seq === seen.current) return;
    seen.current = seq;
    const { tracker } = p;

    const sKey = sortKey(p.columnSort);
    if (!tracker.isUnchanged("sort", sKey)) {
      tracker.adopted("sort", sKey);
      const local = p.sortState.key === UNSORTED_SENTINEL ? null : p.sortState;
      if (sortKey(local) !== sKey) {
        drop(p.sortPending, null);
        p.setSort(p.columnSort ?? { key: UNSORTED_SENTINEL, direction: "asc" });
        p.onSortChange?.(p.columnSort?.key ?? UNSORTED_SENTINEL, p.columnSort?.direction ?? null);
      }
    }

    const fKey = filterKey(p.columnFilters);
    if (!tracker.isUnchanged("filters", fKey)) {
      tracker.adopted("filters", fKey);
      if (filterKey(p.filters) !== fKey) {
        drop(p.filterPending, undefined);
        p.setFilters(p.columnFilters ?? {});
        p.onFilterChange?.(p.columnFilters ?? {});
      }
    }

    const pKey = pinsKey(p.pinnedColumns);
    if (!tracker.isUnchanged("pins", pKey)) {
      tracker.adopted("pins", pKey);
      const count = leadingPinnedCount(p.columns, p.pinnedColumns ?? []);
      if (count !== p.pinnedCountRef.current) {
        drop(p.pinPending, null);
        p.pinnedCountRef.current = count;
        p.setPinnedCount(count);
      }
    }
    // What the server holds is what the reorder effect compares with: no write for it.
    p.lastPersistedPinnedKeyRef.current = p.columns
      .slice(0, p.pinnedCountRef.current)
      .map((c) => c.key)
      .join("|");
    // Runs once per refresh delivery; every other value is this render's.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [p.refreshSeq]);
}
