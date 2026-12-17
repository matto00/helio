## Evaluation Report — Cycle 3 (evaluation-4.md)

Head under review: `45983ff78de6a00fd0689327a0756b0e51c31957`.
Changes since evaluation-3 (PASS at `436ac48e3`):
- `0efa8fa08` regenerated the red evidence.
- Two merges of origin/main: `d9efc0672` (HEL-2176 4255c8995, HEL-2179 4c6120fdb, HEL-1026 adf06228a) and `45983ff78`
  (HEL-2178 043f27138).

The review base was resolved live: `043f27138`. The branch contains origin/main.

Outside openspec, the branch's own diff against the new base is **identical** to the diff evaluation-3 passed, once
blob-index lines are ignored. Both merges were clean and changed no HEL-2172 file.

### Phase 1: Spec Review — PASS

**(a) The regenerated red evidence is runner-written and red on main.**

The three red-e2e files:
- **They look like real reporter output.** They have the Playwright list reporter's shape and keep their raw ESC
  sequences: 21, 21 and 18 lines carry `\x1b`. They show the list reporter's own repaint duplicates ("1 passed (2.5m)"
  twice in this-tab, "2 failed" twice in draft). Hand-typed text would not contain these.
- **Nothing is added to them.** There is no added header; the files start at "Running N tests using 1 worker".
- **Results:**
  - this-tab: 3 failed and 1 passed. The passing test is the unchanged-dashboard guard, which passes by design.
  - elsewhere: 3 failed.
  - draft: 2 failed.
- **Each failure shows the bug.** Every one is `toContainText` with "New note" expected and the card showing
  "SalesOld note…".
- **Note on the draft file:** the draft Undo test fails at its first `showsNote(NEW)`, before it reaches the Undo. That is
  expected on main, where the save itself is already stale. So that file proves red for the save, not for the Undo.

`red-jest.json` is jest's own `--json --outputFile` object (keys `numFailedTestSuites` … `wasInterrupted`):
- `success: false`, with 4 suites and 4 failed.
- The 4 suites fail to compile with TS2305 or TS2307. The paths sit under the detached `red-jest-01b9e1da6` checkout,
  which matches the red commit.

`red-backend-at-01b9e1da6.txt` is unchanged since cycle 2, where I accepted it.

The detached worktrees that produced these files have been removed (`git worktree list` shows only the lane).

**A correction to my own cycle-1 report.** evaluation-1 accepted the old e2e red files as "runner stdout plus labelled
header lines, with ESC bytes stripped". It also read the executor's classifier denial as a likely disclosed correction.
Both were wrong:
- The owner has since found that `red-e2e-elsewhere.txt` was hand-typed.
- The refused write had been retried once in the same shape, which breaches the brief.
- I should have treated the missing ESC bytes as a sign of retyping, not as a cosmetic difference.

The replacement in `0efa8fa08` fixes the artifacts, and the breach is on record with the owner. Nothing more is asked of
this PR.

Cycle-2 findings and C1–C3 are unchanged. The remaining gaps in tasks 1.6b and 1.7 stand as accepted in evaluation-2.

### Phase 2: Code Review — PASS

**Overlap with the merged changes.** No merged commit touches a HEL-2172 file: no `patchSetService.ts`,
`recordPatchSetOutputSettings.ts`, `refreshListsForEdits.ts`, `outputService.ts`, `draftSaveService.ts`,
`outputMetaCache.ts` or `warm/*`.
- HEL-2179's `useOnApplied.ts` still undoes through the `undoPatchSet` thunk, which calls the service, which records the
  save. So this change's registry write still happens.
