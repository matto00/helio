## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD 79d140d084f732c2ee89e8488d720dab39b0b9cb (local, not pushed). This commit folds in HEL-2064 and changes
test code only.

### Phase 1: Spec Review — FAIL

The HEL-2064 acceptance criteria were added to the archived ticket.md.
- AC1 (measure the live grid at :34 and at every other `.react-grid-layout` `.first()` in the hel2028 specs): met.
  - `grep react-grid-layout` across `e2e/hel2028*.ts` and `e2e/support/hel2028*.ts` finds no remaining site.
  - The only `.react-grid-layout").first()` left anywhere in `e2e/` is the deliberate bare locator inside the new
    guard spec.
- AC2 (hel2028 passes repeatedly with 2 workers): met. I ran it twice with 2 workers: 10/10 passed. The executor's
  record shows 50/50.
- AC3 (test-only): met. The commit touches `e2e/` and the archived change dir only.
- What fails is the proof attached to the fix: the new guard spec, which is the red/green evidence for HEL-2064, is
  flaky. See Phase 2.

### Phase 2: Code Review — FAIL

**Gates.** `npm run lint` and `npm run format:check` pass. File sizes:

| File | Lines |
| --- | --- |
| `e2e/hel2064-live-grid-locator.spec.ts` | 54 |
| `e2e/support/panelGridReady.ts` | 68 |
| `e2e/hel2028-panel-groups.spec.ts` | 329 |

**Check 1, the red is real: confirmed by construction.** The spec asserts:
- the precondition, that `.crossfade__skeleton .react-grid-layout` has a count of 1;
- that the bare `.first()` resolves inside the skeleton;
- that `LIVE_GRID` does not.

If `LIVE_GRID` were the bare selector, the third assertion is the logical negation of the second, so it must fail.
That matches the executor's red-run-3.txt (spec line 46, Expected true, Received false). I did not edit the selector
myself, because the evaluator does not modify code. The red and the green both hold only when the precondition holds,
and it often does not.

**Check 2, `LIVE_GRID` with no crossfade in progress: OK.** Measured in the running app (7466, 1900x1000) on a
dashboard holding an image and markdown pair:
- **Cold load** (full navigation, after 2.5 s): `LIVE_GRID` has 1 match and is the only `.react-grid-layout`. There is
  no `.crossfade__skeleton`, the match contains `article.story-card`, and its width is 1548. `.crossfade__layer` still
  wraps the live grid.
- **SPA navigation away and back** (warm path, sampled with a MutationObserver from the start): no skeleton is ever
  mounted, and from the first mutation (t=87 ms) `LIVE_GRID` has 1 match containing the card.
- **During a crossfade** (cycle-3 diagnostic): the live grid sits in the non-skeleton layer.

**Check 4, guard not flaky: FAILS.**
- `--repeat-each=5 --workers=2`: **5/5 failed**, all at the precondition (spec :36):
  `locator('.crossfade__skeleton .react-grid-layout')` resolved to 0 elements across 9 polls, Expected 1, Received 0.
  Each run took about 13-14 s.
- `--workers=1`, single run: 1/1 passed (6.9 s).
- `--repeat-each=3 --workers=1`: 2 passed, 1 failed (the third run), with the same precondition error.

So the skeleton the test is meant to hold is often never mounted when the assertion runs. The guard is not
deterministic, and its "red" cannot be relied on. In CI it would be a new flaky test.

**Hypothesis for the executor to probe (not established).** In my SPA probe above, a dashboard restored from the warm
tab cache renders with no skeleton at all. The cache is `features/dashboards/tabs/warm/warmStore.ts`, backed by
IndexedDB. If the dashboard's panels reach the warm store before `page.goto`, no skeleton is shown and nothing is
held. That could happen through the `/home` page the test lands on after `registerAndLogin`, or through tab
bookkeeping. The `page.route` delay only covers `/api/dashboards/:id/panels`. A second candidate is that the leaving
transition has not started by the time `Crossfade`'s requestAnimationFrame calls `getAnimations()`, so the skeleton
unmounts at once. The repeat-index dependence (passes first, fails later) points at shared state or timing rather than
at the selector.

**Check 6, no product code: confirmed.**

### Phase 3: UI Review — N/A (test-only commit)

### Overall: FAIL

### Change Requests
1. `e2e/hel2064-live-grid-locator.spec.ts`: make the skeleton hold deterministic.
   - It must pass `--repeat-each=5 --workers=2` (and `--repeat-each=5 --workers=1`) with no precondition failures. It
     failed 5/5 and 1/3 in my runs.
   - Probe why `.crossfade__skeleton` is absent: whether the panels come from the warm store (IndexedDB) or from a
     request outside the `page.route` pattern, or whether the skeleton unmounted before its transition started.
   - Fix the cause in the test setup, then re-record red-run-3 and green-run-3. Some options:
     - clear or block the warm store before the goto;
     - install the route and the init script before anything can load the dashboard, i.e. before login lands on `/home`;
     - wait for the skeleton to be visible before letting the delayed response through.
   - Do not weaken the precondition. Without it the test proves nothing.

### Non-blocking Suggestions
- The HEL-2028 fix itself, `LIVE_GRID` at :34 and :93, is correct and could be kept independently of the guard.
- If a deterministic hold proves impractical, the owner could accept the fix without a dedicated guard. That needs a
  ruling, not a vacuous test.

### Process notes
- Lane servers were stopped (STOPPED 7466,10373). The probe dashboard was deleted and the shared browser was left on
  about:blank.
- One throwaway user, `hel2034-eval5-*`, remains in `helio_hel2034` (there is no user-delete route).
