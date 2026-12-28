# Runs of the changed tests

2026-12-28, lane servers (frontend 7732, backend 10639), lane database, 2 workers, `nice -n 19`, one batch at a time,
each through `gate-run.sh` (records in `.concertino/runs/HEL-2300/gate-records/`, names `pass1-bNN` / `pass2-bNN`).
JSON and list reports: `.concertino/scratch/HEL-2300/reports/`. A batch runs whole spec files, so it holds more tests
than the changed ones.

**Code version.** Both passes ran at ab81d1b58. After them `focus-presence-guard.spec.ts` was put back to base (see
left-out.md), which takes its 12 tests out of the changed set (1,161 to 1,149), and the README was updated. No other
test code changed.

## Result for the 1,149 changed tests

| Pass | passed | failed | skipped |
| --- | --- | --- | --- |
| 1, default | 1,042 | 0 | 107 |
| 2, `HELIO_REFRESH_MATRIX=1` | 1,142 | 2 | 5 |

The two pass 2 failures passed in pass 1 and fail the same way on base (below).

## Per batch (all tests in the batch; expected / failed / flaky / skipped)

| Batch | Pass 1 | minutes | Pass 2 | minutes |
| --- | --- | --- | --- | --- |
| 01 | 61 / 0 / 0 / 6 | 3.7 | 66 / 0 / 0 / 1 | 4.6 |
| 02 | 81 / 0 / 0 / 62 | 4.1 | 142 / 0 / 0 / 1 | 8.8 |
| 03 | 47 / 0 / 0 / 0 | 5.0 | 47 / 0 / 0 / 0 | 5.5 |
| 04 | 92 / 0 / 0 / 16 | 3.6 | 108 / 0 / 0 / 0 | 4.8 |
| 05 | 62 / 0 / 0 / 0 | 4.5 | 62 / 0 / 0 / 0 | 5.2 |
| 06 | 79 / 0 / 0 / 0 | 4.4 | 79 / 0 / 0 / 0 | 4.5 |
| 07 | 76 / 0 / 0 / 0 | 4.6 | 76 / 0 / 0 / 0 | 4.1 |
| 08 | 80 / 0 / 0 / 0 | 4.5 | 80 / 0 / 0 / 0 | 4.5 |
| 09 | 92 / 0 / 0 / 3 | 4.3 | 90 / **2** / 0 / 3 | 4.9 |
| 10 | 78 / 0 / 0 / 0 | 4.6 | 78 / 0 / 0 / 0 | 4.7 |
| 11 | 79 / 0 / 0 / 0 | 4.0 | 79 / 0 / 0 / 0 | 4.3 |
| 12 | 79 / 0 / 0 / 0 | 4.1 | 79 / 0 / 0 / 0 | 4.1 |
| 13 | 87 / 0 / 0 / 0 | 4.5 | 87 / 0 / 0 / 0 | 4.3 |
| 14 | 84 / 0 / 0 / 10 | 4.2 | 94 / 0 / 0 / 0 | 4.4 |
| 15 | 45 / 0 / 0 / 10 | 2.2 | 55 / 0 / 0 / 0 | 2.8 |
| Total | 1,122 / 0 / 0 / 107 | | 1,222 / 2 / 0 / 5 | |

## Skips (none counted as a pass)

- Pass 1: 103 are the opt-in refresh matrix (`hel2043-*`, `HELIO_REFRESH_MATRIX=1`), run in pass 2; 3 and 1 as below.
- Pass 2, never run:
  - 3 `hel1759-popover-keyboard-focus`: "the appearance editor trigger is rendered but hidden at 768 and 390, so there
    is no phone editor to drive".
  - 1 `hel2043-refresh-matrix`: "the outcome has no link (a delete, or an edit of a panel in place)".
  - 1 `hel1575-switch-measurement`: opt-in `HEL1575_MEASURE=1`; records timings and asserts none, and its file does
    not say a lane can run it.

## The two failures (pass 2, batch 09)

Both started within 30 s of each other, one per worker.

- `hel1661-viewer-run-controls:18`: `page.goto: net::ERR_INSUFFICIENT_RESOURCES`.
- `hel1665-home-phone-stability-dark-dashboards-first:110` (serif 1280x900 light): 0 frames with the runs card; its
  trace holds 22 module requests failed with `net::ERR_INSUFFICIENT_RESOURCES`.

The two files were then run three times each on both trees (`--repeat-each=3`, logs `fail-base.log` and
`fail-after.log`). **Each tree had 25 passed, 2 failed**: the same `hel1661` error on both, and one `hel1665` variant
on each (base: mono, `toBeVisible` not found; changed: serif, 0 frames). Traces of the base failures also hold
`ERR_INSUFFICIENT_RESOURCES`. So the failure is present without this change. What makes Chromium refuse resources
here is **not established** (swap was full, 48 GB of memory available, when checked afterwards).

## Guard population lines

- Focus guard: see left-out.md (`/settings` 55 against 54, so the guard was put back). Run once more on the final code
  (355c14389, gate record `focus-guard-final`): 12 passed, and all 12 population lines equal the base run
  (`fp-base.log`).
- Contrast guard: base `ss-base.log` against both passes, 96 of 98 lines equal; `/home@1100` 10 against 9, and 9 on
  base too when run back to back (`home-base.log`, `home-after.log`).

## Other checks

- Test titles: `playwright test --list` of the `dev` project on cc598434d and on the changed tree, 1,769 lines each,
  identical (`titles-base.txt`, `titles-after.txt`).
- `@prod-build`: none of its 22 listed tests reaches the cookie sign-in.
- `npm run check:e2e-types`, `eslint e2e`, `prettier --check`, all `check:e2e-*` scripts: clean.
