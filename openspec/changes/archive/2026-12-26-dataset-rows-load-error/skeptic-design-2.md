## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
Read at HEAD 92dcc42bf (planning artifacts uncommitted). `prior-reports.sh` returned `count=1`; I read the report in full.

- **Premise and pattern:** unchanged from round 1, re-read in `DatasetRowGrid.tsx:249-317`, `datasetRowsSlice.ts`, `datasetRowsThunks.ts`, `InlineError.tsx`, `classifyRequestError.ts` and the `error-state-pattern` spec.
- **D6 cursor handling holds.** With "a page-one answer resets the stack" and "push after arrival", I traced append (all pages, and a failure on page 3), Prev from page 2 to 1 (reset, then a no-op pop), a Refresh answered late after Next, and the mount fetch on a dataset left on page 3. Label and rows agree in each.
- **D3 "nothing unseen can be overwritten" holds, also after a schema save whose reload fails.** `DataSourceSchemaOps.persistMigrationAction` deletes the rows and inserts them with new ids, so an edit of an old row gets a 404, never a write in the wrong column.
- **D7 "no replace all rows action" holds.** `replaceSourceRows` has a definition in `dataSourceServiceRows.ts:34` and no caller in `frontend/src`.
- **D9 keys:** the two components sit in separate `<section>` parents, so equal keys do not collide.
- **401:** the epoch middleware drops both fulfilled and rejected actions of a thunk from an ended session, so the append that now fulfils after a failed reload writes nothing.

### Stated selection criterion
"The shared pattern (spec `error-state-pattern`, DESIGN.md §7) is `InlineError variant="banner"` with `kind`, `onRetry`, `retrying`; the sibling Preview and Deliveries sections of the same page use it."

### Prior change requests
- skeptic-design-1.md #1: "**D3's condition for hiding the grid is true for a healthy empty dataset.** It says: `rows.length === 0 && loadError === rowsError`, with `loadError = rowsError ?? schemaError`. When nothing failed, both are `null`, so `null === null` holds and the grid, with the empty text, is hidden. That breaks the ticket's second criterion and contradicts D3's own next sentence ("so an empty dataset is unchanged") and task 3.2 ("only when no rows and `rowsError`"). State it as `rows.length === 0 && rowsError !== null`, the same predicate that D7 needs for "Add row"." — RESOLVED (D3: "`rowsUnavailable = rows.length === 0 && rowsError !== null`" and "D7 uses the same value").
- skeptic-design-1.md #2: "**D1/D5 do not say how `refetchConflict` takes part in "latest rows request" and `rowsStatus`, and both plain readings fail.** D1 has it write `rowsError` on rejection; D5 ignores any rejection whose id is not the latest for the source. Today it has no `pending` or `rejected` case." with its arguments:
  - "If it does not register its id, its rejection is never the latest and is always ignored. The `after-conflict` banner (D2, spec scenario "A conflict's current value can't be loaded") never appears." — RESOLVED (D1: "its rejection always writes `rowsError`"; D5 is limited to "the two fetch thunks").
  - "If it does register, a Next that is still running when an edit gets a 409 stops being the latest. If that Next fails, the failure is ignored although no newer page answer arrived: a swallowed failure. `rowsStatus`, set to "loading" by Next, also stays there, because `refetchConflict` never sets it. Any later `after-conflict` banner would then show a disabled "Retrying…" for good, if `retrying` comes from `rowsStatus`." — RESOLVED (D1: it "never sets an id or `rowsStatus`, never supersedes a page request").
  - "Specify: which thunks set the id; whether a conflict re-read supersedes a page request (it returns one row to the slice, not a page, so it should not); that `rowsStatus` always leaves "loading"; and what `retrying` is derived from." — RESOLVED (D1 "Who writes what"; D3 `retrying` rule).
  - "Add a slice test to 4.5 for "Next is running, an edit conflicts, Next fails" in both outcomes of the re-read." — RESOLVED (task 4.5).

The round-1 non-blocking notes (stack reset, `dispatchIfSameSession`, after-conflict text, focus in the schema editor, two alerts, `replaceSourceRows`) are also taken up.

### Criterion drift
Unchanged.

### Verdict: REFUTE

Both earlier requests are resolved. Two rules in D2/D3 still give a wrong message when the schema request fails but a schema is present. Both are short text fixes.

The state is reachable in two ways:
- Refresh always sends a schema request (`DatasetRowGrid.tsx:137`), so one failed schema request with a cached schema is enough.
- On mount the editor and the grid each send one (`DatasetSchemaEditor.tsx:122`, `DatasetRowGrid.tsx:73`). If the grid's (the latest) fails and the editor's succeeds, D5 stores the schema and leaves `schemaError` set.

### Change Requests

1. **D3 can show "This dataset has no rows yet." while the rows are still loading.** D3 drops the initial "Loading…" as soon as there is any `loadError`, and `loadError` includes `schemaError`. It also says `rowsUnavailable` is "the only condition for hiding the grid". Take: schema present, `schemaError` set, `rows = []`, first rows request still running, `rowsError = null` (the mount case above). No "Loading…", `rowsUnavailable` is false, so the `DataGrid` renders with the empty text before the server has answered. That is the ticket's bug again. It breaks the plan's own spec ("SHALL show the empty-dataset message only when the server has answered with no rows") and DESIGN.md §7 ("never a flash of empty content").
   Tie the empty text to an answer: render it only when `rowsLoaded`; while there are no rows, `rowsLoaded` is false and `rowsError` is null, show "Loading…" (with the schema banner above it, if there is one). Add a grid test for this state to 4.1.

2. **D2's grid text for a schema failure is false when the rows are on screen.** The only grid text is "Failed to load this dataset's schema, so its rows can't be shown.", and D3 puts the banner for any `loadError` above kept rows. So a Refresh whose schema request fails and whose rows request succeeds shows the rows under a message that says they can't be shown.
   Use that text only when there is no schema. With a schema present, either say something true (for example "Failed to load this dataset's schema.") or decide that a late older success clears `schemaError`, and still give the failed Refresh a true text. Name the case in D2/D3 and test it: a Refresh with rows on screen where only the schema request fails (4.2 says only "Refresh fails").

### Non-blocking notes
- D3: with no schema, `rowsError` set and the schema still loading, the first bullet ("otherwise 'Loading…' as today") and the last ("only while there is no `loadError`") disagree. The first is right; say that the last applies once a schema is present.
- `retrying` follows `rowsStatus`, so an `after-conflict` banner shows "Retrying…" while an unrelated Next runs. It ends when Next settles; acceptable.
- D7: focus after a Retry or a saved row can land on "Add row" while it is `aria-disabled`. That works because the button is not natively disabled; keep it so.
