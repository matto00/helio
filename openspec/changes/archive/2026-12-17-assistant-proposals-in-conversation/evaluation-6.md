## Evaluation Report — Cycle 6 (evaluation-6.md)

Reviewed commit: `40efba75815dac529a0d91fea7df41e49704af01`. Live base: `8b0f7e2bcdfda44b4af183b98aa052fcf6d77c5c`.

All three change requests of cycle 5 are fixed for the sequences they named. One new defect blocks: pressing **Discard** on a draft
that an assistant apply has made stale puts the open pipeline page back on the old step, and removes the notice.

### Phase 1: Spec Review — FAIL
- design.md D8 says a stale draft is refused "until Reload the saved pipeline re-bases the draft". Discard is a second way out of that
  state. It neither adopts the saved definition nor keeps the notice (change request 1).
- `refresh-matrix.md` has three false statements (change request 2).
- The V159 to V161 renumbering is a pure rename (0 content lines). No live code mentions V159. D1 and tasks 1.1/3.1 explain it.

### Phase 2: Code Review — PASS
- Fresh gate runs, nothing redirected:
  - 22 npm scripts (lint, format:check, typecheck and 19 `check:*`) and the frontend build: all exit 0.
  - Full jest: 1377 root tests and 12805 frontend tests passed, 0 failed.
- Backend, fresh `testOnly` run: 43 suites, 405 tests, 0 failed, 0 cancelled. It covers the proposal outcome, RLS guard, outcome RLS,
  owner-FK (V119) and migration specs. The full backend suite was NOT run in this cycle; the last full run was cycle 3. CI covers the rest.
- Longest changed source file: 399 lines (`ApiRoutesTree.scala`).
- Mutations, applied together and restored:
  - Removing `withPendingLayoutKept` from the outcome listener, the `hasPendingLayout` guard in `useStoredLayoutRepair`, and the
    `fetchPanels` overlay each turned its own jest case red.
  - Removing the `pipelineDefinitionChangedOutside` dispatch turned none of the 10 jest suites I selected red. The default
    over-the-open-page e2e cells are what should catch it; I did not run them under that mutation.

### Phase 3: UI Review — FAIL
e2e, hel2043 and hel2042, 2 workers: 73 passed, 0 failed, 77 skipped. Every skip is the opt-in grid and states its reason.

| Probe in the running app | Result |
|---|---|
| Q1, S1, S2 (step update, delete, create; apply, late answer, Undo) | Correct: page, store and server agree |
| V1, V2, V3 | Correct: no overwrite; V3 shows the notice as soon as the apply lands |
| Q2, L1 (pending drag, panel edit, auto-save) | Correct: the drag stays and is saved |
| U (3 renames and a create), T, R, C, C2, C3, D | Correct, as in cycle 5 |
| Drag, then apply rename / delete / create then Undo, Save now | Saved; same after a reload; no overlap |
| Drag, then apply create / delete then Undo, Save now | Not saved, and the "was not saved" message is shown |
| Selected step and its editor when a change is adopted | Step 2 stays selected and open |
| Own save, own Undo, then an unrelated apply over a draft | No false notice |
| Staged title, flush in flight during the refetch, then a board switch | Correct on screen and on the server |
| Source settings form open with a typed value, rename lands, save; then Undo | Form and value kept; only `{"config":{"rowCap":3000}}` sent; correct |
| **Draft open, step edit lands, Discard** | **Wrong: change request 1** |
| **Apply lands while a draft save is in flight** | **Missed until the next save: LOW, change request 1 covers it** |

`useStoredLayoutRepair` after a pending change clears: proven by its jest case (waits, then repairs exactly once), not driven live.

### Overall: FAIL

### Change Requests

