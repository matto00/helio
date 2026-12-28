# Timing: before and after

Same desktop, 2 Playwright workers, `nice -n 19`, JSON reporter, the lane's own servers and database, the same spec
files per batch (those that still exist). "Before" is main's version of the files (`before-b01` to `b14`); "after" is
commit `87f53e87a` (`final-b01` to `b14`). Raw reports are under `.concertino/runs/HEL-2299/evidence/`. Seconds are
sums of test durations on this machine; skipped tests count as zero.

After the first evaluation the dark phone case of `hel2103` changed which background it uses. Its four tests were run
again (`r4-final-2103`: 4 passed, 51 s wall, the phone cases 5.4 s each, as before), so the figures below stand.

The loads of the "before" batches were not saved by the run that made them, so the two sides cannot be matched on load.
"After" loads are below; other lanes were using the machine.

## By item

A spec file is counted once, under the first item that names it, so "one theme" holds what the other items do not.

| Item | Tests before | s before | Tests after | s after | How the checks were shown to still work |
| ---- | -----------: | -------: | ----------: | ------: | --------------------------------------- |
| Dialog scroll | 40 | 435 | 15 | 149 | planted `position: static` on the modal body turned both kept cells red |
| Background contrast | 105 | 950 | 63 | 508 | plate, scrim and pinned-fill faults; the kept dark phone case by a layer on the card |
| Home load widths and themes | 90 | 713 | 42 | 260 | four faults in the Home opening CSS, including one that only shows from 605px |
| Home placeholder | 44 | 254 | 4 | 26 | mask, width and flat-fill faults |
| Phone sweeps on pull requests | 2 | 289 | 1 | 94 | sheet controls made 22px high |
| 768px sweeps, with `HELIO_E2E_SLOW=1` | 2 | 266 | 2 | 235 | run with the variable (2 passed) and without it (2 skipped) |
| Screenshot-only tests | 101 | 788 | 65 | 498 | one product fault per keeper |
| Waits | 39 | 869 | 39 | 475 | dot tests red with the visibility listener removed; other waits are not checks |
| Flaky tests | 13 | 112 | 12 | 82 | section-order and reopen-delay faults |
| One theme | 353 | 2903 | 234 | 1719 | one product fault per check that lost a copy (`faults.md`) |
| Total | 789 | 7577 | 477 | 4046 | |

## By batch

Wall time in seconds. Load is the 1, 5 and 15 minute average.

| Batch | Wall before | Wall after | After result | Load at start | Load at end |
| ----- | ----------: | ---------: | ------------ | ------------- | ----------- |
| 01 | 250 | 92 | 15 passed, 1 skipped | 6.08 4.72 4.87 | 9.89 6.35 5.43 |
| 02 | 283 | 223 | 49 passed | 9.89 6.35 5.43 | 11.23 10.66 7.53 |
| 03 | 309 | 160 | 29 passed | 11.23 10.66 7.53 | 5.93 8.90 7.38 |
| 04 | 512 | 218 | 39 passed | 5.93 8.90 7.38 | 5.02 6.77 6.83 |
| 05 (768, slow) | 267 | 236 | 2 passed | 5.02 6.77 6.83 | 1.75 4.53 5.93 |
| 06 | 231 | 139 | 33 passed (before: 1 failed) | 1.75 4.53 5.93 | 13.55 7.75 6.90 |
| 07 | 568 | 272 | 77 passed on the second run | 4.55 6.52 7.33 | 7.21 7.40 7.50 |
| 08 | 236 | 86 | 21 passed, 3 skipped | 6.56 9.01 7.86 | 8.42 9.02 7.97 |
| 09 | 233 | 178 | 40 passed | 8.42 9.02 7.97 | 6.61 8.76 8.13 |
| 10 | 306 | 222 | 52 passed | 6.61 8.76 8.13 | 5.65 8.20 8.11 |
| 11 | 246 | 102 | 32 passed | 5.65 8.20 8.11 | 4.96 7.19 7.75 |
| 12 | 219 | 142 | 38 passed | 4.96 7.19 7.75 | 5.76 6.88 7.56 |
| 13 | 385 | 123 | 24 passed | 5.76 6.88 7.56 | 7.37 7.42 7.69 |
| 14 | 148 | 95 | 26 passed | 7.37 7.42 7.69 | 5.96 6.90 7.47 |
| All | 4193 | 2289 | | | |

