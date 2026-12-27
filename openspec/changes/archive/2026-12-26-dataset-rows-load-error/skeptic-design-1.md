## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
Read at HEAD 92dcc42bf (planning artifacts uncommitted). `prior-reports.sh` returned `count=0`.

- **Premise holds.** `datasetRowsSlice.ts` `fetchDatasetRowsPage.rejected` sets `rowsStatus`/`error`; `DatasetRowGrid.tsx:253-317` renders neither, so `rows = []` reaches the empty text at :316. `fetchDatasetSchemaThunk.rejected` sets only `schemaStatus`; both consumers stay on "Loading" (`DatasetRowGrid.tsx:249`, `DatasetSchemaEditor.tsx:269`).
- **Double add is real.** In `appendDatasetRow` the POST and the reload share one `try`, so a reload failure rejects the thunk and the draft stays open.
- **Schema editor carry-over is real (D9).** `DatasetSchemaEditor.tsx:129` seeds only when `rows === null`; `SourceDetailPage.tsx:97` renders the panel without a key, and neither dataset component is keyed. "Save schema" on B would send A's fields. Keying is a sound fix.
- **Unknown count (D8).** `totalRows = state?.total ?? 0` skips the confirm after a failed load.
- **Pattern (C3).** `shared/chrome/InlineError.tsx` supports `kind`, `onRetry`, `retrying` and hides Retry for forbidden/not-found. `classifyRequestError` exists and never surfaces `err.message`. No shared component change is needed.
- **401.** The interceptor dispatches `auth/clearAuth` before rejecting, and `store.ts:138` prepends the epoch middleware. D1 does not run around that.
- **Scope.** The ticket's two criteria and every driver "to cover" item have a task. The split-off third criterion is a stated non-goal. D8 and D9 are disclosed and justified.

### Stated selection criterion
"The shared pattern (spec `error-state-pattern`, DESIGN.md §7) is `InlineError variant="banner"` with `kind`, `onRetry`, `retrying`; the sibling Preview and Deliveries sections of the same page use it."

### Verdict: REFUTE

The approach is right. Two rules are wrong or undefined as written, in exactly the places that decide whether an error or an empty dataset is shown.

### Change Requests

1. **D3's condition for hiding the grid is true for a healthy empty dataset.** It says: `rows.length === 0 && loadError === rowsError`, with `loadError = rowsError ?? schemaError`. When nothing failed, both are `null`, so `null === null` holds and the grid, with the empty text, is hidden. That breaks the ticket's second criterion and contradicts D3's own next sentence ("so an empty dataset is unchanged") and task 3.2 ("only when no rows and `rowsError`"). State it as `rows.length === 0 && rowsError !== null`, the same predicate that D7 needs for "Add row".

2. **D1/D5 do not say how `refetchConflict` takes part in "latest rows request" and `rowsStatus`, and both plain readings fail.** D1 has it write `rowsError` on rejection; D5 ignores any rejection whose id is not the latest for the source. Today it has no `pending` or `rejected` case.
   - If it does not register its id, its rejection is never the latest and is always ignored. The `after-conflict` banner (D2, spec scenario "A conflict's current value can't be loaded") never appears.
   - If it does register, a Next that is still running when an edit gets a 409 stops being the latest. If that Next fails, the failure is ignored although no newer page answer arrived: a swallowed failure. `rowsStatus`, set to "loading" by Next, also stays there, because `refetchConflict` never sets it. Any later `after-conflict` banner would then show a disabled "Retrying…" for good, if `retrying` comes from `rowsStatus`.

   Specify: which thunks set the id; whether a conflict re-read supersedes a page request (it returns one row to the slice, not a page, so it should not); that `rowsStatus` always leaves "loading"; and what `retrying` is derived from. Add a slice test to 4.5 for "Next is running, an edit conflicts, Next fails" in both outcomes of the re-read.

### Non-blocking notes
- D6 says "Page N" *always* names the page on screen. That is not true after this change: the mount effect (`DatasetRowGrid.tsx:74`) and the schema save (`DatasetSchemaEditor.tsx:203`) fetch page one without resetting `cursorStack`, so returning to a dataset left on page 3 shows page one as "Page 3", and a Retry after a failure there requests page 3. This exists today. Either narrow the claim to append and the pager and report the rest, or reset the stack when those page-one answers arrive.
- D6: the cursor reset now runs after an `await`, so it must use `dispatchIfSameSession`, as the push already does.
- D2 keeps "The row was added, but" for forbidden/not-found, but not the after-conflict fact that the change wasn't applied. The spec scenario asks for that fact without exception; its "with Retry" should also be limited to kind `error`.
- D4 covers focus after a Retry in the grid only. The schema editor's Retry unmounts on success too and leaves focus on `<body>`.
- The Risks entry says two alerts appear "when both requests fail". A schema failure alone also gives two, with the same text and two Retry buttons, because the grid can't render without a schema. Say so, or word the grid's differently.
- D7 says the app has no "replace all rows" action. A `replaceSourceRows` service function exists in `dataSourceServiceRows.ts:34`; I saw no use of it in the grid or the schema editor, but did not trace every caller. The executor should confirm it.
