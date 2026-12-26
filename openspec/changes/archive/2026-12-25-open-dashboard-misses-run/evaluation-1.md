## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `60b04c0fd2cdf7aa902e593a93214f7a28b88029`, base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- G1 is closed on a first connect, on a first ever run and on a reconnect. Frontend only: the diff has no backend, schema or
  migration file. The `hel1575` spec and `e2e/support` are unchanged (C3, C4).
- The changed counts and mocks are listed with reasons in `changed-files.md`. No notification count was weakened (C2).
- D3 and D6, reviewed as new decisions: sound. See Phase 2.

### Phase 2: Code Review — PASS
Gates run by me in the worktree:

| Gate | Result |
|---|---|
| `npm run lint`, `format:check`, `typecheck`, frontend build | exit 0 each |
| `npm test` | 1,427 and 13,908 tests passed, 0 failed |
| `sbt testFull` | not run: no `backend/**` file in the diff |

**D3.** The answer of an ended stream's comparison is never applied: abort in `finally` plus the check after `json()`.

**D6, the points asked for** (own jest probes and one live probe with two pipelines, run twice):
- A second run that ends inside the 500 ms is told once. This holds when only the record shows it and when its event follows on
  the new stream.
- The first update is not delayed. It is told in the same turn as the event; live, the rows were requested before the reopening.
- Six pipelines ending together, each with a second run in the gap: every one told exactly twice, 12 streams in total.
- Cost, as design.md states: the second run's update is late. Live, the rows request that follows the D5 wait came about 2.5 s
  after the second run had ended. In one of the two live runs the first refetch already showed the new rows; in the other the
  cards showed them about 2.9 s after that run ended.

**Unsubscribe and session reset.** No timer is left after leaving during the refused-stream read, during the 500 ms, or after a
session reset followed by leaving. A session reset by itself clears the pending run but not the reopen timer; the entry's
unsubscribe does that. The retry timer on main behaves the same way.

**Mutations.** 10 repeated, applied in memory by a scratch jest transform (no tracked file edited), unmutated control green
(69 of 69). All 10 turned named tests red: comparison not aborted at stream end, reopen timer untracked, no reopen delay,
swap only, no comparison after the stream, late failed event told again, aborted answer applied, announce at once, pending run
not cleared on close, pending run not cleared on reset.

### Phase 3: UI Review — PASS
Servers on 7701/10608 with the lane database; stopped afterwards.

- `hel2269`, `hel1094`, `hel1643`, `hel1392`: 10 of 10. `hel2269` again, three repeats: 9 of 9.
- `hel1575-dashboard-tabs-dot-away:117`: 20 of 20, 2 workers. As the brief says, this does not discriminate; the probes do.
- `hel1774-modal-scroll-shell`: 6 of 6, at most 90 requests in 60 s (target 90), no 429.
- The six-pipeline test: 73 requests, no 429.
- Own live probe at 1440, 1100, 768 and 390 px: no horizontal overflow. The only console error was one 401, which I take to be
  the session check before login (not traced). Nothing visible changed, so no theme comparison was made.

Not repeated by me: the 5, 6 and 7 pipeline probes, the 50,000-row run, and the other `hel1774` groups. For those I read the
executor's saved output only.

### Overall: PASS

### Non-blocking Suggestions

1. **The baseline can move back in one order** (`pipelineRunRecord.ts:94-97`). Probe: run B waits in `pending`; a newer run C fails
   and its live event is handled, so the baseline is C; B's timer then fires and sets the baseline back to B. Within the page
   nobody is told twice, because the next comparison only re-adopts C. If a warm tab is captured in that state and the page is
   reloaded, C's failure is told once more to the terminal listeners (insight, provenance), which costs a redundant re-read.
   No spec scenario is broken, and rows are not affected. Fix if the file is touched again: when the timer fires, announce B but
   keep `lastObservedRunId` if it changed since B started waiting, with a test for this order.
2. **design.md, Risks, "As today" is not exact.** A run that ends in the gap while a newer one is queued or running stays hidden
   until that newer run ends, and for good if it fails (until the next successful run). The rule is as on main, but D6 widens the
   gap from about one round trip to 500 ms plus one. Confirmed with a probe. State the wider window in design.md and
   mention it in HEL-2273.
3. `docs/live-draft-preview.md:777` still says the fan-out's header comment claims one subscriber per pipeline. This change
   corrected that comment, so the note is out of date.
