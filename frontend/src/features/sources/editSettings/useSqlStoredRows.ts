// HEL-2279: what an edit of a SQL source does to its stored rows. Another column, or back to all rows, removes them after a
// confirmation that says how many; a new query keeps them unless the user chooses to remove them.

import { useCallback, useState } from "react";

import type { StoredRowsChoice } from "../ui/sql/SqlStoredRowsChoice";
import { useSqlSyncState } from "../ui/sql/useSqlSyncState";
import { allRowsConfirm, otherColumnConfirm } from "../types/sqlSync";
import type { EditableSource } from "./editSourceSettings";
import type { EditFormState, EditKey } from "./editSourceSettings";

export function useSqlStoredRows(
  source: EditableSource,
  state: EditFormState,
  touched: ReadonlySet<EditKey>,
) {
  const sql = source.type === "sql" ? source : null;
  const { state: stored, reload } = useSqlSyncState(sql);
  const [choice, setChoice] = useState<StoredRowsChoice>("keep");
  const incremental = sql?.config.syncMode === "incremental";
  const sameColumn =
    state.syncMode === "incremental" && state.cursorColumn === sql?.config.cursorColumn;
  const queryChanged = touched.has("query") && state.query.trim() !== sql?.config.query;
  /** The number to ask about when the query changed; `null` while there is nothing to ask. */
  const rowsInQuestion =
    incremental && sameColumn && queryChanged && stored && stored.storedRows > 0
      ? stored.storedRows
      : null;
  const removes = incremental && !sameColumn;
  // Set when Save, not typing, brought the question up: only then does it take the focus.
  const [focusQuestion, setFocusQuestion] = useState(false);
  const questionFocused = useCallback(() => setFocusQuestion(false), []);

  return {
    /** Changes with anything that decides what happens to the stored rows; the same for ever for another kind of source. */
    rowsEdit: sql ? JSON.stringify([choice, state.query, state.syncMode, state.cursorColumn]) : "",
    rowsInQuestion,
    choice,
    setChoice,
    focusQuestion,
    questionFocused,
    /** Whether saving has to ask first, about the rows stored NOW. */
    removes,
    /** Whether saving a changed query has to count the rows again first. */
    recounts: incremental && sameColumn && queryChanged,
    clearsWithQuery: rowsInQuestion !== null && choice === "remove",
    /** True when rows are stored now and the question was not on screen, so nothing is saved yet; rejects when the rows cannot
     *  be counted. */
    questionCameDue: async (): Promise<boolean> => {
      const due = (await reload()).storedRows > 0 && rowsInQuestion === null;
      if (due) {
        setChoice("keep");
        setFocusQuestion(true);
      }
      return due;
    },
    /** `null` when nothing is stored and no question is due; rejects when the rows cannot be counted. */
    removalQuestion: async (): Promise<string | null> => {
      const rows = (await reload()).storedRows;
      if (rows === 0) return null;
      return state.syncMode === "incremental" ? otherColumnConfirm(rows) : allRowsConfirm(rows);
    },
  };
}
