## Standing Constraints

- [C1] Red first: commit the failing test run (raw runner output, `.txt`, under `red-run/`) before any implementation code.
- [C2] Each new test is shown to fail by a named mutation of the line it guards, or is labelled a guard.
- [C3] No shared component changes: use `InlineError` as it is, no new component and no new style for the error.
- [C4] The driver brief `.concertino/scratch/driver/prompts/p2286.txt` (main checkout) binds every role.
- [C5] No file that this change creates or grows passes 400 lines.

## 1. Red run

- [x] 1.1 Write the jest tests of group 4 and the e2e spec against today's code, run them, save the raw output under `red-run/`, commit.

## 2. Frontend: state

- [x] 2.1 `datasetRowsShared.ts`: `DatasetLoadError`, the new per-source fields, `datasetLoadErrorText` (D1, D2).
- [x] 2.2 `datasetRowsThunks.ts`: classify and `rejectWithValue` in both fetches and `refetchConflict`; `during` argument (D1).
- [x] 2.3 `datasetRowsSlice.ts`: set and clear `rowsError`/`schemaError`, `rowsLoaded`, latest request ids (D1, D4, D5).
- [x] 2.4 `appendDatasetRow`: reject only for the POST; a page-one answer resets the cursor stack, later cursors are pushed after their page (D6).

## 3. Frontend: UI

- [x] 3.1 Extract `useDatasetRowGridPaging.ts`: refresh, prev, next, retry, focus after retry (D4, D10).
- [x] 3.2 `DatasetRowGrid.tsx`: D3's table: load banner, and the empty text only after an answer.
- [x] 3.3 "Add row" unavailable while no rows could be loaded; an open draft stays (D7).
- [x] 3.4 `DatasetSchemaEditor.tsx`: schema error with Retry; unknown row count asks first (D8).
- [x] 3.5 `SourceDetailPanel.tsx`: `key={source.id}` on the grid and the schema editor (D9).
- [x] 3.6 Sibling lists of the Data pages (sources, connectors, folders, pipelines, run history, Outputs): list each with how a failed load looks; fix one-line cases of the same cause, report the rest in `changed-files.md`.

## 4. Tests

- [x] 4.1 Grid, first load: fails, retry works, retry fails again, 403 and 404 without Retry, empty dataset, schema request fails; schema present with `schemaError` while the first rows request runs: "Loading…", no empty text (each row of D3's table has a test).
- [x] 4.2 Grid, with rows: Next fails, Prev fails, Refresh fails, Refresh where only the schema request fails (true text); rows and page number stay; Retry requests the failed page.
- [x] 4.3 Grid, after a change: row added and reload fails (page one, later page) with one POST in total; conflict re-read fails; a failed save or delete still shows its own banner.
- [x] 4.4 "Add row" blocked and unblocked; an open draft keeps its values when a refresh fails.
- [x] 4.5 Slice: late rejection ignored; Next running while an edit conflicts, then Next fails, with the re-read succeeding and failing (error set, status not "loading"); page one resets the stack; `rowsLoaded`; reasons for 4xx only; text function table.
- [x] 4.6 Switch from A to B through `SourceDetailPanel` with a request of A running that fails late; schema editor shows and sends B's fields.
- [x] 4.7 Schema editor: failed load and Retry; field removal with unknown count asks first.
- [x] 4.8 Session: with the real interceptor and store, a 401 on the rows request ends the session as today and leaves no `rowsError`.
- [x] 4.9 e2e, real backend, rows request failed by `page.route`: first load at 1280 and 390 px, both themes: error, no empty text, banner inside the viewport; Retry shows the rows; page two fails and the rows stay.

## 5. Gates

- [x] 5.1 Lint, typecheck, format, full frontend jest, `openspec validate`, the new e2e spec and `hel1080-dataset-row-grid-live`.