- HEL-2176 changes the **undo of an Output update**. It now goes through `OutputService.restorePrior` →
  `OutputRepository.updateOwned`, which sets `updated_at = now` (OutputRepository.scala:243-245). The undo outcome now
  carries the restored Output. I probed this live with an evaluator scratch spec on the lane servers (output below).
  Production therefore takes D4.3's **per-id** branch for this undo and no longer falls back to the floor. The signal also
  moves forward. This is consistent with the design and strengthens it. A draft Undo still takes the floor, as recorded
  in cycle 2.

  ```
  apply.updatedAt=…55.803780Z signalAfterApply=…55.803780Z
  undo.status=restored undo.id=<chart id> undo.updatedAt=…55.909286Z undo.annotation="Old note"
  signalAfterUndo=…55.909286Z
  ```

**Gates on the head:**
- **Root lint** fails only on the 24 errors in the gitignored rendered `scripts/concertino/**/*.cjs`; no other file is
  listed.
- **The other pre-commit steps** each pass when run by hand.
- **`npm test` in 3 shards:** root 134 suites; frontend 1323 suites and 13369 tests. All pass.
- **`npm --prefix frontend run build`:** exit 0.
- **Backend:** `nice -n 19 sbt -J-Xmx3g "Test/compile" "testOnly …DashboardChangesRoutesSpec
  …PanelOutputStandingRoutesSpec *PatchSetOutputUpdateUndoSpec *PatchSetApplyOutputRollbackReplaceSpec"` passes 4 suites
  and 35 tests. Those are this change's specs plus HEL-2176's undo specs, compiled together. I did not run the full
  `sbt testFull` locally; CI runs it.

**(b) The hel2010 flake investigation holds on both sides.** I spot-checked it myself:
- **Main CI log** (`main-fail-e2e14.log`): `e2e (14)`, test 52, `hel2010-source-warning-spacing.spec.ts:145:9 … desktop
  1280px`, "Test timeout of 30000ms exceeded" followed by `apiRequestContext.delete: Target page, context or browser has
  been closed`. That is the same signature as the PR log `ci-e2e14.log` (test 43, same title, same timeout).
- **The main run really is main.** `gh run view 50102613357`: event `push`, branch `main`, headSha
  `4c6120fdb31ef336a3bb71705ad540c90bea5022`, conclusion `failure`, job `e2e (14)` failure. And
  `git merge-base --is-ancestor 030e9beed 4c6120fdb` is false, so that run has no HEL-2172 code.
- **The PR run is the PR.** Run 50068108929 is on this branch (headSha 42d8edea0), conclusion `failure`.
- **The traces agree.** I rebuilt the `/api` request multisets from the 12 trace.zip files (`pr-trace-results` and
  `base-run1-results`) myself, independent of the executor's `requests-*.txt`. They are identical, with 0
  `dashboard-changes` and 0 `/api/outputs` requests on either side.
- **The brief already lists this test.** Its C11 update of 2026-12-15 names `hel2010-source-warning-spacing:145 desktop
  1280px` as having failed twice on main: one rerun, and do not fix it in an unrelated PR.

The conclusion, that the failure is independent of this PR, is supported.

### Phase 3: UI Review — PASS

The servers were started with `start-servers.sh`, with the lane DATABASE_URL in the same command, and `assert-phase`
reported PASS. They were stopped with `stop-servers.sh` (`STOPPED ports=7604,10511`).

**Playwright: 14 of 14 pass.** The specs:
- `hel2172-warm-output-settings-this-tab`, `-elsewhere` and `-draft`
- `hel1392-remount-staleness` (both themes)
- `hel2179-partial-undo-message` and `hel2043-output-board`: the merged undo and Output work, checked alongside this
  change

**My real-click live checks still pass:**
- A save in this tab, then a sidebar click to A, shows the new note.
- A save in another tab, then a reload, then a tab click to A, shows the new note.
- The unchanged dashboard logs `panel-list=[] meta=[]`.
- The new undo wire probe passes.

The scratch specs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2172/eval/`.

### Overall: PASS

### Notes
- The lane DB has 0 `hel2172%` users after the runs.
- The worktree's only change is this report. The orchestrator commits it.
- The non-blocking suggestions from evaluation-2 still stand: normalize the draft-save write-through, and restamp the
  generation on an equal `updatedAt` seed.