Two failures, neither caused by this change:

- Before, batch 06: `hel1632 ... an Output below an AI step shows its saved data labelled stale` did not find the stale
  label. It ran on main's code, and passed in the "after" batch. Cause: a fault in the test (see the end of this file).
- After, batch 07, first run (`final-b07-first`): `hel1668-phone-sheet` item 2 at 768x1024 stopped with "app boot is
  late" (no `GET /api/auth/me` within 30 s of the first navigation, before any step of the check). Load was 13.55 when
  the batch started. The whole batch passed on the second run, 77 of 77.

## CI estimate

From the CI medians in the audit data (`work/med.json`), not from the local runs. Runner minutes = test minutes x 0.51.

| Part | Test seconds |
| ---- | -----------: |
| Medians of removed titles (two renamed, kept tests taken out) | 4171 |
| The 768px every-kind sweep, now skipped on pull requests (moved, not removed) | 100 |
| Less the 10 new titles, at their local durations | -89 |
| Net | 4182 |

That is about 69.7 test minutes, or 35.5 runner minutes per run. Not in the figure: savings inside tests that keep their
title (theme loops, the second theme of the 375px MAXIMAL sweep, the refresh-timer and rate-limit waits), and four
dialog-scroll titles that have no median.

## Shard weights (task 8.1, after the merge of main `c0708b141`)

Regenerated with `node scripts/e2e-shard.mjs weights --legs 14 --list <list> <runDir>...` from the same 59 runs as main's
table (57 local copies, 51988566645 and 52170120636 downloaded again; 14 reports each). Run the same way with main's test
list and unfiltered reports, the command reproduces main's committed table exactly. For the new table the results of the
removed tests (exact file and title) were taken out of copies of the reports first.

| Figure | Value |
| ------ | ----: |
| Listed tests, main / branch | 2087 / 1769 |
| Test entries removed / added (by file and title) | 330 / 12 |
| Sum of the removed entries' recorded median seconds, test by test | 4158 |
| Table total, main / branch (s) | 24724 / 20598 |
| Fall of the table total (s) | 4126 |
| Rows, main / branch | 350 / 346 |

The fall equals, row for row, what the kept tests' recorded times give; no row changed in a file that lost no test. It
differs from the test-by-test sum by 32 s because the table takes the median of each file's sum, in whole seconds.
Four rows went: `hel1582-sweep-375-c8` (110 s) and `hel2033-pipeline-resizable-panes-screenshots` (68 s), whose files are
gone, and `hel1749-home-opening-skeleton-lines` (342 s) and `hel2103-gradient-error-banner` (347 s), whose titles are all
new, so the planner gives them its default until the next regeneration.

`plan` on 17 legs:

| | Weighted seconds per leg | Files without a row |
| --- | --- | --- |
| Before (main) | 1464 to 1468 | 2 (the two specs main added) |
| After | 1229 to 1231 | 4 (those, `hel1749`, `hel2103`) |

## Specs run after the merge of main `c0708b141`

The 58 spec files that main's #1599 added or changed, or that drive the pipeline and source screens it touched, on the
lane's servers and database with the test hooks and main's feature flags, 2 workers, in six batches: 242 passed, 3
skipped (the 768px sweeps, which need `HELIO_E2E_SLOW=1`), 1 failed. `playwright test --list` works (1769 tests in 338
files); none of the 330 entries this change removed is listed again.

The failure is `hel1632 ... an Output below an AI step shows its saved data labelled stale` ("No saved data yet"). It
failed 6 of 6 further runs alone on this machine, with and without a model key. The test, its helper and all product
code are the same as main's, and main's CI run 52243676734 passed it. It is the failure the "before" batch 06 above
recorded on main's code.

Cause: the test passed only by timing. Its pipeline never runs, so the server answers the saved-rows read with
`materialized: false`, and since HEL-2272 (#1596) the column then shows "No saved data yet" and no "stale" label. The
label and caption it looked for were on screen only while that read was under way. With the real reply the old test
failed with no delay and passed with the reply held for 4 s. Fixed here: the test answers the read with one saved row,
checks that the row is shown, and then checks the label and caption (5 of 5 green; also green with its reply held for
3 s; see `faults.md`). The test's title and earlier assertions are unchanged.
