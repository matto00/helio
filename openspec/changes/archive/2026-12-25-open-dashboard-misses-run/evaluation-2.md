## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit `ecc4f0071a465dcb046b20658ee4a3fe4f303ee5`: the changes since `60b04c0fd`, which evaluation-1.md passed.

### Phase 1: Spec Review — PASS
Issues: none. The three notes of evaluation-1.md are addressed: the baseline fix with its tests, the design.md risk text, and
`docs/live-draft-preview.md`. The source change is limited to `pipelineRunRecord.ts`. No existing assertion was changed.

### Phase 2: Code Review — PASS

| Gate | Result |
|---|---|
| `npm run lint`, `format:check`, `typecheck`, frontend build | exit 0 each |
| `npm test` | 1,427 and 13,910 tests passed, 0 failed |
| Fan-out suites | 71 of 71 |
| `sbt testFull` | not run: no `backend/**` file in the diff |

**The claim "nobody is told twice in the two remaining orders" holds.** I checked it with a throwaway jest probe that plays random
orders for one pipeline: up to three overlapping runs, succeeded and failed, records before events, events seen and missed,
streams accepted and closed, waits, and leave and return.
- 3,000 random orders, then 1,200 more with a last comparison forced at the end: no run told twice, apart from the D5 exception,
  and no timer left after leaving.
- The probe can fail: with the "already announced" rule removed it reported 19 violations in the same 1,200 orders.
- The observed id did step back to an older run in some orders (58 steps in the 1,200), as the executor says. In all 1,200 it was
  on the newest run once a last comparison had been made.
- Not covered: refused streams, dry runs, events without a run id, and a page reload.

**Mutations** (in memory, no tracked file edited; unmutated control green). All turned named tests red:

| Mutation | Red |
|---|---|
| the timer always moves the baseline | "a newer failed run announced during the wait stays the baseline" |
| the timer never moves it | 4 tests |
| a late event always moves it | "a late event after a newer run is told again, and the newer run stays the baseline" |
| a first event moves it only for the same run | several, among them "the live event arrives before the comparison answers" |
| the comparison ignores announced runs | "two runs end close together ..." |

### Phase 3: UI Review — PASS
`e2e/hel2269-run-while-stream-opens.spec.ts`: 3 of 3 on 7701/10608 with the lane database, 72 requests in the window (target 90),
no 429. Servers stopped. The other e2e runs were not repeated, as instructed; evaluation-1.md has them for `60b04c0fd`.

### Overall: PASS

### Non-blocking Suggestions
- `pipelineRunRecord.ts`, comment in `waitForEvent`: "A baseline that moved during the wait names a newer run" is not always true.
  With overlapping runs the moved baseline can be an older run whose event came late. The baseline then stays on it until the
  next comparison, and nobody is told twice in the page. "Usually names a newer run" would be exact. Not worth a round.
