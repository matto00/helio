## Evaluation Report — Cycle 8 (evaluation-8.md)

Reviewed commit: `c2e2314eee17eb27927e7e1c6b3edefa3e482f35`. Live base: `1d61c78152dfdd8768f56b3f262e2bcb30a70b08`.

The named defect (a chart's config on the open dashboard) is fixed. The same defect is still there for **table** Outputs, and the new
re-read makes an open table panel **overwrite part of what the assistant just applied**, on the server.

### Phase 1: Spec Review — FAIL

- An applied table sort or filter does not show on the open dashboard (change request 2).
- C13 is not met: Home and table Outputs are in no row of `refresh-matrix.md`.

### Phase 2: Code Review — FAIL

Change requests 1 to 3. Gates are all green; no test covers these cases.

| Gate (run by me on this HEAD) | Result |
|---|---|
| lint, format:check, typecheck, frontend build | exit 0 |
| Backend: outcome, conversation, client-address, rate-limit, API tree, migration and RLS specs | 120 suites, 1089 tests, 0 failed |
| jest, the refresh suites | 11 suites, 57 tests passed |
| e2e, full grid: hel2043, hel2042, hel1575 | 193 passed, 2 skipped |
| Full jest | not re-run; the commit hook's result is cited by the orchestrator |

| Mutation (restored) | Result |
|---|---|
| `refreshHeldOutputs()` call removed | 6 red |
| cache clear removed | 1 red |
| hook subscription removed | 4 red |

**Merge:** correct. The apply and reject routes are signed-in routes inside `rateLimitDirective` and `clientIpLimiter.observe`, with one
shared outcome service. `ApiRoutesTree.scala` is 395 lines. V161 is the only new migration above main's V160.

### Phase 3: UI Review — FAIL

Table Output, change applied with Ctrl+J over the open board (seeded rows 500, 575, 640):

| Applied change | Panel after "Applied." | Leave and return, or reload |
|---|---|---|
| sort by amount, descending | still 500, 575, 640 | 640, 575, 500 |
| sort flipped from ascending to descending | still 500, 575, 640 | 640, 575, 500 |
| quick filter "west" | still all 3 rows, no filter shown | 1 row |
| column filter region = west | still all 3 rows | 1 row |
| column order, and pins from `[region]` to `[amount, region]` | order right; **server pins become `[amount]`** | stays `[amount]` |

The sort is also missed in the fullscreen view and on a phone. Applied from `/chat` and then opening the board, sort and filter are right.

Working, each over the open board, after leaving and returning, and after a reload: metric aggregation, label, unit, format and compare;
markdown; collection mapping; timeline sort; chart note. A same-title story keeps its size. One apply on an 8-panel board with 3 distinct
Outputs sends 3 Output reads. A stored browser copy of the SAME board is rewritten, also when the reload follows within a second.
The grid covers the lost response, the 409 and Undo.

Home open while the apply lands (the last column is what appears only after leaving Home and returning):

| Edit | Open Home | Still wrong until Home is reopened |
|---|---|---|
| dashboard rename, create, delete; panel delete | updated | nothing |
| panel rename | not updated | key number's name |
| Output unit and name | not updated | key number's unit |
| Output delete | not updated | the deleted Output's key number |
| pipeline rename | not updated | run timeline name |
| pipeline delete | not updated | its runs, key number and "got new data" line |
| source rename | shown nowhere on Home | nothing |

Panel, dashboard, Output-delete and pipeline-delete edits over the open board were all right at once and after a reload.

### Overall: FAIL

### Change Requests

1. **BLOCKS. An open table panel overwrites the applied pinned columns on the server.** Caused by this cycle's fix.
   - Steps: a table Output has `columnOrder [region, amount]`, `pinnedColumns [region]`. Apply `columnOrder [amount, region]`,
     `pinnedColumns [amount, region]` with Ctrl+J over its board.
   - Seen: right after the apply the page itself sends `PATCH /api/outputs/:id {"config":{"pinnedColumns":["amount"]}}`, and the server
     then holds `["amount"]`. Nobody touched the table. The same patch applied through main's own apply service, then opening the board,
     keeps both pins.
   - Cause: `useTablePersistedState.ts` keeps `pinnedCount` from its first mount. The re-read now changes `columnOrder` under a mounted
     table, and its reorder effect writes pins worked out from the old count.
   - Required: a config that arrives by the refresh must never cause a write. Test that no PATCH is sent and the server keeps both pins.
2. **BLOCKS. An applied table sort or filter does not show on the open dashboard.** Same defect as skeptic-final-2 CR1, for tables. "Sort
   this table by amount" answers "Applied." and nothing changes. On main the user came from the review page, so the board mounted fresh.
   - Cause: sort, filters and pins are read once. `usePanelSortFilter.ts` reseeds only when `output.id` changes;
     `useTableRows.ts` (`filters`, `defaultSort`) and `useTablePersistedState.ts` (`pinnedCount`) seed on mount. Their comments say this is
     right only because the component never sees a later config. This cycle made that untrue.
   - Required: when the refresh brings different saved sort, filter or pins, the panel adopts them and requests its rows with them.
     A refresh that does not change them must not reset what the reader is typing or has sorted, and must send nothing. If the fix
     remounts the table, check its unmount flush: a pending write must not go over the applied values.
   - Cover: sort, filter, pins; card, fullscreen and phone. Add the rows to `refresh-matrix.md`.
3. **Does not block alone; fix in the same pass. The panel's first read can restore the old config.** `useOutputMeta.ts`: the mount read
   does not take part in `latestRead`, so "only the newest read may update the panel" is not true. Driven with the first read held 9 s:
   the panel showed "New note", then went back to "Old note". It needs a very slow first read, and a reload clears it. LOW. Number the
   mount read too, for its failure path as well, and add a test.
4. **Does not block alone. Home does not follow an apply while it is open** (table above). MEDIUM. Different cause: `homeSummarySlice` and
   `useShelfContent` read on mount. This branch makes it reachable, because main's apply happened on another page. Nothing is lost and
   reopening Home fixes it, but a deleted pipeline and its numbers stay listed. Refresh the Home summary and shelf content, or record it
   as a known gap in `refresh-matrix.md`.

### Also on main, not this ticket

- **BUG, MEDIUM. A board left earlier shows the old config on a fresh page load.** Open the board, go to another board, wait until its
  browser copy is written, apply from `/chat` or over the other board, then load the first board's address: old note, and old again after
  a reload. Opening it inside the app is right. I got the same with main's own apply service and with an ordinary Output save, no card
  involved. So the executor's claim about another client's PATCH is fair, but too narrow: this tab's own edits do it too. Matrix cell 5
  passes only because its board was still the active one; design.md D8 states the limit correctly.

### Not driven

Cross-filter or chart selection during an apply (my click selected nothing), insight Outputs (no model calls), and a board shared with an
editor. The public viewer has no assistant, so nothing there can trigger the refresh.

### Critical Path

1 and 2 have one root: a mounted table treats its saved config as something read once. Fix them together, with 3 as a small addition. 4 can be
fixed or recorded. This is the last allowed cycle, so a person must decide whether to extend. My recommendation is one more short cycle
limited to these points. Merging as is would let an apply silently change the assistant's result on the server.

### Evidence

Probes and a screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2043/evidence/.concertino/scratch/HEL-2043/eval8/`
(`table`, `board`, `home` and `more` `.probe.spec.ts`, `lib.ts`, `T-sort-over.png`).
