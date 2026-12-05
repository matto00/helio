## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: d8f533b33903cb5efb4a4e625a6ce1c46b8202e0. Base (live-resolved): c706c25278d44bfdd5040ae6d843de8bc15140f6.
My raw outputs are under the main checkout's `.concertino/scratch/HEL-1850/eval-*.out`. I ran them from a throwaway detached worktree at HEAD, removed afterwards, against lane servers on 7282/10189 with DB helio_hel1850.

### Phase 1: Spec Review — FAIL
- HEL-1850 root cause: **confirmed by my own run.** Condition (i) is two busy loops plus Playwright confined to CPUs 0-1, with `--workers=2` and the full file (21 tests). The base got 4 failed / 17 passed. All 4 were `dbf*` at line 46 with `toHaveCount(4)` receiving 0, which is the CI signature (`eval-h1850-base-1.out`). The fix got 21/21 under the same condition (`eval-h1850-fix-1.out`). The executor's timelines show DOMContentLoaded at about 4.7-5.0 s after commit and `/api/dashboards` requested after the 5 s window. That points to cause (a)/(b), app boot, and rules out (c)/(d). C15 is honoured for HEL-1850.
- HEL-1633 shares the mechanism: **confirmed**. Condition (ii) pins one busy loop pair plus one worker to CPU 0. The base failed 1/1 with the exact CI failure: line 87, `.crossfade__skeleton .react-grid-item` `toBeAttached`, 5000 ms (`eval-h1633-base-1.out`). The fix passed 1/1 (`eval-h1633-fix-1.out`). The CI-trace timing in the evidence (panels request at +4.85 s) agrees.
- **The HEL-1633 fold-in weakens that spec's own guarantee.** This is the check the driver named. Both the spec header and `evidence-hel1633-fix-green.txt` ("the helper-failability [is] untouched") claim the spec catches a `waitForPanelGrid` that keeps only its "skeleton unmounted" step. I tested that mutant: `panelGridReady.ts:29` (the live-items step) replaced by a no-op, with no load:
  - base spec: **3/3 red** (`expect(skeletons).toBe(0)` received 1; `eval-mutA-base-{1,2,3}.out`)
  - fix spec: **3/3 green** (`eval-mutA-fix-{1,2,3}.out`)

  The cause: the fix now starts the helper only after the panels request has gone out. By then the skeleton is already mounted, so a helper with only the skeleton step waits for it to unmount and returns correctly. It is no longer started "while nothing has mounted", which is the case the spec exists to catch (see the `panelGridReady.ts` doc: "Step 2 alone, straight after `goto`, passes vacuously"). The other mutant, with only the live-items step, is still caught: 2/2 red (`eval-mutB-fix-{1,2}.out`). The executor's own HEL-1633 mutation removed only the new wait, so it could not see this.
- Every task in tasks.md is ticked. Task 2.2 ("fix it in the same way") does not hold as implemented, for the reason above.
- No scope creep. The changed files are e2e specs and helpers plus change artifacts. Product code, schemas and specs are untouched.
- AC3 (known flake until merged) is a driver-process item, and it is noted in design.md and tasks.md 3.6.
- CONSTRAINTS C1-C15 hold in the diff, apart from C12/C15 "any guard must be failable by mutation", which HEL-1633 now violates for one of its two documented mutants.

### Phase 2: Code Review — FAIL
Gates, all fresh and run in WORKTREE_PATH. No `frontend/**` or `backend/**` file changed, so the mandated gate sets do not trigger. I ran the cheap gates anyway:
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- Root `tsc --noEmit -p tsconfig.json`: 74 errors, all pre-existing (missing declarations for `db.cjs` / `stateContrast.mjs`, and `import.meta` in frontend). None are in a changed file.

