## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)
Read at HEAD 92dcc42bf (planning artifacts uncommitted). `prior-reports.sh` returned `count=2`; I read both reports in full.

- **Premise.** `datasetRowsSlice.ts` `fetchDatasetRowsPage.rejected` sets `rowsStatus`/`error`, and `DatasetRowGrid.tsx` renders neither, so `rows = []` reaches `emptyText`. `schemaStatus = "failed"` has no reader. In `appendDatasetRow` the POST and the reload share one `try`.
- **D3's table, traced against the code.** The states: mount, first load failed, retry running, empty dataset, empty dataset refreshed, rows with a failed page, the last row deleted while an error is shown, and schema present with only the schema request failed. In every one the empty text needs `rowsLoaded`, `rowsStatus` not "loading" and `rowsError === null`. No state shows it before an answer, or after a failure.
- **D6.** Reset in the page-one reducer plus a push after arrival keeps label and rows in step for append (page one or a later page failing), Prev from 2 to 1, and a schema save on page 3. Today `resetCursorStack` runs before the fetch, so this also removes the "Page 1" label over old rows. The two pager tests in `DatasetRowGridPagerAndFocusPaths.addRow.test.tsx:176-223` expect D2's exact texts.
- **D8 is safe on the server side.** `DatasetSchemaMigration.scala:159-160` refuses a drop without `confirmDrop` when rows exist, so a wrong client count can't delete data.
- **D9.** `SourceDetailPanel.tsx:295,299` are unkeyed; the webhook section at :232 already has `key={source.id}`.
- **Pattern (C3).** `InlineError` gives `kind`, `onRetry`, `retrying` and hides Retry for 403/404. `classifyRequestError` never surfaces `err.message`.
- **Scope.** Both ticket criteria and each "Cover" item of the driver brief have a task (4.1-4.9, 3.6). The third criterion is a stated non-goal, as ruled.
- **Spec deltas** do not contradict the existing `dataset-row-grid` and `dataset-management-ui` specs; `openspec validate dataset-rows-load-error --strict` reports the change valid.

### Stated selection criterion
"The shared pattern (spec `error-state-pattern`, DESIGN.md §7) is `InlineError variant="banner"` with `kind`, `onRetry`, `retrying`; the sibling Preview and Deliveries sections of the same page use it."

