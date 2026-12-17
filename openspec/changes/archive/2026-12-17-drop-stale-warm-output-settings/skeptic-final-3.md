## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed head: `e861b2ea0db969d4e4aa5d2b33b70ca57e2fcbad`. The worktree was clean apart from this report.
Review base, resolved live with `resolve-review-base.sh`: `043f27138` (exit 0). The branch contains it.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.

### What I verified (with evidence)

**1. The two merges from main left the change itself untouched.**
- I diffed the branch's own changes against two bases: `bc6eafd4b...436ac48e3` (the head that skeptic-final-2 CONFIRMed) and
  `043f27138...e861b2ea0` (this head). Both diffs exclude `openspec/` and `.claude/`, and I dropped the `index` lines.
  The two are **identical**. Diff files: `.concertino/scratch/HEL-2172/sk3-old.diff` and `sk3-new.diff`.
- `.claude/skills/helio-api-contract/SKILL.md`: the only line this branch changes is the `GET /api/dashboard-changes`
  entry (`settingsUpdatedAt`, required). That is unchanged.
- Inside the archive dir, the only changes since `436ac48e3` are the regenerated red files, `red-jest.json` (which replaces
  `red-jest.txt`), and the evaluation-3, evaluation-4 and skeptic-final-2 reports.

**2. The regenerated red evidence was written by the runner, and the runs were against main.**
- **The files carry the reporter's own bytes.** `red-e2e-{this-tab,elsewhere,draft}.txt` contain ESC bytes on 21, 21 and
  18 lines. They also have the list reporter's box-drawing rules and `✘` glyphs, and they start at "Running N tests". In
  `red-e2e-elsewhere.txt`, each failure's stack line (spec :37, :81, :101) matches the `showsNote(page, NEW, 30_000)`
  calls in the current spec file.
- **Each file points to traces that still exist.** The paths it names are under
  `.concertino/scratch/HEL-2172/flake/red-*-results/*/trace.zip`, and all 8 traces are present.
- **The traces prove the runs were against main, and this check does not depend on mtimes.** I unpacked all 8 traces.
  - Backend: each trace has 2 to 4 `dashboard-changes` response bodies with `dataUpdatedAt`. **None** has
    `settingsUpdatedAt`, so the backend was main's.
  - Frontend: the trace's network log shows the dev server serving `tabs/warm/*.ts` and `outputMetaCache.ts`, but **none**
    of this branch's new modules (`localOutputSettings`, `outputSettingsSaved`, `recordPatchSetOutputSettings`; 0 hits).
    So the frontend was main's.
  - The specs came from the branch, and that is correct for a red run.
- **The results:** this-tab has 3 failed and 1 passed (the unchanged-dashboard guard, which is meant to pass on main),
  elsewhere has 3 failed, and draft has 2 failed. Every failure expects "New note" and receives "SalesOld note…".
- **The disclosed breach.** The hand-typed `red-e2e-elsewhere.txt` and the classifier refusal that was retried in the
  same shape come from earlier rounds. The artifacts that breach produced are now replaced. The disclosure in the PR body
  is the orchestrator's job; this gate does not need to re-verify it.

**3. The hel2010 CI failure is independent of this PR, on both sides.**
- **Run 50102613357, read live with `gh run view`:** event `push`, branch `main`, headSha `4c6120fdb` (HEL-2179),
  conclusion `failure`. The failed jobs are exactly `e2e (14)` and `ci-complete`.
- **That run contains no HEL-2172 code.** `git merge-base --is-ancestor 030e9beed 4c6120fdb` exits 1.
- **It is the same failure.** `gh run view --log-failed` shows `✘ 52 … hel2010-source-warning-spacing.spec.ts:145:9 › HEL-2010
  warning spacing, desktop 1280px › source detail panel …` (31.7 s). That is the same title and the same 30 s timeout
  signature the PR failed on.