Checks:
- Waits on both specs are bounded (30 s) and carry messages naming what was late. Both are registered before `goto` (`homeLoadProbe.ts:170-174`, `hel1633-panel-grid-ready.spec.ts:88-97`). OK.
- The opt-in CPU throttle (`cpuThrottle.ts`, pre-existing) returns before opening a CDP session when `HEL1651_CPU_THROTTLE` is unset, empty or "1". It is a no-op by construction. OK.
- File sizes: the largest touched file is `homeLoadProbe.ts` at 255 lines, the new `homeBootTimeline.ts` is 79 and the 1633 spec is 125. Nothing is near 400. OK.
- HEL-1850 assertion still meaningful: yes. The wait is on the dashboards response only. `toHaveCount(4)` must still find 4 rendered cards, and an empty or failed response renders 0 and still fails. The default-5 s window now measures the render. OK.
- **Dead selectors in the shipped diagnostic.**
  - `e2e/support/homeBootTimeline.ts:34`: `'[role="region"][aria-label="Home"]'` never matches. `HomePage.tsx:78` renders `<section aria-label="Home">` with an implicit role and no `role` attribute.
  - `e2e/support/homeBootTimeline.ts:35`: `".home-shelf [aria-busy], .home-shelf .skeleton"` never matches. The shelf skeleton (`DashboardShelf.tsx:63-76`) is `.home-shelf[role="status"][aria-label="Loading dashboards"]` holding `.ui-skeleton` elements, with no `aria-busy` and no `.skeleton`.
  - Confirmed empirically: across every executor and evaluator `.out`, the only in-page marks are `document-start`, `DOMContentLoaded` and `shelf-item`. `home-region` and `shelf-skeleton` never appear.
  - The module's header promises the timeline names the render stage ("Home region / skeleton / shelf cards"). Two of its three render probes are dead, so a future CI failure in the render stage would be misdiagnosed.
- `e2e/hel1633-panel-grid-ready.spec.ts:7-16`: the header comment is now stale. It says the spec "calls the helper straight after `goto`" and claims both mutants are red; the mutant result above refutes the second claim.
- DRY: the HEL-1633 wait does not reuse a helper. It is acceptable for a single spec, and the predicate differs.

### Phase 3: UI Review — N/A
No UI-affecting files changed (only `e2e/**` and `openspec/changes/**`). The e2e runs above did exercise the app.

### Overall: FAIL

### Change Requests
1. **Restore HEL-1633's helper-failability.** File: `e2e/hel1633-panel-grid-ready.spec.ts:84-101`.
   - Start `waitForPanelGrid(...)` straight after `goto` again, before the app has mounted anything, and give it a bounded timeout that covers boot, e.g. `APP_BOOT_TIMEOUT_MS + 15_000`.
   - Move the bounded, messaged `await panelsRequested` inside the parallel IIFE, before the `.crossfade__skeleton .react-grid-item` `toBeAttached` check. The app-boot wait should gate only the skeleton-presence check, not the helper's start.
   - Then re-run both documented mutants of `waitForPanelGrid` against the fixed spec, each red under no load: (a) live-items step removed, and (b) skeleton-unmounted step removed.
   - Re-run the condition-(ii) base-vs-fix comparison and the 20x / 5x-at-4x loops for this spec.
   - Record all of it in `evidence-hel1633-fix-green.txt`, and correct that file's "failability untouched" claim.
2. **Fix the dead diagnostic selectors** in `e2e/support/homeBootTimeline.ts:34-35`.
   - Use `'section[aria-label="Home"]'` (or `.home-page`) for `home-region`.
   - Use `'.home-shelf[aria-label="Loading dashboards"]'` for `shelf-skeleton`.
   - Show one run's timeline in which both marks appear.
3. **Update the stale header comment** in `e2e/hel1633-panel-grid-ready.spec.ts:7-16`. It should describe when the helper is started relative to `goto` and the boot wait, so it matches the code after CR 1.

### Non-blocking Suggestions
- `e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts:56`: `HEL1850-TIMELINE-OK` logs a full timeline on every passing `dbf*` test (6 per file run) into the CI logs. Consider logging only on failure, or behind an env flag.
- The `DATABASE_URL` in workflow-state (`jdbc:postgresql://localhost:5432/helio_hel1850`) carries no role, and the backend refused it ("no PostgreSQL user name specified"). I ran with the role in the URL. Worth correcting in workflow-state for later agents.
