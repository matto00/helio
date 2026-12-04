import { isAxiosError } from "axios";

import type { DatasetSchemaResponse, RowResponseRow } from "../types/dataSource";

// HEL-1080 design.md Decision 0a: a fixed page size for the row grid -- a UX/perf choice (a page
// stays single-viewport-scale), NOT a virtualization dodge (DatasetRowGrid's `variant="preview"`
// already structurally avoids virtualization regardless of page size, see task 5.8). Always
// passed explicitly on every `fetchDatasetRowsPage` call -- never the API's own default.
export const DATASET_GRID_PAGE_SIZE = 100;

/** One conflict record: the row id the user tried to edit/delete, and its current server-side
 *  value re-fetched on the 409 (design.md Decision 3). `deleted: true` means the row was absent
 *  from the re-fetched page (concurrently deleted by someone else) -- discard-only. */
export interface DatasetRowConflict {
  rowId: string;
  current: RowResponseRow | null;
  deleted: boolean;
  /** Which mutation produced this conflict -- drives the "delete anyway" vs. "retry" UI. */
  action: "edit" | "delete";
  /** skeptic-final-1.md CR4: which field the user's ORIGINAL edit touched, and what they typed --
   *  captured at the moment the 409 fired so Retry can reapply exactly that edit on top of the
   *  freshly re-fetched `current` row (design.md Decision 3: "re-applies only the user's edited
   *  cell(s)... never the user's full stale row"), rather than losing the user's intent entirely.
   *  Only ever set for `action: "edit"` conflicts -- a delete conflict has no edited value. */
  editedFieldIndex?: number;
  editedValue?: unknown;
}

export interface DatasetRowsSourceState {
  schema: DatasetSchemaResponse | null;
  schemaStatus: "idle" | "loading" | "succeeded" | "failed";
  rows: RowResponseRow[];
  total: number;
  /** The CURRENT page's own `nextCursor`, as returned by the last `fetchDatasetRowsPage` --
   *  `undefined` at the end of the row set. Lets "Next" push+fetch directly without a wasteful
   *  refetch of the page already on screen just to learn its `nextCursor` again. */
  nextCursor: number | undefined;
  /** Stack of seen cursors (design.md Decision 0a) -- index 0 is the first page's absent cursor
   *  (`undefined`), "Next" pushes `nextCursor`, "Prev" pops. `cursorStack.length` is the 1-based
   *  current page number. */
  cursorStack: (number | undefined)[];
  rowsStatus: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
  /** Keyed by rowId -- true while a patch/delete/append is in flight for that row (or "new" for
   *  an in-flight append not yet assigned a row id). */
  pending: Record<string, boolean>;
  conflicts: Record<string, DatasetRowConflict>;
}

export interface DatasetRowsState {
  bySource: Record<string, DatasetRowsSourceState>;
}

export function extractErrorMessage(err: unknown, fallback: string): string {
  if (isAxiosError(err)) {
    const data = err.response?.data as Record<string, unknown> | undefined;
    if (typeof data?.message === "string" && data.message) return data.message;
    if (typeof data?.error === "string" && data.error) return data.error;
  }
  if (err instanceof Error && err.message) return err.message;
  return fallback;
}
