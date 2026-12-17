## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 5a66212aa6281d9f3bae1a3940e9a4f8f77abdb0 against base 9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1
(resolved live with resolve-review-base.sh). Commits: 450ded7d7 (red), 96e648390 (fix), 5a66212aa (e2e + handoff).

### Phase 1: Spec Review — FAIL

- AC1 (a test reproduces the raw message on main and fails before the fix): met in substance. I re-ran the five red
  jest files myself in a `git worktree add --detach` copy at 450ded7d7 (red tests on unchanged product code):
  5 suites failed, 6 tests failed, 16 passed, with the same messages as red-jest.txt (`"edit 0: no undo path for
  target.kind 'output' op 'update'"`, `{"label": "Undo", ...}` on the delete set, TS2307 for the two new modules). I did
  not re-run the red sbt step. The throwaway worktree was removed.
- AC2 (Undo restores or is clearly unavailable): met. Output `update` restores (backend arm + Phase-1 check); Output
  `delete` is refused as unrecoverable on the server and the UI does not offer Undo for it ("Applied. Undo isn't
  available: removing an Output can't be undone."). The hel2043 e2e suites confirm both (see Phase 3).
- AC3 (no user-facing internal kinds): met. Both catch-all strings are replaced, `undoRefusalText` strips or falls back,
  and both Undo surfaces route through it. `git grep "no undo path"` now matches only tests and openspec docs.
- Tasks: all items are marked done and match the diff, with one exception (finding 2 below).
- Scope: the diff stays in scope. The only assistant file touched is `useOnApplied.ts`, and none of HEL-1875's files
  are touched. No migration and no schema/contract change.
- Spec deltas match the implemented behaviour, and `check:openspec` / `check:spec-structure` pass.
- CONSTRAINTS (workflow-state.md):
  - C1 honoured: the conflict reason names `output <id>`, and an undoRefusalText jest case covers the fallback.
  - C2 honoured: `LONG_TOAST_DURATION_MS` (12000) is exported from undoToast.ts and reused by appliedToast.ts.
  - C3 honoured: `outputService: OutputService = null` comes after `draftRestore`.
  - **C4 NOT honoured: the red evidence rule** (finding 1).

**Finding 1 (C4 / driver brief, red evidence).** The driver brief requires "the raw runner output of the red run
(verbatim stdout saved with Write), not a condensed summary", "never retype runner output by hand", and an escalation
if a verbatim save would need a forbidden redirect. Neither committed file meets that:
- `red-sbt.txt` says it is "filtered only to drop Flyway/embedded-Postgres/logback boot lines (grep -v)".
- `red-jest.txt` drops stack frames, blank lines, ANSI codes and the DOM dump. It also contains text that is not runner
  output at all: `... (jsdom DOM dump trimmed)` and `> 133 |       ).toBe(true);   (looking for the toast "Couldn't undo
  this change. Try again.")`.
- The executor says the files were retyped. Per its own note, `grep -v` was applied to a test run, which conflicts
  with the brief's "No shell pipes or redirects on test runs".

My independent re-run shows the jest content is truthful. The issue is that the artifact is not what the owner rule
requires, and the rule exists because a hand-edited artifact cannot be told apart from a fabricated one.

**Finding 2 (design D3, minor).** D3 says "A comment on both sides names the other file". `undoSupport.ts` names
`PatchSetUndoService.scala`. Nothing under `backend/` names `undoSupport.ts`: `git grep -n undoSupport -- backend`
returns zero hits. The design names this cross-reference as the mitigation for the "client list drifts from server
arms" risk.

### Phase 2: Code Review — PASS (with the Phase 1 items above)

Gates I ran myself in WORKTREE_PATH, after `cd frontend && nice -n 19 npm ci`:
- `npm run lint` (root `eslint .`): 24 errors, all in the gitignored rendered `scripts/concertino/**/*.cjs` (9 files,
  none tracked, none in this diff). This confirms the executor's `-n` claim. `npx eslint --max-warnings=0` on every
  changed .ts/.tsx file is clean.
- Every other pre-commit hook step passes: repo-integrity, typecheck, e2e-types, helio-mcp-types, format:check,
  schemas, spec-structure, openspec (+selftest), ci-complete-needs, dependabot (+selftest), cloud-run-cpu (+selftest),
  scala-quality, test-temp-dir-hygiene (+selftest), e2e-evidence-paths (+selftest), e2e-user-cleanup (+selftest,
  core selftest), e2e-guard-boot-wait (+selftest), prune-orphan-conversations selftest, no-credential-leak (+selftest),
  eslint-ts-rules (+selftest), api-url-guard (+selftest), tokens (+selftest) and e2e-shard selftest.
- `npm test` (full: root jest + full frontend jest, 3 workers, lane DB): root 134/134 suites, 1382/1382 tests; frontend
  1315/1315 suites, 13295/13295 tests. This covers the gap the orchestrator flagged (the suite was not re-run after the
  sessionResetGuard fix).
- `npm --prefix frontend run build`: passes.
- Backend (`nice -n 19 sbt -J-Xmx3g`, testOnly shards):
  - `com.helio.services.patchsets.*`: 515/515 tests, 59 suites.
  - `com.helio.api.routes.patchsets.*` + `services.pipelines.Output*` + `LegacyOutput*`: 302 passed, 0 failed,
    1 canceled (pre-existing assume).
  - `OutputRoutesSpec`, `OutputWriteGrantPatchSetRlsSpec`, `OutputRoutesPatchAndRowsSpec`,
    `OutputRepositoryRequiredSpec`, `Hel914Ac1EndToEndSpec`, `OutputInsightRoutesSpec`, `com.helio.api.ApiRoutes*`:
    280/280.
  - A full `testFull` was not run (it does not fit the 600 s tool limit). The shards cover every file the diff touches
    and every spec that constructs `PatchSetUndoService` or calls the changed rollback/update paths.
- Skipped hooks (CON-185): all three commits used `git commit -n`, and each commit message discloses it and why. The
  red commit's reason (tests red by design) is legitimate. The other two rest on the CON-313 root-eslint failure,
  which is verified above.

Code review:
- Correctness:
  - `OutputRestore.restorePrior` writes name and config through `updateOwned`, which REPLACES the config column
    (OutputRepository.scala:245), so D1a's whole-config replace holds. It keeps the HEL-1882 write-access check and the
    revoked-access recover.
  - The Phase-1 check compares live name + `findConfigById` against the journaled `resultingState`. That state is built
    from the same `findConfigById` result after the forward write (PatchSetApplyForward.scala:104-106), so a
    non-edited Output compares equal.
- DRY: the duplicated "Applied." toast is merged into `appliedToast.ts`, and the long-toast constant is shared.
- File sizes (CONTRIBUTING ~400): OutputService.scala 396, PatchSetApplyRollback.scala 392, PatchSetUndoConflictCheck
  316, PatchSetUndoService 239, PatchSetUndoRestorers 215, patchSetsSlice.ts 379, PatchSetReviewPage.tsx 280,
  hel2043-refresh-matrix.spec.ts 211, hel2043-matrix-rows.ts 262. Nothing created or grown past 400; dashboardsSlice.ts
  is untouched.
- Type safety: the `= null` defaults follow the existing `draftRestore` precedent (C3), and the null arm returns a Left
  instead of crashing. `as never` / `as unknown as` appear in test fixtures only.
- Tests:
  - The new ScalaTest specs assert stored-config equality, including the removal of an added key, and cover
    edited-since (name and config), removed-since, non-owner NotFound and Output delete.
  - The jest tests cover both surfaces and the per-builder refusal shapes.
- After the red commit, two jest expectations changed from "the Output" to "The Output". This matches design D4
  ("first letter capitalised"), so the red expectation was wrong against the design, not loosened to fit the
  implementation.
- No dead imports. `UpdateOutputRequest`/`OutputConfigWritePolicy` were removed from PatchSetApplyRollback.

### Phase 3: UI Review — PASS

- Servers: started with `start-servers.sh` on 7608/10515, with `DATABASE_URL=jdbc:postgresql://localhost:5432/
  helio_hel2176?user=$USER` and `DB_USER` exported in the same command. `assert-phase.sh servers` printed PASS. I
  confirmed `e2e/support/db.cjs` strips `jdbc:` and reads only the process env.
- `DEV_PORT=7608 BACKEND_PORT=10515 HELIO_REFRESH_MATRIX=1 npx playwright test e2e/hel2043-refresh-matrix.spec.ts
  e2e/hel2043-output-board.spec.ts e2e/hel2043-open-page.spec.ts --workers=2`, all three files in full: **107 passed,
  1 skipped (an in-spec `test.skip` matrix filter), 0 failed**, 8.9 min. 108 throwaway users were cleaned up. This is
  the full matrix re-run the orchestrator flagged as missing. It ran against the StrictMode dev server and covers:
  - output-update undo from the toast and from the conversation (restores);
  - output-delete with no Undo and the plain "Undo isn't available" text, on both surfaces;
  - the output board's "Old note" after Undo and after a reload;
  - the open-page rows.
- I viewed the executor's screenshots (screenshot-output-delete-applied.png, screenshot-output-update-undone.png). They
  show the plain no-Undo toast and "Undone." with the restored Output name. I cite them as corroboration only: the
  e2e run above is the load-bearing evidence.
- The only UI change is toast text and action presence through the shared toast component. No new styles or tokens,
  so no breakpoint exposure. I did not drive the shared Playwright MCP browser through a seeded conversation.
- Servers stopped with `stop-servers.sh` (STOPPED ports=7608,10515). No process is left in the worktree.

### Overall: FAIL

### Change Requests
1. **Replace the red evidence with verbatim runner output (C4 / driver brief "Red evidence").**
   - In a throwaway `git worktree add --detach <main checkout>/.concertino/scratch/HEL-2176/red-rerun 450ded7d7`
     (install with `npm ci`), re-run exactly the two red commands recorded at the top of `red-sbt.txt` and
     `red-jest.txt`, with no `grep`, no pipe and no redirect.
   - Save each command's COMPLETE stdout unchanged with Write into `red-sbt.txt` / `red-jest.txt`: no dropped lines, no
     "trimmed" markers, no added annotations such as `(looking for the toast ...)`.
   - A short header naming the command, the commit and the date may come before a clear delimiter. Everything after the
     delimiter must be byte-for-byte runner output.
   - Remove the worktree afterwards.
   - If the sbt output is too large to save with Write, or a verbatim save needs a redirect the brief forbids, raise
     the escalation the brief prescribes. Do not condense again.
   - State in the PR body that the red artifacts were regenerated from 450ded7d7 after the fact, and that the original
     red commit order is unchanged.
2. **Add the backend half of the D3 cross-reference.** At the `restoreOne` match in
   `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoService.scala` (around line 114), add a one-line
   comment saying the supported `(kind, op)` pairs are mirrored in
   `frontend/src/features/patchSets/undoSupport.ts` and must change together.

### Non-blocking Suggestions
- `OutputService.update`'s `RestorePriorStored` normalise branch (OutputService.scala:244) no longer has a production
  caller, because the rollback now uses `restorePrior`. Only `OutputRoutesSpec` and `PatchSetUndoDeadOutputKeysSpec`
  still exercise it. Consider whether that branch and its comment still describe a live path, or note it for a
  later cleanup.
- The `UNDOABLE` set in `undoSupport.test.ts` is a copy of the production list, so the "classifies every pair" test
  mainly guards the kind count. A seam test (e.g. a ScalaTest that lists `restoreOne`'s arms, or a shared fixture)
  would catch real drift better.
- The three screenshots are gitignored and untracked, so they are lost at worktree cleanup. If the PR cites them,
  persist them with `persist-evidence.sh` first.
- Already raised by the planner as follow-up triage: a 200 undo whose edit is `failed` (for example the null-service
  arm) still toasts "Undone.".
