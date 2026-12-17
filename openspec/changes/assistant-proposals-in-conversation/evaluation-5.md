## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed HEAD `c7cb212977c9c376b4872848921cd9bfc8a20a93`, base `b564d1517`. The diff since `7f7f0dd8e` touches no backend,
schema, fixture, helio-mcp or package file, so the cycle 3 backend run at `cbed67948` stands.

The three cycle 4 change requests are fixed. The verdict is FAIL because of two different defects, both reached by an ordinary
flow that no cycle had driven, mine included: applying the card from the quick launcher, on top of an open page.

### Phase 1: Spec Review — FAIL
- AC1 to AC5 hold for Part A as literally worded. The outcome record, the links and the apply-once behaviour are unchanged and green.
- The refresh rule in design D8 (a step edit refreshes "the pipeline page the app holds") is not true on the screen: change request 1.
- "No regressions to existing behaviour" fails: an unsaved layout change is discarded: change request 2.
- `refresh-matrix.md` gives a wrong reason for leaving `pipelineStep` out, and D8 omits one rule: change request 3 and LOW.
- Ticket scope and the workflow-state CONSTRAINTS are honoured in the diff.

### Phase 2: Code Review — FAIL
Gates, run by me in this cycle on the clean tree, all exit 0:
- 22 npm scripts (lint, format:check, typecheck and the 19 `check:*`) and the frontend build.
- jest: 134 suites / 1377 tests, and 1253 suites / 12745 tests.
- File lengths: no changed source file is over 400 lines (largest `ApiRoutesTree.scala`, 399).

Mutations (each restored; `git status` clean afterwards):

| Mutation | Default matrix cells |
|---|---|
| undo refresh removed, and `fresh` reduced to `isRecord` | 8 of 10 red. Green: `dashboard-update, late` (the declared guard) and `output-create, Undo toast` |
| the same, `output-create, Undo toast` repeated 5 times | 3 red, 2 green: the cell is an unreliable detector (change request 3) |
| listener disabled | `dashboard-update, late` red, so the guard can fail |
| listener upserts only dashboards the store lacks | probe Q2 below keeps the drag: this proves the cause of change request 2 |

### Phase 3: UI Review — FAIL
e2e: hel2043 (all five specs) and hel2042 at 2 workers: 65 passed, 0 failed, 53 skipped. All 53 skips carry the opt-in reason.
The card specs cover 390 and 1280 px in both themes. The matrix and my probes are 1280 px light only.

**Cycle 4 probes, re-run unchanged: all correct now.** C, C2, C3, T (second tab), R (dashboard created during the reconcile stays
listed and selected), U (pipeline, data source and dashboard rename, pipeline create). D: deletes disappear; Undo is still offered
and refused.

**New probes**

| Probe | Result |
|---|---|
| Q1 step update / delete / create applied from the quick launcher over its own pipeline page | WRONG, all three: server and store have the new steps, the page keeps the old ones, with no notice |
| S1 step edit applied, page opened, Undo from the toast | WRONG, all three: "Undone.", the page keeps the applied steps |
| S2 step edit answered late with the page open | WRONG, all three |
| V1, V2, V3 edit and save from that stale page (or with a draft already open) | Safe: refused with "This pipeline changed since you started editing"; nothing overwritten |
| Q2 drag a panel, open the launcher (Ctrl+J), apply an edit to a panel on that dashboard | WRONG: the drag is discarded, "Unsaved changes" disappears, the server never gets it |
| L1 the same with a late answer | WRONG, same cause |
| L3 pending drag, unrelated pipeline rename lands; L2/L4 pending drag, then Undo of a pipeline or panel edit | ok, the drag survives |
| W1 unsaved pipeline draft, unrelated apply lands | ok, the draft survives |
| P1, P2 delete the open or last-viewed pipeline, then open another in the app | ok: "We couldn't find this pipeline", and the next pipeline loads |
| P3 Undo a pipeline create on its own page, then open another | ok, same |
| N one patch with pipeline delete, source delete and create, Output delete, panel delete, applied in a second tab | ok on all four screens (these were n/d cells) |
| K client clock 5 min behind / 5 min ahead | behind: ok. Ahead: the dashboard keeps the old title (LOW) |
| Q3 card link clicked inside the launcher | navigates, but the launcher stays open over the destination (LOW) |