1. **BUG, MEDIUM. Discard on a draft made stale by the assistant leaves the old definition on screen with no warning.**
   - Steps (probe M5): open a pipeline with a filter `n >= 11`, make a draft edit, apply a patch from the launcher that sets 77. The
     notice "This pipeline changed since you started editing" appears. Press Discard.
   - Result: the page shows `n ≥ 11`, the notice is gone and there is no draft. The server has 77. It is unchanged 15 s later. Pressing
     Run pipeline runs 77 while the page still shows 11. The next edit and save is refused, so nothing is overwritten.
   - Same sequence without the assistant (probe M6: another client edits the step, the save is refused, Discard): the notice and
     "Reload the saved pipeline" STAY on screen. So this is worse than the existing behaviour, and cycle 6's `markStale` introduces it:
     `usePipelineDraft.discard` clears `staleRestored`, and for this route nothing else holds the notice.
   - Why it blocks: it is the cycle 5 defect (old step on the open page, no notice), and Discard sits in the same header as the notice.
   - Fix: when a draft that `syncWithSaved` flagged stale is discarded, adopt the saved definition (the same `adoptDefinition` route), or
     at the least keep the stale notice. Cover the desktop header, `MobilePipelineActions` and the "Discard draft and undo" path. Note
     that `syncWithSaved` reads `draft.overlayRef`, which may still hold the old overlay if it is called in the same tick as `discard`.
   - In the same change, close the in-flight case (probe M1): `usePipelineDetailSaveWiring` advances `seenSeq` before calling
     `syncWithSaved`, which returns early while `draftSaveInFlightRef` is set. With the save's answer held for 7 s, an apply in that
     window was missed: page 11, server 77, no notice. The next save was refused with the notice and nothing was lost. The real window is
     short, so alone this is LOW. Run the sync again when the save settles.
   - Tests: an e2e cell "draft open, step-update lands, Discard shows the applied step" and a jest case for the in-flight save, both red
     first.

2. **Documentation and test truth (small, same round).**
   - `e2e/support/hel2043-matrix-steps.ts`, row `step-delete`: the comment says the server refuses to undo a step delete, and the row has
     `undone: null`. The server DOES undo it ("Undone.", the limit step is back; probes S1 and Q1). The two undo cells then assert that
     `first 33` is absent right after the Undo, so they can pass only before the refetch restores it. Set
     `undone: { present: ["first 33"] }` and correct the "ok" cells in `refresh-matrix.md`.
   - `refresh-matrix.md`, panel rename row: "the staged edit of a deleted panel goes with the panel (... no error)" is false. The flush
     answers 404 and shows "Failed to save panel changes." (see leftovers).
   - `refresh-matrix.md`, "Not driven" paragraph: the appearance popover does NOT send a PATCH on change. It holds a draft until Save, and
     a dashboard refresh closes it and drops the pick (probe F1). The source settings sentence is correct; I drove it.

### Leftovers (none blocks; no ticket filed)

**BUG, predates this ticket**
- A staged title on a panel that is then deleted makes `POST /api/panels/updateBatch` answer 404 for the WHOLE batch. A staged edit on
  another panel is then never saved (the error toast does show). It is identical with the page's own Delete and no assistant (O3), and
  when another client deletes the panel (O2). Cause: `deletePanel.fulfilled` and the refetch leave the entry in `pendingPanelUpdates`.

**LOW**
- The appearance popover closes and drops an unsaved pick when a dashboard refresh lands. The page's own layout save does the same (F2),
  so it predates this ticket.
- Apply then Undo under an open draft: the saved steps are back to what the draft was made from, but the notice stays until Reload or
  Discard (M7). Cautious, not wrong.
- A roots-only change is not noticed by `syncWithSaved`, because `definitionMatchesBase` compares steps and Outputs only. Read, not driven.
- `refresh-matrix.md` title still says "cycle 5".
- Unchanged from cycle 5: a client clock ahead of the server misses a second-tab apply; the launcher stays open over the page its link
  opens; Undo is offered for deletes and Output updates that the server refuses, with developer wording; the palette keeps a recent entry
  for a deleted dashboard.

### Critical Path (final granted cycle)
1. Make Discard on an assistant-staled draft show the saved definition. This is the only product defect that blocks.
2. Run the missed sync when an in-flight save settles.
3. Correct the `step-delete` row and the three sentences in `refresh-matrix.md`.

**Recommendation for the human:** grant one more short round limited to these items. The change is local to the draft hooks, and
everything else asked for in cycle 6 holds. The alternative is to accept the defect knowingly: no data is lost and reopening the page
corrects it, but until then a reader can run a pipeline that differs from the one on screen. A re-check needs only probes M1 and M5, V3,
the pipeline-page jest suites and the hel2043 e2e specs, not a full evaluation.

### Evidence notes
- Probe specs: `/home/matt/Development/helio/.concertino/scratch/HEL-2043/eval-probe/` (`cycle6.probe.spec.ts` is new). e2e result:
  `eval6-e2e.json` in the parent directory. These are scratch files and are not persisted; the observed values are quoted above.
- Several of my first probe attempts failed on my own selectors, imports and route patterns. They were corrected and rerun, and only the
  corrected runs are cited.
- Servers stopped, ports 7475 and 10382 free, throwaway users deleted by the recorded-id teardown, worktree clean except this report.
