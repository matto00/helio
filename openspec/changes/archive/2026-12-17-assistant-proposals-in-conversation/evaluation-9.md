## Evaluation Report — Cycle 9 (evaluation-9.md)

Reviewed commit: `da54b24212b80b74a7f40b76c7d8a43751e36a8e`. Change since evaluation 8: `c1672c309` and `da54b2421` (frontend, e2e, one
api-contract row) and a docs-only merge of main. Everything below is from my own runs unless it says "read only" or "cited".

Evaluation 8's change requests 1 to 4 are fixed. I found no data loss and no write caused by a refresh. The five LOW items do not block.

### Phase 1: Spec Review — PASS

Change requests, driven in the app against the real backend (my cycle 8 probes, rerun unchanged):

| CR | Result |
|---|---|
| 1, pins | The page sends no `PATCH` to the Output after the apply. The server keeps `["amount","region"]`; leaving and returning, and a reload, show the same. |
| 2, table sort, quick filter, column filter, sort swap | Shown at once on the card. Sort also shown in an open fullscreen view and on the phone layout. Server, return and reload agree. |
| 3, slow first read | A first read held 9 s lands after the refresh read; the panel keeps "New note". |
| 4, open Home | Dashboard create, rename and delete, panel rename and delete, Output unit and delete, pipeline rename and delete all show without leaving Home. |

Issues: the list of holders in `refresh-matrix.md` is not complete (LOW 1).

### Phase 2: Code Review — PASS

Gates:

| Gate | Result |
|---|---|
| Full backend suite (`sbt testFull`, serial groups, lane DB) | 1173 suites, 13385 passed, 0 failed, 16 canceled (measurement and heap tests gated by an environment variable) |
| lint, typecheck, format:check, frontend build, openspec hygiene | all exit 0 |
| Affected jest suites | 32 suites, 255 tests passed |
| Full jest | cited, not rerun: the commit hook on this HEAD, 1286 suites, 12965 tests |
| hel2043 + hel2042 full grid + hel1575 | 206 passed, 1 failed, 2 skipped. The failure is a loose test locator (LOW 4); the two palette tests then passed 16 of 16 repeats |
| Table, Home and cross-filter specs (18 spec groups) | 307 passed |

Mutations, each applied as a patch and reverted (worktree clean afterwards):

| Mutation | Red tests |
|---|---|
| A successful own write is not learnt | 6 |
| A failed own write is learnt | 1 |
| The in-flight value is ignored | 1 |
| No read-again when the write settles | 2 |
| The pending write is not dropped on adoption | 1 |
| The parent is not told of an adopted sort | 2 |
| The pin comparison key is not updated | 3 |
| The mount read is not numbered | 2 |
| Capability loads do not own their entry | 2 |
| `refreshListsForEdits` does not notify Home | 0 in jest; covered by the Home e2e cells |
| The shelf re-read shows its loading state | 0 (LOW 5) |

The table rule, driven:

| Case | Result |
|---|---|
| Typing with focus while an unrelated apply lands | Text and focus kept, own sort and widths kept, the typed filter is saved |
| Idle board, unrelated apply | Table identical; one read per Output; no rows request |
| The reader saves a sort, the assistant clears it | Cleared on screen and on the server |
| Own write in flight, an applied value lands; the server ends on the reader's value | Applied value shown, then the reader's value once the write settles; screen equals server |
| The same, the server ends on the applied value | Applied value stays; screen equals server |
| Failed own write, unrelated apply | The reader's sort and filter stay |
| Two own writes in flight for one field, answers in either order | Last typed value on screen and on the server |
| One Output in two panels; card plus fullscreen | The other table takes the saved sort at the refresh. Nothing is written |
| Board left 150 ms and 400 ms after the apply, with a filter typed after it | The applied value stays |
| Board left at once, with a filter typed after it | The reader's newer filter is saved; a last write, as expected |
| A viewer who cannot write (owner id replaced in the response) | Applied sort shown, the viewer's own filter kept, no write |
| The reader's own reorder still saves pins | jest only; no table control reorders columns |