### Answers to the orchestrator's questions
- **Deleting the loaded pipeline, or undoing its create on its page:** the 404 gives a sensible not-found page and does not block the next pipeline.
- **Unsaved work:** a pipeline draft survives. A pending layout change does not (change request 2).
- **`TAB_STARTED_AT`:** wrong only when the client clock runs ahead, another tab applied, and this tab had never loaded the conversation. LOW.
- **Matrix rows:** 6 kinds x 3 ops is the complete set by the schema, but the three `pipelineStep` rows were left undriven and are the ones that fail. The missing COLUMN is "applied from the quick launcher over the open page". The expected values in the driven rows are right.
- **Task 5.5 and D8:** 5.5 reads correctly, and D8's mid-sentence insertion is gone.

### Overall: FAIL

### Change Requests
1. **BUG, MEDIUM. A step edit, or its Undo, does not show on the open pipeline page.** `refreshListsForEdits.ts` re-fetches the
   steps into the store, but the page copies them into local state once (`usePipelineStepsSeed.ts`, `!stepsInitialized`), so the
   screen never follows. With no draft, the page should adopt the new definition (the route `usePipelineDraftAdopt` / "Reload the
   saved pipeline" already takes) and re-run analyze. With a draft open, keep the draft and show the existing "This pipeline
   changed since you started editing" notice. Prove it on the page for update, delete and create, after apply and after Undo.
2. **BUG, MEDIUM OR ABOVE (silent loss of the user's work). Applying discards a pending layout change.** In
   `proposalOutcomeListeners.ts`, `dashboardUpserted(found)` replaces the stored layout of a linked dashboard that has unsaved
   changes. Keep the local layout and its `layoutVersion` while one is pending (`keepLocalLayout` in `dashboardsSliceHelpers.ts`
   is the existing rule) and still take the new name and appearance. Do not simply skip known dashboards: a rename must still
   arrive. Add a red-first test: drag, apply from the launcher, drag still pending, then saved.
3. **LOW, do it with the two above. Matrix and its test.** (a) `refresh-matrix.md` says step edits need no driving because the
   page loads the pipeline each time it is opened; that is false when the page is already open. Drive the three `pipelineStep`
   rows and add a "from the launcher, over the open page" column. (b) In `hel2043-refresh-matrix.spec.ts`, the Undo-toast test
   clicks Undo without first checking the applied state, so an "absent" check can pass before the page has rendered. Assert
   `prep.applied` first, then show `output-create` red on every repeat under the mutation.

### Does this block the ticket?
No acceptance criterion fails as literally worded. I still treat 1 and 2 as blocking. The ticket put Apply on top of live pages;
from the base code, the old hand-off navigated to a separate review page first (I read this, I did not run the base). So 2 loses
work, and 1 shows a pipeline that is not the saved one. Change request 3 alone would not block.

### Leftovers
- **BUG:** none beyond change requests 1 and 2.
- **MEDIUM OR ABOVE:** none.
- **LOW:**
  - A client clock ahead of the server misses a second-tab apply (K).
  - The launcher stays open over the page its card link opens (Q3).
  - Undo is offered for deletes and Output updates that the server always refuses, with developer wording (known, cycle 4).
  - The palette keeps a recent entry for a deleted dashboard (known; I did not re-check it).
  - D8's freshness list omits the "applied after this tab started" rule, and says a first load is never fresh, which contradicts the code and `refresh-matrix.md`.
  - Reindentation in D2, D2a, D4 and D8 nested some paragraphs under the wrong bullet.

### Critical Path (cycle 5 of 5)
Both fixes are frontend only and narrow: the page adopting a definition changed outside it, and one reducer path keeping a pending
layout. No server, schema or outcome-record work is open.

**Recommendation for the human:** grant one more short execution cycle limited to the three change requests, with probes Q1, S1
and Q2 as the acceptance test. If the run must end here instead, fix 2 before merging because it loses work. Change request 1 could
then become a tracked bug, since saving from the stale page is refused safely.

### Evidence notes
- Probe specs: main checkout `.concertino/scratch/HEL-2043/eval-probe/cycle{4,5,5b,5c}.probe.spec.ts`; e2e JSON: `eval5-e2e.json` beside that folder. The results are restated above because scratch is not durable.
- The first 5b run failed 4 of 6 through mistakes in my probes (wrong button name, a drag that collided). They were corrected and re-run; only corrected results are reported.
- My out-of-tree probe config wrote `test-results/.last-run.json` into the main checkout. It does not show in `git status` there; I left it in place.
- Servers stopped, ports 7475 and 10382 free, test users removed by the suite's exact-id cleanup, no real model calls.
