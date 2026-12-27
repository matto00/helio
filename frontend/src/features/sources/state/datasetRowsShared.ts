import { isAxiosError } from "axios";

import type { RequestErrorKind } from "../../../services/classifyRequestError";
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

/** HEL-2286: why a dataset's rows or schema could not be loaded. */
export interface DatasetLoadError {
  kind: RequestErrorKind;
  /** The server's message, for a 4xx answer only. */
  reason: string | null;
  /** Which request failed, and so what Retry repeats. */
  during: "load" | "next" | "prev" | "after-add" | "after-conflict";
  /** `after-conflict` only: the row whose current value could not be read. */
  rowId?: string;
}

/** What the text is about. `schema-blocking-rows`: the grid holds no schema, so it can show no rows. */
export type DatasetLoadSubject = "rows" | "schema" | "schema-blocking-rows";

const LOAD_TEXT: Record<DatasetLoadSubject, string> = {
  rows: "Failed to load this dataset's rows.",
  schema: "Failed to load this dataset's schema.",
  "schema-blocking-rows": "Failed to load this dataset's schema, so its rows can't be shown.",
};

const ADDED_FACT = "The row was added.";
const CONFLICT_FACT = "This row changed since you loaded it, so your change wasn't applied.";

export function datasetLoadErrorText(error: DatasetLoadError, subject: DatasetLoadSubject): string {
  if (error.kind !== "error") {
    const text =
      error.kind === "forbidden"
        ? "You don't have access to this dataset."
        : "We couldn't find this dataset. It may have been deleted, or you may not have access to it.";
    if (error.during === "after-add") return `${ADDED_FACT} ${text}`;
    if (error.during === "after-conflict") return `${CONFLICT_FACT} ${text}`;
    return text;
  }
  const text = {
    load: LOAD_TEXT[subject],
    next: "Failed to load the next page.",
    prev: "Failed to load the previous page.",
    "after-add": "The row was added, but the rows couldn't be reloaded.",
    "after-conflict": `${CONFLICT_FACT} Its current value couldn't be loaded.`,
  }[error.during];
  return error.reason ? `${text.slice(0, -1)}: ${error.reason}` : text;
}

export interface DatasetRowsSourceState {
  schema: DatasetSchemaResponse | null;
  schemaStatus: "idle" | "loading" | "succeeded" | "failed";
  /** Kept while a retry runs; cleared by the answer of the latest schema request. */
  schemaError: DatasetLoadError | null;
  /** Id of the latest schema request: an older one's failure is ignored. */
  schemaRequestId?: string;
  rows: RowResponseRow[];
  /** False until the server has answered a page request: before that, no rows means "unknown". */
  rowsLoaded: boolean;
  rowsError: DatasetLoadError | null;
  rowsRequestId?: string;
  total: number;
  /** A row was saved and no page has been answered since, so `total` is out of date, whichever requests failed or
   *  were overtaken in between. */
  totalStale: boolean;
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