Other holders:
- No request loop. One apply costs one read per Output, one list read each, and one status read per Output. On `/sources` after visiting a
  board and Home, no Output, status or Home request is made.
- An open Home costs one summary read, one panels read and one read per Output, with no skeleton and no blink.
- `insightChromeStore`: the claim is true. The server stores renders apart from the Output's config, and an Output update neither renders
  nor deletes one. Read only; no insight was rendered.
- `outputHistoryCache`, `usePipelineOwnership`, `restoreMarkers`, `pipelineRunFanout` and `formSchemaRequests`: the code facts hold. Read only.

CI time: fair. CI runs 14 legs with 2 workers each and a 25 minute limit. The committed default run sums to 522 s of test time over the ten
specs (283 s wall). The planner gives each new spec the default 49 s and puts each in a different leg. The heaviest, the patch card spec, took
141 s, so its leg is about 46 s longer than planned. The weight table should be regenerated after the merge, as for other new specs.

API contract row: matches the routes and service (paths, tier gate, `200` for applied, recorded failure and reject, `400`, `404`, the three
`409` forms, the 30 minute `interrupted` rule, V161).

Hook bypasses: `71f6d78e3`, `89dcd91c3` and `3dbf21c27` say in their messages that they used it. `398a39949` does not say so, so the PR body is
the only record for that one. No other commit on the branch says it.

File sizes: every changed source file is under 400 lines.

### Phase 3: UI Review — PASS

Desktop 1280 and 1440, and phone 390. No blank screen or flash seen in the flows above.

### Overall: PASS

### BUG, MEDIUM OR ABOVE

None found.

### LOW

None of these loses data.

1. **The open board's facts line keeps a renamed source's old name.** After the assistant renames a source, the line still reads
   "source · <old name>" 17 s later, until the board is left and reopened. Desktop only. Cause: `useDashboardMeta.ts` holds its own pipeline
   summaries and does not follow an apply. The survey misses this holder. It is the only text on that page with the old name. Caused by applying
   in place, which this branch adds. Fix: read the summaries again on `subscribeOutputRefresh`. The survey also omits `useOutputPickerData`,
   `useOutputSavedStatus`, the "Used on N dashboards" count in `OutputPanelSection`, and `useRecentChanges` (read only, not driven).
2. **When only the column order is applied, the open table shows a different pin than the server.** With `region` pinned and the order
   changed to `amount, region`, the open card shows `amount` pinned. The server still holds `["region"]`, and a reload shows nothing pinned.
   Nothing is written. Cause: `useAdoptRefreshedConfig` skips unchanged pins and keeps the count, not the column. Fix: recompute the count from
   the saved pins when the order changed.
3. **Any apply clears the reader's cross-filter on the open board.** With "region = west" active, an unrelated pipeline rename brought all
   rows back. Cause: the panel list is read again after an apply, and `fetchPanels` has always reset the cross-filter (main does the same on
   every panel refetch). The cross-filter is never saved, and main's review page also loses it by leaving the board.
4. **A loose locator in an opt-in test.** `hel2043-output-board.spec.ts` line 160 can also match the palette's "Ask the assistant" entry.
   It failed once in the grid. It does not run in CI by default.
5. **No test holds the "no loading state" rule of the shelf re-read** (`isReload` in `useShelfContent.ts`). The app behaves correctly.

Read only, not reproduced: if the applied pin set has the same count as the reader's pin click still inside its 300 ms delay, but other columns,
the pending write is not dropped and goes out over the applied pins.

### Not driven

A real second user on a shared board, insight Outputs, the Output picker open during an apply, and the capabilities re-read with a cross-filter
active (item 3 clears the filter first). Out of scope as instructed: HEL-2171, HEL-2172 (still reproduces), and earlier LOW items.

### Process note

While waiting for a probe run I opened the newest file in the shared task-output folder, which belonged to another session, and saw a few lines
of file-not-found warnings. I changed nothing there and used exact task ids afterwards.
