## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD c0e7efe5e33ae35980a643bb436191dcd85b6c41 against base 8fa37ce768466cb3a49e51a34503a2cbc5633a1a (resolved live with resolve-review-base.sh).
The code diff touches two e2e spec files (+24/-1). Everything else in it is change-dir artifacts.

### Phase 1: Spec Review — FAIL

What I checked:
- AC3 (hel1763:158 root cause): PASS. probe-hel1763.txt cites the CI trace (shard-5 attempt 1). Its last DOM snapshot holds the canvas, and the ECharts `containLabel` console warning at 11597 ms shows ECharts had already initialised inside the window. The runner sampler shows 4 s gaps, with iowait at 98 % at +16.1 s. Local probes time the chain under CDP throttles of 4x/8x/12x/16x and with a main-thread block. The probe states plainly that the cause is not HEL-1850's.
- hel1631 "test race, not product race": PASS, and I confirmed it in the product code. `PipelineSpineLayout.tsx:319-320` mounts `StepPreviewTable` with `key={selectedStep.id}`, so selecting Step 4 remounts it. In `useStepPreviewFetch`, `seeded` is set only when `paused` (draft active) or `held` (set when a draft starts). With no draft yet, `lastFetchedFingerprint` is null, so the activation branch calls `runFetch()`. That is exactly one saved-step GET per first selection. `dedupe` covers in-flight requests only, so it cannot absorb that GET. The request stops once a draft is active (`paused: draftActive`, early return). On base, unloaded `--repeat-each=40`, the per-test counter showed `2 GET /api/pipelines/:id/steps/:id/preview` in all 40 runs (Step 1 on open, Step 4 on click). The request always happens; only its order relative to the recorder varies.
- AC2 (each changed spec has base red and fix green under one named condition, committed): met as written for both specs. See the Phase 2 notes on how hel1763's condition was chosen.
- AC1 (every spec in scope listed with its weakness yes/no): **FAIL. The hel1724 row is wrong.** The list itself is complete: `grep -rln 'waitUntil: "commit"' e2e` on HEAD returns exactly the 8 files design.md names, and audit.txt has a row for each, plus both flakes. But audit.txt marks `hel1724-panel-stack-ready.spec.ts` "no (bounded 15 s ...)", "not run". The 15 s bound covers only `waitForPanelStack(..., { timeout: 15_000 })` (line 70). In the same `Promise.all`, the parallel branch runs `expect(panelsSkeleton.locator(".mobile-panel-stack__item").first()).toBeAttached()` (line 74) and `toHaveCSS("transition-duration", "3s")` (line 75). Both use the default 5 s expect timeout, and `playwright.config.ts` has no `expect.timeout` override. Both start right after `page.goto(..., { waitUntil: "commit" })` (line 63). The skeleton is React-rendered, so this is the ticket's weakness exactly: first render asserted within 5 s of commit, with app boot inside that window. It is the same shape HEL-1850 fixed in hel1633. Design Decision 4 requires such a spec to be run under condition (i) and recorded as red (then fixed) or not red (listed unchanged). It was neither run nor classified correctly.
- Other audit rows I spot-checked against the source, all accurate: hel1678:55-56 (30 s poll), support/hel1665:61-62 (30 s poll), hel1562:88-90 (head-script hint, run 30/30 under (i)), hel1634:178 (fixed 2 s pause, then a negative check; positive checks carry 15 s).
- Scope: no creep beyond the opt-in throttle hook. It is a single gated line that reuses the existing `e2e/support/cpuThrottle.ts`.
- Task 5.5 (PR body) is ticked, but there is no PR yet. I cannot verify it here; the orchestrator should check it at delivery.
- CONSTRAINTS (C1-C19): no violation visible in the diff. Evidence is committed as .txt, no spec was changed without a recorded red, and no .env file is touched.

### Phase 2: Code Review — PASS

Gates (fresh runs in WORKTREE_PATH, nice -n 19):
- `npm run lint` (eslint . --max-warnings=0): clean. A targeted eslint run on both changed specs: exit 0.
- `npm run format:check`: "All matched files use Prettier code style!"
- `npm run typecheck` (frontend): clean. `tsc --noEmit -p e2e`: clean.
- The `frontend/**` and `backend/**` gate triggers do not match (no frontend or backend files changed), so jest, the build and sbt are not required.
- File lengths: hel1763 is 189 lines, hel1631 is 270, both under ~400.

My own e2e runs (servers via start-servers.sh, lane DB helio_hel1988, DEV_PORT=7420 BACKEND_PORT=10327, --retries=0, one Playwright run at a time):
- hel1763, full file, --workers=2: 5 passed.
- hel1631, full file, --workers=2: 7 passed.
- hel1763, fix, `-g desktop --workers=1 --repeat-each=10` with HEL1651_CPU_THROTTLE=16: 10 passed in 1.9 min, against about 5 s per test unthrottled, so the throttle was really applied. The executor's base run under the same condition recorded 3 failures in 10. I could not re-run that base myself: the base-plus-hook variant exists in no commit, and building one would mean editing source.
- hel1631, base (a detached scratch worktree at 8fa37ce76, removed afterwards), `-g "server-only" --workers=1 --repeat-each=40` unloaded: 40 passed. The race did not fire in my run. The executor recorded 4 failures in 40 under the same condition, and 3 in 40 under (i). The race is low-rate, and the probe's per-ms timeline (request at 62 ms vs recorder at 60 ms) explains how it fails, so I accept the executor's red. I read my non-reproduction as consistent with a low-rate race, not as contradicting the evidence.
- hel1631, fix, same filter `--repeat-each=25` unloaded: 25 passed. Every run still counted exactly 2 saved-step previews, so the awaited request was present each time and the 30 s wait never ran out.