- **The PR does not touch what that spec exercises.** The spec covers source-detail warning spacing, and this PR changes
  no source, warning-spacing or layout file.
- **The brief already lists it.** Its C11 update of 2026-12-15 records two earlier main failures of this test.

**4. HEL-2176's undo change agrees with the archived design and specs.**
- **What HEL-2176 changed.** `4255c8995` adds an `("output","update")` undo arm. `PatchSetUndoRestorers.restoreOutputUpdate`
  calls `OutputService.restorePrior`, and the outcome now carries `resultingState` = the restored `OutputResponse`.
- **How this branch records it.** `recordOutputSettingsFromOutcomes(edits, null)` in `recordPatchSetOutputSettings.ts`
  records that per id, using the outcome's `updatedAt`. This is D4.3's "per-id when the response names it" branch, and
  D4.3 already allows either branch.
- **The draft Undo is unaffected.** It still goes through the `DraftRestore` / `pipelineDefinition` arm, which HEL-2176 did
  not touch. So tasks.md 1.4's statement that it always takes the floor is still accurate.
- **There is no bypass.** `git grep` finds only one client HTTP path for apply and undo, `patchSetService.ts`. HEL-2176's
  `useOnApplied.ts` dispatches the `undoPatchSet` thunk, which calls that service.
- **Running app:** I ran `hel2043-output-board.spec.ts` with `HELIO_REFRESH_MATRIX=1`. All 11 pass, including ":104
  output-update | Undo restores the Output's previous content on the panel, also after a reload".

**5. Each acceptance criterion is still met.** I re-read HEL-2172 live in Linear; the acceptance criteria are unchanged.
I ran all of these on this head:
- **Jest:** `npm --prefix frontend test --maxWorkers=3 --testPathPatterns='warmOutputSettings|outputMetaCache|localOutputSettings|outputSettingsWrites|refreshChangeSignals|tabs/warm/|patchSets|useOnApplied'`
  ran 42 suites and 328 tests. All pass. `npm ci` was run first.
- **Backend:** `nice -n 19 sbt -J-Xmx3g "testOnly *DashboardChangesRoutesSpec *PatchSetOutputUpdateUndoSpec
  *PatchSetApplyOutputRollbackReplaceSpec"`, on the lane DB with `DATABASE_URL` exported in the same command, reported
  `Tests: succeeded 24, failed 0`. That includes "GET /api/dashboard-changes settingsUpdatedAt (HEL-2172)".
- **Servers:** started with `start-servers.sh` (lane `DATABASE_URL` in the same command). `assert-phase servers` returned
  `PASS servers`.
- **Playwright:** 2 workers, `DEV_PORT=7604`, lane DB. The three hel2172 specs, `hel1392-remount-staleness` and
  `hel2043-output-board` gave 12 passed and 10 skipped. The 10 skips are the opt-in tests that the separate run in item 4
  covers.
  - *The steps show the new settings on first load:* this-tab :24, :39 and :55 pass.
  - *Another tab, another person, an agent:* elsewhere :22, :52 and :91 pass.
  - *A pipeline draft save and its Undo:* draft :44 and :61 pass.
  - *An unchanged dashboard opens from its stored copy:* this-tab :69 passes. It asserts that there is no panel-list
    request and no metadata request.
- **Cleanup:** the servers were stopped with `stop-servers.sh` (`STOPPED ports=7604,10511`).

**6. UI / design judgment.** This PR changes no component, style, token or layout file. The diff is services, caches, the
warm-copy rules, the backend, the schema, tests and docs. There is no new surface to judge against DESIGN.md.

**Gate-defect check.** None of the reports I read discloses unsound evidence mtimes, and none of my conclusions rests on
mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes
- The PR's CI on `e861b2ea0` had only just started when I checked (CodeQL pending). The merge gate must still see it green.
- Two notes from earlier rounds still stand. The draft-save write-through skips `normalizeOutput`. The
  `refreshListsForEdits` floor drops more copies than needed after an Output create.
