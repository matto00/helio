# Changed files (HEL-2286)

## Source

- `frontend/src/features/sources/state/datasetRowsShared.ts` — `DatasetLoadError`, `rowsError`/`schemaError`/`rowsLoaded`/request ids, `datasetLoadErrorText` (D1, D2).
- `frontend/src/features/sources/state/datasetRowsThunks.ts` — both fetches and `refetchConflict` classify and `rejectWithValue`; `during` argument (D1).
- `frontend/src/features/sources/state/datasetRowsSlice.ts` — records and clears load errors, ignores overtaken failures, page one resets the pager, `appendDatasetRow` rejects only for the POST; `resetCursorStack` removed (D4-D6).
- `frontend/src/features/sources/ui/useDatasetRowGridPaging.ts` — new: refresh, prev, next, retry and focus after retry, moved out of the grid (D4, D10).
- `frontend/src/features/sources/ui/DatasetRowGrid.tsx` — D3's table: load banner, empty text only after an answer.
- `frontend/src/features/sources/ui/DatasetRowGridSections.tsx`, `useDatasetRowGridActions.ts` — "Add row" unavailable while no rows could be loaded (D7).
- `frontend/src/features/sources/ui/DatasetRowGrid.css` — an `aria-disabled` toolbar button looks disabled (not in the design: without it the blocked "Add row" looked enabled; it also dims while a draft is open).
- `frontend/src/features/sources/ui/DatasetSchemaEditor.tsx` — schema error with Retry; an unknown row count asks first (D8).
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — `key={source.id}` on the grid and the schema editor (D9).

## Tests