Code points the orchestrator asked about:
- **hel1631 wait.** `page.waitForResponse` is registered before the Step 4 click. It matches on method GET and an exact pathname for `stepIds[3]`, is bounded at 30 s, and its `.catch` rethrows a named message. It is awaited after "Destination field" is visible and before `recordApi`. Product code (above) and my 65 counted runs both show the request is issued on every first selection. The `/draft-preview` filter, the run-endpoint check and every other "no request" claim are unchanged and cover the whole recorded window. The executor's mutation (saved-step fetch while paused) went red at the filter line. Nothing was loosened.
- **hel1763 `maybeThrottleCpu`.** It returns before opening a CDP session when the variable is unset, empty or "1". I read `e2e/support/cpuThrottle.ts` (pre-existing, HEL-1651). It is placed after the theme and spine-rows waits, so with the variable unset the spec runs exactly as on base.
- **hel1763 30 s canvas gate vs "the asserted check keeps its own 5 s window".** This is consistent with the ticket. The desktop test's guarantee (its title, and the assertions at lines 168-181) is canvas geometry: non-zero size, contained in the wrapper, dialog bounded. The canvas `toBeVisible` in `openEditor` is a readiness precondition, and `measure()` would throw on a null canvas without it. The geometry `expect.poll` and the one-shot expects keep their default windows. A product regression where the chart never renders still fails, with the new message; the executor's mutation (an empty `.output-preview-pane__chart`) failed at the 30 s bound. A chart that renders slowly but under 30 s would no longer fail, but timing is not HEL-1763's guarantee. The executor's note is also correct: the CI stall came after the last request, so a request wait could not have absorbed it.
- **Is the 16x CDP throttle a defensible named condition?** Yes for AC2's literal bar: it is named, scripted, reproducible (3 of 10) and identical for base and fix. Its limits are stated honestly in evidence-hel1763-base-red.txt ("a simulation of the CI mechanism, not a natural reproduction"). The mechanism differs from CI: CPU throttling stretches the chain past 5 s, while on CI the runner stalled on I/O after the canvas existed. The closest mechanical match, a 4000 ms main-thread block, passed by less than 0.2 s and was not red. Both are the same failure class, though: the open-to-canvas-observable time goes over the 5 s window. The fix is not cause-specific (a bounded gate absorbs either), so C15's escalation trigger (a cause-specific fix with no reproducing condition) does not apply. I accept it. The PR should keep the "stand-in" wording so nobody later reads it as a natural reproduction.

Checklist: DRY, readability, type safety (`error: unknown` with String()), error handling (bounded and messaged), no dead code, no over-engineering. All pass. Comments follow the repo's existing HEL-ref style.

### Phase 3: UI Review — N/A
No changed file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The change is test-only.

### Overall: FAIL

### Change Requests
1. **Fix the hel1724 row in audit.txt (AC1) and complete its Decision 4 step.** In `e2e/hel1724-panel-stack-ready.spec.ts`, after the `waitUntil: "commit"` goto at line 63, line 74 asserts `toBeAttached()` and line 75 `toHaveCSS(...)` on the React-rendered panels skeleton, each with the default 5 s expect timeout. Only `waitForPanelStack` (line 70) has the 15 s bound. Change the row to "weakness: YES (lines 74-75, default 5 s from commit at line 63; the 15 s bound is waitForPanelStack only)". Then run the full spec file on base under condition (i): two `taskset -c 0,1 nice -n 19` busy loops, killed by exact PID, with the spec pinned to CPUs 0-1 at --workers=2, the same run count as hel1562's probe. Record the result in audit.txt (and as a committed evidence .txt if red).
   - If red: apply the HEL-1850 pattern without moving the helper's start. `waitForPanelStack` must still start straight after commit, as the spec's own comment at lines 64-66 requires. For example, register a bounded, messaged `waitForResponse` before `goto` on the dashboard request that precedes the skeleton, and await it inside the skeleton branch only, before line 74. Show base red and fix green under (i), and show the spec's mutant or documented failure mode still fails (design Decision 6).
   - If not red: list it as "weakness by reading, not shown red, unchanged".

### Non-blocking Suggestions
- audit.txt's wrapped fixed-width table is hard to read: the hel1562 row's "by reading no" splits across columns. One block per spec, with labelled fields, would be clearer for the PR body.
- `HEL1651_CPU_THROTTLE` now also throttles hel1763. A suite-wide run with it set will slow this spec, which is harmless because of the 30 s gate. Mention it in the PR so the shared variable name does not surprise anyone.
- Do not tick task 5.5 (PR body) until the PR exists.

Evidence from my runs (not committed): /home/matt/Development/helio/.concertino/scratch/HEL-1988/eval1/ (hel1763-full.txt, hel1631-full.txt, hel1763-fix-16x.txt, hel1631-base-40.txt, hel1631-fix-25.txt).
