# Verification summary (HEL-2206)

Raw runner output (JSON reporters, jest JSON) is in `.concertino/scratch/HEL-2206/` of the main checkout; this file only lists the `stats` fields of each JSON file.

## Throttled repeat run (task 1.3 / 3.1)

Scratch config (not committed): the repo's Playwright config plus CDP `Emulation.setCPUThrottlingRate` rate 6 on every page. Spec: `hel2079-move-focus-lists.spec.ts:131`, `--repeat-each 40`, 2 workers. Mean test time at rate 6 was 14.3 s, against 5.7 s at rate 1, so the throttle took effect.

| Code | Runs | Passed | Failed |
| ---- | ---- | ------ | ------ |
| Before (useEffect) | 40 | 40 | 0 |
| After (useLayoutEffect) | 40 | 40 | 0 |

The race did not show in the real browser, before or after. The jest test (`DashboardRoute.pickAtCommit.test.tsx`, 8 of 8 red before, 8 of 8 green after, red again with `useEffect`) is the proof of the mechanism.

## e2e batches (task 3.2, list in `e2e-selection-routing-spec-list.txt`, 38 files, 2 workers)

| Batch | Files | Expected | Skipped | Unexpected | Flaky | Duration |
| ----- | ----- | -------- | ------- | ---------- | ----- | -------- |
| 1 | 1-6 | 47 | 16 | 0 | 0 | 144 s |
| 2 | 7-14 | 23 | 0 | 0 | 0 | 416 s |
| 3 | 15-19 | 41 | 0 | 0 | 0 | 120 s |
| 4 | 20-26 | 73 | 0 | 0 | 0 | 206 s |
| 5 | 27-32 | 61 | 0 | 0 | 0 | 184 s |
| 6 | 33-38 | 21 | 0 | 0 | 0 | 90 s |

No rerun was needed.

The 38 files are not every spec that exercises selection or routing. The evaluator found and ran 77 more, with no failure (`evaluation-1.md`, Phase 3, which also lists what was left to PR CI). The 16 skips in batch 1 are `hel2043-open-page` cells that are off by default; the evaluator ran them with `HELIO_REFRESH_MATRIX=1`.

The final gate then reproduced the bug in a real browser (`skeptic-final-1.md`): two quick picks in the Dashboards list at 1280 px, 300 pairs per run. The old code lost 13 of 300; the fix lost 0 of 300, twice.
