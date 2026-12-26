## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: ef1371e99bc7b5becd84d7e3c814bad878777f3a against base 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295.

### Phase 1: Spec Review — FAIL

Issues:

- `dataset-management-ui`, "An unknown row count is not an empty dataset": the count is treated as known again once a
  second load fails after an `after-add` failure. Reproduced in the running app (CR 1).

Both ticket criteria are met: a failed load shows the shared error with Retry, and an empty dataset keeps its message. The
split-off third point is recorded in `ticket.md`. Tasks match the code, scope is held (D8, D9 and the `aria-disabled` style
are declared), no shared component was changed (C3), no file passes 400 lines (C5; largest touched non-test file 359).
C1: `red-run/red-jest.txt` shows 28 failed, 7 passed of 35 against unchanged source. It is committed with the implementation
because the hook refused a red commit; the PR has to say so.

### Phase 2: Code Review — FAIL

Gates, run fresh in the worktree:

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| `npm run typecheck` | exit 0 |
| `npm test` | exit 0; root 141 suites / 1427 tests, frontend 1396 suites / 13966 tests, all passed |
| `npm --prefix frontend run build` | exit 0 |
| `openspec validate --strict` | exit 0 |
| Playwright `hel2286` and `hel1080-dataset-row-grid-live` | 6 passed |

Issues:

- CR 1: the rule "a failed reload after a saved row keeps the count unknown" sits in one caller (`handleRefresh`), and the
  other callers of the same request miss it.

Checked and fine: request ordering (latest id, late success, conflict re-read), pager reset with page one, focus after Retry,
the 401 path, type safety, no dead code (`resetCursorStack` has no users left), DRY. The mutation output files were read and
match the table in `changed-files.md`; I did not repeat the mutations.

### Phase 3: UI Review — PASS

Real backend, lane database, GET requests failed by route. All 16 state/theme/width combinations below: no horizontal
overflow, banner fully inside its section.

- 403, failed schema, saved row with failed reload, failed conflict re-read: light and dark, 1280 and 390 px. Also 1440,
  1100, 768 and 320 px for the saved-row state.
- Dropped connection and 500: "Failed to load this dataset's rows." with Retry, no empty message, "Add row" disabled.
- 403: own text, no Retry. 429 with rows on screen: rows stay, the server's reason is shown.
- Schema failure: an error in both sections; one Retry, by keyboard, fixes both, and focus lands on a grid cell.
- Row added and reload failed: form closed, text says it was added, Retry shows the row once.
- Conflict with failed re-read: text says the change was not applied; Retry shows the other client's value.
- 401 on Refresh leaves the page, as before. Opening another dataset carries no error over.
- Console: only the browser's own lines for the injected failures; no page errors.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2286/evidence/.concertino/scratch/HEL-2286/eval1/probe.txt`.

### Overall: FAIL

### Change Requests

1. **Keep the row count unknown until a page request succeeds.** `DatasetSchemaEditor.tsx` (`rowCountKnown`) relies on
   `rowsError.during === "after-add"`. Only `handleRefresh` in `useDatasetRowGridPaging.ts` keeps that value when the next
   load fails too. The mount effect in `DatasetRowGrid.tsx` and the reload after a schema save in `DatasetSchemaEditor.tsx`
   send no `during`, so their failure overwrites it with `"load"`, and the old `total: 0` counts as known.

   Reproduced: empty dataset; add a row, reload fails; open another dataset and come back, the load fails again; remove
   field 2. No confirmation appears, the field disappears from the editor, and Save schema gets a 409 "dropping a field with
   existing rows requires confirmDrop: true". The server prevents data loss, but the spec requires the confirmation, and a
   dataset whose rows keep failing is the case this ticket is about. Evidence:
   `/home/matt/Development/helio/.concertino/runs/HEL-2286/evidence/.concertino/scratch/HEL-2286/eval1/probe2.txt`
   (script `probe2.cjs` and `return-then-drop.png` next to it).

   Fix: put the rule in the slice, where every caller gets it. In `fetchDatasetRowsPage.rejected`, set
   `src.rowsLoaded = false` when the recorded failure is `after-add`, and make `rowCountKnown` just `rowsLoaded`. The next
   successful page sets it to true again. Adjust the `rowsLoaded` comment in `datasetRowsShared.ts`. (`handleRefresh` can keep
   its `after-add` value for the text.) Any equivalent slice-level rule is fine.

   Test: after an `after-add` failure on an empty dataset, a further failed `fetchDatasetRowsPage({ sourceId })` without
   `during` still makes the schema editor ask before a field is removed. Show it red against today's code.

### Non-blocking Suggestions

- PR text: name the split-off third criterion, the red run committed with the implementation, and that `aria-disabled` styling
  also dims "Add row" while a draft is open.
- Follow-ups already listed by the executor, for the driver: Pipeline detail Outputs show the empty text after a failed load,
  confirmed here in part (`outputs.listError` has no reader in `frontend/src`) (BUG); the emptied page of a longer dataset
  (MINOR); no Retry in the output history modal (MINOR); folder load error only in the sidebar (MINOR).
