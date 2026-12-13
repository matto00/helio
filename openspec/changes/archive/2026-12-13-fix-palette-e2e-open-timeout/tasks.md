## Standing Constraints

- [C1] No fix counts unless measured against the identified cause: the red probe reproduces the trace's failure signature (not an arbitrary forced timeout), and a time-shaving change (boot wait included) counts as an H0 fix only if measured durations under the reproduced load show the overrun gone with headroom.
- [C2] Red run committed as .txt before any fix (C12 of the lane brief); lane DB helio_hel2118 for every server, Playwright, cleanup and DB-touching hook run (C14).

## 1. Diagnosis

- [x] 1.1 Download the ATTEMPT-1 playwright-report-shard-10, playwright-json-shard-10 and e2e-runner-shard-10 artifacts of the four failing runs (select by created_at vs the attempt-1 job) into .concertino/scratch/HEL-2118/ci/
- [x] 1.2 Per trace, record action durations from test start, time left at :152, Ctrl+K presses dispatched and their timings, app/palette mount state per press, 429s, console errors, and host load
- [x] 1.3 Write root-cause.md: accept or reject H0 (budget exhaustion), each palette-side cause and leg-10 neighbour state by the design's pre-set rules

## 2. Reproduction (red first)

- [x] 2.1 Write a probe that reproduces the identified cause with the trace's failure signature (H0: stated CPU-throttle/load factor ~1.35-1.45x)
- [x] 2.2 Run the probe red on the unfixed spec; commit the red run as .txt evidence before any fix
- [x] 2.3 Run --repeat-each=10 --workers=2 on the unfixed spec, plain and under the probe's load; save both as .txt

## 3. Fix

- [x] 3.1 Fix the cause per design Decision 3 (H0: shrink/split the test's work, assertions intact; palette: readiness or app fix), no added timeout, retry or test.slow()
- [x] 3.2 If the fix is app-side, add a frontend unit test; if it changes user-visible behaviour, flag it to the orchestrator for a design re-gate (not applicable: test-only fix)
- [x] 3.3 Handle sibling openPalette specs per design Decision 5 (list durations, or one shared helper)

### Tests

- [x] 4.1 Re-run the probe green after the fix; show a mutation (reverting the fix) turns it red
- [x] 4.2 Record each affected test's duration under the probe's load (max, p90) against the 30 s budget, saved as .txt
- [x] 4.3 Run the spec with --repeat-each=10 --workers=2 green and save the output as .txt evidence
- [x] 4.4 Run every edited spec file in full, plus lint/typecheck/format on touched files
