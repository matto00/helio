## Standing Constraints

- [C1] Never read, print, copy or source any `.env` file (`scripts/concertino/.concertino.env` may be read by scripts only, never printed); no env-dumping commands.
- [C2] Quoted heredocs only (`<<'EOF'`); file edits via separate Write/Edit calls, no compound python in-place edits, no output redirected into the change dir.
- [C3] No pkill/pgrep/killall; exact PIDs only; servers stopped with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2 workers total, `nice -n 19`; run `cd frontend && nice -n 19 npm ci` in the worktree before any jest/e2e run.
- [C5] Bash timeout 600000; never a background run past the tool timeout.
- [C12] Red first with mutations; run full spec files; commit red output as `.txt` before implementation code.
- [C13] Scratch only in the MAIN checkout's `.concertino/scratch/HEL-1979/`; TMPDIR for git hooks = `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1979`.
- [C14] Lane DB `helio_hel1979` (`DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1979`, `DB_USER=$USER`) exported in the same command for any server/e2e/DB-touching run.
- [C15] Test-only unless item 1 probe proves a real production defect; never a console/error suppressor or loosened assertion; every existing test title kept.

## 1. Item 1: /sources phone sheet error stack

- [x] 1.1 Run `App.phoneSheet.test.tsx` on the unmodified tree and capture the rendered error (the ErrorBoundary fallback and the thrown `TypeError ... reading 'bySource'` at `DatasetSchemaEditor.tsx:84`), saved as red evidence (`.txt`) -- verify: evidence file names the throwing line.
- [x] 1.2 Confirm the missing-`datasetRows`-reducer cause yourself (systematic-debugging law; the skeptic's probe is a claim to reproduce, log at `.concertino/scratch/HEL-1979/skeptic-phoneSheet.txt`) -- verify: probe log in evidence comparing `renderApp`'s reducer map in `app/test/AppFixtures.tsx` with `store/store.ts`'s `sliceReducers`.
- [x] 1.3 Add the red-first ErrorBoundary-absence assertion (D1) to the /sources test; commit the red run -- verify: committed `.txt` shows it failing on the current fixture.
- [x] 1.4 Add `datasetRows` to `renderApp`'s store (D1), then re-probe: add `sourceSamples` / service-mock functions only for what the re-probe shows is needed -- verify: the test passes with no ErrorBoundary output and no new rejection in its log; mutation: removing the added reducer turns the new assertion red again (and, separately, removing any added mock function reproduces whatever the re-probe showed) -- both recorded. Note: `renderApp` is shared by `App.test.tsx`, `App.phoneSheet.test.tsx`, `App.navigation.test.tsx`, `App.shellCreate.test.tsx`, `App.strictMode.test.tsx`; task 3.1 covers them.

## 2. Item 2: PipelineMobileLayout.test.tsx body leak

- [x] 2.1 Confirm the leaked node (log `document.body.children` after the first test) -- verify: evidence names the node (expected: panelFit's safe-area probe).
- [x] 2.2 Add the empty-body guard (D2) and commit its red run on current code -- verify: committed `.txt` shows the guard failing on a later test.
- [x] 2.3 Add the file-local teardown (D2) -- verify: full file green; removing only the teardown line turns the guard red again (mutation recorded), restored green.
- [x] 2.4 If the file now exceeds ~400 lines, split it behaviour-preserving (D4) -- verify: before/after list of test titles identical.

## 3. Verification

- [x] 3.1 Full frontend jest (3 workers, `nice -n 19`), lint, typecheck, format:check green -- verify: command output in evidence.
- [x] 3.2 If item 1 changed production code: run the relevant phone `/sources` e2e specs on the lane servers/DB -- verify: Playwright output.
- [x] 3.3 Write `files-modified.md` in the change dir listing every touched file.