### Prior change requests
- skeptic-design-1.md #1: "**D3's condition for hiding the grid is true for a healthy empty dataset.** It says: `rows.length === 0 && loadError === rowsError`, with `loadError = rowsError ?? schemaError`. When nothing failed, both are `null`, so `null === null` holds and the grid, with the empty text, is hidden. That breaks the ticket's second criterion and contradicts D3's own next sentence ("so an empty dataset is unchanged") and task 3.2 ("only when no rows and `rowsError`"). State it as `rows.length === 0 && rowsError !== null`, the same predicate that D7 needs for "Add row"." — RESOLVED (D3 table, row 4: "no rows, `rowsError` (= `rowsUnavailable`, also used by D7)"; row 6 gives the healthy empty dataset its grid and text).
- skeptic-design-1.md #2: "**D1/D5 do not say how `refetchConflict` takes part in "latest rows request" and `rowsStatus`, and both plain readings fail.** D1 has it write `rowsError` on rejection; D5 ignores any rejection whose id is not the latest for the source. Today it has no `pending` or `rejected` case."
  - "If it does not register its id, its rejection is never the latest and is always ignored. The `after-conflict` banner (D2, spec scenario "A conflict's current value can't be loaded") never appears." — RESOLVED (D1: "its rejection always writes `rowsError` (`after-conflict`)"; D5: "For the two fetch thunks").
  - "If it does register, a Next that is still running when an edit gets a 409 stops being the latest. If that Next fails, the failure is ignored although no newer page answer arrived: a swallowed failure. `rowsStatus`, set to "loading" by Next, also stays there, because `refetchConflict` never sets it. Any later `after-conflict` banner would then show a disabled "Retrying…" for good, if `retrying` comes from `rowsStatus`." — RESOLVED (D1: "it never sets an id or `rowsStatus`, never supersedes a page request").
  - "Specify: which thunks set the id; whether a conflict re-read supersedes a page request (it returns one row to the slice, not a page, so it should not); that `rowsStatus` always leaves "loading"; and what `retrying` is derived from." — RESOLVED (D1 "Who writes what"; D3's `retrying` bullet).
  - "Add a slice test to 4.5 for "Next is running, an edit conflicts, Next fails" in both outcomes of the re-read." — RESOLVED (task 4.5: "with the re-read succeeding and failing").
- skeptic-design-2.md #1: "**D3 can show "This dataset has no rows yet." while the rows are still loading.** D3 drops the initial "Loading…" as soon as there is any `loadError`, and `loadError` includes `schemaError`. It also says `rowsUnavailable` is "the only condition for hiding the grid". Take: schema present, `schemaError` set, `rows = []`, first rows request still running, `rowsError = null` (the mount case above). No "Loading…", `rowsUnavailable` is false, so the `DataGrid` renders with the empty text before the server has answered. That is the ticket's bug again. It breaks the plan's own spec ("SHALL show the empty-dataset message only when the server has answered with no rows") and DESIGN.md §7 ("never a flash of empty content")."
  - "Tie the empty text to an answer: render it only when `rowsLoaded`; while there are no rows, `rowsLoaded` is false and `rowsError` is null, show "Loading…" (with the schema banner above it, if there is one)." — RESOLVED (D3 table, row 5, says this; row 6 requires "loaded").
  - "Add a grid test for this state to 4.1." — RESOLVED (task 4.1: "schema present with `schemaError` while the first rows request runs: "Loading…", no empty text").
- skeptic-design-2.md #2: "**D2's grid text for a schema failure is false when the rows are on screen.** The only grid text is "Failed to load this dataset's schema, so its rows can't be shown.", and D3 puts the banner for any `loadError` above kept rows. So a Refresh whose schema request fails and whose rows request succeeds shows the rows under a message that says they can't be shown."
  - "Use that text only when there is no schema. With a schema present, either say something true (for example "Failed to load this dataset's schema.") or decide that a late older success clears `schemaError`, and still give the failed Refresh a true text." — RESOLVED (D2: "In the grid, only while there is no schema at all"; otherwise "Failed to load this dataset's schema.").
  - "Name the case in D2/D3 and test it: a Refresh with rows on screen where only the schema request fails (4.2 says only "Refresh fails")." — RESOLVED (D3 table, row 3; task 4.2: "Refresh where only the schema request fails (true text)").

### Criterion drift
Unchanged: the same sentence as in rounds 1 and 2.

### Verdict: CONFIRM

The plan can be implemented as written. The notes below are small and none makes a failed load look like an empty dataset.

### Non-blocking notes
- **A stale after-conflict message (worth doing).** D4 clears `rowsError` only on a page answer. If the user repeats the edit instead of pressing Retry, and the second re-read works, the grid shows the conflict panel with the current value under a banner that says that value couldn't be loaded. Let `refetchConflict.fulfilled` (and a successful patch or delete of that row) clear a `rowsError` whose `during` is `after-conflict`. This does not change D1's rule about ids and status.
- **A stale count of 0 after `after-add`.** On an empty dataset, a saved row whose reload fails leaves `rowsLoaded` true and `total` 0. The schema editor then removes a field with no question, and the save gets a 409. No data is lost, but the field's row is gone from the editor, so the user can't reach the confirmation without reopening the dataset. Treat the count as unknown while `rowsError.during === "after-add"`.
- **What else shows in D3's "no grid" row.** The table lists only banner and toolbar. D7 keeps an open draft, and open conflict panels should stay too. Only the `DataGrid` goes away.
- **A Retry for `next`/`prev` that has nothing to do.** `handleNext` and `handlePrev` return early when there is no next cursor or the stack is at page one. A late older answer can cause that while the error is still set. Fall back to `handleRefresh` so that Retry never does nothing.
- **`reason`.** `classifyRequestError` returns its fallback when the server sent no message. Use an empty fallback, or compare, so that the fallback never becomes ": <reason>".
- **The `resetCursorStack` test** (`datasetRowsSlice.test.ts:155`) goes with the action. Replace it with 4.5's "page one resets the stack", don't only delete it.
