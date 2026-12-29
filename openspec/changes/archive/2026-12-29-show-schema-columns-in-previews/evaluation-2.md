## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Re-evaluation after main (98de750f1, HEL-2293) was merged in. Reviewed commit: f0785498ce70727bafd81635b83239eee668881d, against live base
98de750f1202b4d893c0a314d1971a1b2be92927, which is also `origin/main`. `evaluation-1.md` covers the change itself, which the merge did not alter.

### Phase 1: Spec Review — PASS
Issues: none.

- **Nothing of main is lost.** `origin/main` is an ancestor of the head, and the whole diff against it is 28 files: this ticket's own files plus the two
  extended tests. No other file differs from main.
- The three-way comparison the ticket asks for now also covers a Google Sheets source.

### Phase 2: Code Review — PASS
Issues: none.

**Conflict resolution, `useSourcePreview.ts`.** Against main the diff is only the two imports, the `rowHeaders` memo and the returned `headers`. All of HEL-2293
is there: the `drops` counter, `reportSourceReadCleared` after a good read and on `drop()`, the early `return` for an unsupported kind (no "cleared" report), and
the failure message left out when the settings changed during the read.

**Reconnect hint and column order together.** They share no state: the hint is driven by the read reports, the order by the rows and the saved schema. A failed
read sets `rows` to null, so no headers are computed while the hint shows. The extended notice test shows both at once with a loaded preview.

**New tests.**
- Google Sheets case: preview, schema and run, with a blank cell in the middle and one trimmed off the end. It uses five columns because a map of up to four keys keeps its filling order;
  the first, three-column form survived the mutation and was replaced. Raw log of the ordering mutation: 1 of 13 failed.
- Notice test: an existing case extended, not a new one. It fails if the page's order is removed (`mutations.md`, 1 of 22; I found no raw log for that run). The expected
  Zip, a10, a2 differs from the grid's natural sort, so the assertion can fail.
- The fixture's schema went from one full field to three names only. No case in the file relies on the type or nullable value.

**Gates at this head.** Lint, typecheck, format, build and jest records are REUSE (jest: root 1448, frontend 14386 passed). My own small run: the notice, source panel,
`columnOrder` and Twitch notice tests, 12 suites, 125 passed (`eval-jest-merge`).

**Full backend suite: exit 1, 2 of 16908 failed. I judge neither is caused by this change.**

| Test | Evidence |
| --- | --- |
| `WideRowRunSameHashSpec` R2, ratio 0.52, allowed 0.50 | It times a pivot run over a CSV source and `OutputRowReads`. The change touches neither: its edits are preview code, and `JsonFlattener` differs from main by one comment line. The same test measured 0.11 in the full run on 4d5bca6b4, which already had this change, and 0.08 alone on this head. In the failing run its neighbour, over ordinary names, swung from 100 to 840 ms between repeats of the same work, so the computer was noisy. |
| `SqlHostSeamSpec` mysql (c), BindException | It fails in the test's own `sameportPair`: it takes a free port on 127.0.0.2, then needs the same number on 127.0.0.1, where another process can hold it. It stops before any product code runs. Last changed in HEL-2088. |

Both passed on this same code in `backend-two-specs-alone` (13 passed), and every other test passed in the full run. HEL-2293's files are not on either path.

### Phase 3: UI Review — PASS
Issues: none.

No new running-app check. The merge changed nothing in this ticket's page code, and the one new combination (notice beside an ordered preview) is text and header order, which
jest shows through the real `SourceDetailPanel`. Layout of the notice is main's own, already reviewed there. The app check of `evaluation-1.md` still holds for the preview: its
code is the same. No server was started and no row was created.

### Overall: PASS

### Non-blocking Suggestions
- Both failing tests can fail any lane: `SqlHostSeamSpec.sameportPair` could retry with a new port, and R2's fallback allows little room on a busy computer. They belong with the unstable-test
  work, not in this change.