- `frontend/src/features/sources/state/datasetRowsLoadError.test.ts` — new.
- `frontend/src/features/sources/test/datasetRowsFixtures.ts` — new.
- `frontend/src/features/sources/ui/DatasetRowGrid.loadError.test.tsx` — new.
- `frontend/src/features/sources/ui/DatasetRowGrid.pageError.test.tsx` — new.
- `frontend/src/features/sources/ui/DatasetRowGrid.afterChange.test.tsx` — new.
- `frontend/src/features/sources/ui/DatasetRowGrid.session.test.tsx` — new.
- `frontend/src/features/sources/ui/DatasetSchemaEditor.loadError.test.tsx` — new.
- `frontend/src/features/sources/ui/SourceDetailPanel.datasetSwitch.test.tsx` — new.
- `e2e/hel2286-dataset-rows-load-error.spec.ts` — new.
- `frontend/src/features/sources/ui/DatasetRowGridPagerAndFocusPaths.addRow.test.tsx` — one behaviour change by design (D1/D2: a 4xx answer's reason is part of the text). Its mocked 429 carries "Too many requests", so it now expects "Failed to load the next page: Too many requests"; the absence check became a regex so it cannot pass vacuously. No fixture was edited.
- `frontend/src/features/sources/state/datasetRowsSlice.test.ts` — the `resetCursorStack` test (action removed) is replaced by "page one's arrival discards any prior stack".

## Small choices beyond the design text

- A failed Retry or Refresh after an `after-add` error stays `after-add`, so the text still says the row was added. It only affects the text.
- `refetchConflict`'s error also clears when a 404 marks that row deleted.

## Red run and commit order (C1)

`red-run/red-jest.txt` (28 failed, 7 passed; `datasetRowsLoadError.test.ts` could not compile because it imports API that did not exist — all its cases are in that file) and `red-run/red-e2e.txt` (2 failed) were taken against unchanged source at 92dcc42bf. A red-only commit was attempted with hooks on and refused at typecheck (those imports), so the evidence is committed together with the implementation. No `-n` was used for it. The test files were reformatted by Prettier after the red run.

## Evaluation 1, change request 1

- Root cause: state layer — "the count is unknown" was derived from `rowsError.during === "after-add"`, which a later load without `during` overwrites with `"load"`, and which is never recorded at all when a newer request overtakes the reload.
- Fix: `totalStale` per source (`rowAppended` after a successful POST in `appendDatasetRow`, cleared by the latest page answer); `DatasetSchemaEditor` reads `rowsLoaded && !totalStale`. `rowsLoaded` was not reused: false after `after-add` could leave the grid at "Loading…" with no request running (the error later replaced by a conflict error, cleared by an edit, then the rows deleted).
- Tests (`DatasetSchemaEditor.loadError.test.tsx`): two new ones, red against ef1371e99's source in `red-run/red-count-unknown.txt` (2 failed, 5 passed); "guard: knows the count again once a page is answered" fails when the flag is never cleared (`mutation-g8.txt`).

## Root cause (systematic-debugging)

- Root cause: UI layer — `DatasetRowGrid` never read `rowsStatus`/`error`/`schemaStatus`, so a failed request left `rows = []` and reached `emptyText`.
- Probe: `npm --prefix frontend test -- --testPathPatterns=DatasetRowGrid.loadError` against unchanged source.
- Probe output: `red-run/red-jest.txt` ("Unable to find role=\"alert\"" with the empty grid rendered).
- Also seen in `red-run/red-e2e.txt`: a failed Next showed the raw "Request failed with status code 500" today.

## Mutations (C2)

Applied by hand in groups, each group restored from the git index; runner output in `.concertino/scratch/HEL-2286/mutation-g*.txt`. "Guard" tests are labelled in their titles.

| Group | Mutation | Tests that failed |
| --- | --- | --- |
| g1 | Retry never focuses a target | loadError "shows the rows after a successful Retry and moves focus" |
| g1 | every load error `kind: "error"` | loadError 403, 404 |
| g1 | `refetchConflict.fulfilled` does not clear the error | afterChange "change was not applied"; slice "records a failed conflict re-read" |
| g1 | no `key` on schema editor / on grid | datasetSwitch "shows and saves the fields" / "carries no open form over" |
| g2 | `retrying={false}` | loadError "keeps the banner, marked as retrying" |
| g2 | subject never "schema" | loadError "schema already held", "empty dataset whose schema refresh fails"; pageError "Refresh where only the schema request fails" |
| g2 | append rejects when the reload fails | afterChange "closes the form", "Retry that fails again"; slice "fulfils the append" |
| g2 | no latest-id check on schema rejection | slice "overtaken schema request" |
| g3 | `refetchConflict.rejected` records nothing | slice "records a failed conflict re-read" |
| g3 | no latest-id check on rows rejection | slice "newer one overtook" |
| g3 | forbidden after-add prefix broken | text table row |
| g3b | Retry always refreshes | pageError Next, Prev |
| g3b | focus restored even when not on `<body>` | loadError "does not take focus" |
| g3b | schema editor's error branch off | schema editor "shows an error with Retry" |
| g4 | grid rendered even when rows are unavailable | loadError "says the rows couldn't be loaded", 403, 404, "keeps the banner"; afterChange "keeps an open form", "stops claiming it is empty" |
| g4 | unknown count treated as `total === 0` | schema editor "couldn't be loaded", "could not be reloaded" asks first |
| g4 | no reason for any status | pageError "4xx answer's reason"; slice "reason for a 4xx" |
| g4 | `refetchConflict` supersedes page requests | slice "Next that is running" (both) |
| g4 | Retry has no fallback when there is no next page | pageError "guard: Retry reloads the page on screen" |
| g5 | no banner while there is no schema | loadError "not a permanent loading message" |
| g5 | a rejection marks rows loaded | slice "knows whether the rows have been answered" |
| g5 | page one does not reset the stack | afterChange "keeps page one and its label"; slice page-one tests (2) |
| g5 | "Add row" handler guard removed | afterChange "marks Add row disabled" |
| g5 | any rows error makes the count unknown | schema editor "a known count keeps its confirmation" |
| g5 (with the rows latest-id check removed) | | pageError "older request that fails" |
| g6 | no load banner with rows on screen | pageError "Refresh fails" and the other with-rows cases |
| g6/g7 | text function output altered / conflict prefix removed | every text table row |

## Sibling lists of the Data pages (task 3.6)

| List | Failed load looks like | Action |
| --- | --- | --- |
| Sources page | `PageStatus` error with Retry (none for 403/404) | none |
| Pipelines page | same | none |
| Connectors page | `PageStatus` error with Retry; no empty state while failed | none |
| Sidebar resource lists | error status line; folder load error shown above | none |
| Folder grouping in the Data tables | items listed unfiled, error only in the sidebar; nothing shown as empty | none (MINOR) |
| Run history | handled (never claims "No runs recorded yet" while failed) | none |
| Output history modal | error banner, no Retry | none (MINOR) |
| Webhook deliveries | error banner with Retry | none |
| Pipeline detail Outputs (saved pipeline) | `fetchOutputs` failure sets `outputs.listError`, which nothing reads: the page shows "No Output yet. Add one from the spine." | **not fixed**: needs a banner and Retry, not a one-line change (BUG) |

Also found, not changed: a page emptied by deleting all its rows in a longer dataset says "This dataset has no rows yet." (different cause).
