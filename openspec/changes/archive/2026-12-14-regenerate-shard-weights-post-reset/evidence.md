# HEL-2131 evidence: regenerated e2e shard weights

Worktree base `c1a24d060` (origin/main at execution time; no merge from main was needed, so D8 had nothing to apply
yet). Command (D2), run on 2026-12-14, exit 0, stderr empty (`weights-stderr.txt` is zero bytes: no result was
re-attributed, none dropped):

```
node scripts/e2e-shard.mjs weights --list list.json <14 run dirs> > new.tsv   # then cp new.tsv e2e/shard-weights.tsv
```

`list.json` = `npx playwright test --list --reporter=json --project=dev` on this worktree tree. It was generated with
`DEV_PORT` unset (the config printed its CON-165 warning); the evaluator re-listed with `DEV_PORT=7563` and found the
result identical apart from the web-fonts webServer port and timestamps, and the regenerated table byte-identical. A
future regeneration should pass `DEV_PORT`. The table was written to
scratch first and copied unedited (`cmp` identical) only after exit 0.

## Runs used (14, all first-attempt `success`, 14 clean reports each, `weights` validated)

| # | run | head | note |
| - | ----------- | --------- | ---- |
| 1 | 49185601508 | 3306a9a56 | |
| 2 | 49193438456 | c171d2531 | |
| 3 | 49194776405 | 00b548cf4 | |
| 4 | 49217426528 | 921d30301 | |
| 5 | 49221612962 | dad2bcc0f | |
| 6 | 49223927083 | bd4fff419 | |
| 7 | 49243695094 | f19c0e8d6 | |
| 8 | 49246373178 | e850b6dd7 | |
| 9 | 49253796899 | 16c120c7d | |
| 10 | 49272867908 | 47f99febb | |
| 11 | 49291579325 | 8fb38903e | |
| 12 | 49297833545 | 4abc5f5d4 | |
| 13 | 49318114498 | 66ae4a2a2 | |
| 14 | 49324600840 | 5fd3dd0da | in progress at planning; checked: attempt 1, `success`, completed |

Each download held exactly 14 `playwright-json-shard-*` directories (no duplicates).

## Runs dropped or not used

- 49331857831 (c1a24d060, the worktree base): polled to completion; attempt 1 ended `failure` (job `e2e (7)` failed,
  so `ci-complete` failed). Not usable. Consequence: HEL-2127's rewrite of `hel2107-folder-header-heights` is unmeasured
  (residual R1).
- Attempt-2-only successes, excluded by D1 (duplicate-named artifacts, a rerun mixes two runners): 49197235808
  (dfe26be63), 49206564228 (97200f869), 49208930465 (807db0274), 49267966845 (dabd60aa3), 49274492371 (ac5ad0d1b).
  Possible bias: reruns follow failed legs, so the kept set may lean slightly toward cleaner runs; relative weights are
  expected to move little. `hel2038-converse-cutoff-recovery` (merged in ac5ad0d1b, attempt-2 run) is weighted from
  runs 11-14 only.

## Plan before / after (`plan-before.txt`, `plan-after.txt`; `DEV_PORT=7563 node scripts/e2e-shard.mjs plan 14`)

Same tree for both; "before" uses the table at `HEAD` (runs 49053094522 ... 49032421961, all before HEL-2093's reset
hook). Weighted seconds per leg:

| leg | before files / s | after files / s |
| --- | ---------------- | --------------- |
| 1 | 20 / 1462 | 20 / 1320 |
| 2 | 21 / 1465 | 20 / 1319 |
| 3 | 21 / 1464 | 20 / 1318 |
| 4 | 21 / 1464 | 20 / 1318 |
| 5 | 20 / 1462 | 21 / 1321 |
| 6 | 20 / 1462 | 20 / 1318 |
| 7 | 21 / 1461 | 21 / 1320 |
| 8 | 21 / 1461 | 20 / 1318 |
| 9 | 20 / 1460 | 21 / 1318 |
| 10 | 20 / 1462 | 21 / 1318 |
| 11 | 20 / 1462 | 20 / 1317 |
| 12 | 20 / 1462 | 21 / 1320 |
| 13 | 20 / 1462 | 20 / 1319 |
| 14 | 20 / 1462 | 20 / 1317 |
| spread (max - min) | 5 s | 4 s |

Both cover 285 discovered files. AC: spread 4 s <= 15 s. Before: 23 files `defaulted` at 55 s; after: none
(`plan-after.txt` prints no `defaulted` line). The "before" spread of 5 s is the fictional plan the ticket describes:
the plan's per-leg weight falls from about 1462 s to about 1319 s (total about 20.5 ks to 18.5 ks), from the removed
sleeps and the 23 defaulted guesses being replaced by measurements.

## Before-defaulted specs: after weight and samples (D4)

Per-run sums (s) are over runs 1..14 in the order above, `-` = spec absent from that run. Every "after" weight in
this document is read from `e2e/shard-weights.tsv` (checked mechanically, see `weight-check.txt`). The weight is the
median of the UNROUNDED per-run sums, rounded once, so it can differ by 1 s from a median taken over the rounded
per-run values shown here.

| spec | after (s) | n | per-run sums |
| ---- | --------- | - | ------------ |
| hel2038-converse-cutoff-recovery | 33 | 4 | -,-,-,-,-,-,-,-,-,-,34,32,33,39 |
| hel2039-chat-opens-at-latest | 90 | 2 | -,-,-,-,-,-,-,-,-,-,-,-,68,113 |
| hel2053-ask-title-names-panel | 31 | 13 | -,36,29,34,31,31,35,26,29,31,30,32,29,38 |
| hel2054-confirm-row-narrow | 8 | 9 | -,-,-,-,-,9,13,11,8,8,8,8,12,8 |
| hel2063-quick-launcher-send-fit | 55 | 11 | -,-,-,71,72,71,51,75,49,56,54,55,48,50 |
| hel2094-shared-pipelines-palette-recents | 62 | 14 | 67,59,60,54,55,64,70,61,61,62,58,78,90,80 |
| hel2096-shared-pipeline-schedule-sidelist | 31 | 14 | 31,34,27,29,33,29,29,29,33,30,31,38,31,46 |
| hel2097-move-picker-desktop | 64 | 14 | 60,56,74,77,89,59,91,77,65,63,60,93,62,57 |
| hel2097-move-picker-hit-areas | 22 | 14 | 25,17,24,21,25,18,26,19,17,19,23,26,27,19 |
| hel2097-move-picker-sheet-states | 14 | 14 | 15,13,18,13,12,15,14,13,14,13,13,12,14,18 |
| hel2097-move-picker-sheet | 104 | 14 | 101,127,104,104,97,104,101,130,137,100,103,99,106,156 |
| hel2103-gradient-error-banner | 305 | 14 | 268,327,424,256,294,276,315,269,263,268,319,324,340,384 |
| hel2106-empty-folder-width | 11 | 14 | 11,11,10,11,10,11,17,14,11,10,8,11,15,11 |
| hel2107-folder-header-heights | 102 | 14 | 137,111,89,134,133,147,95,139,88,100,102,101,90,93 |
| hel2108-folder-move-error | 67 | 14 | 70,62,66,58,59,70,75,62,62,67,61,80,88,81 |
| hel2111-contrast-guard-boot-wait | 10 | 14 | 10,10,10,10,11,10,10,10,10,10,10,12,10,10 |
| hel2113-form-schema-request-count | 19 | 11 | -,-,-,19,22,16,22,18,19,18,16,20,23,16 |
| hel2120-text-contrast-crossfilter | 91 | 6 | -,-,-,-,-,-,-,-,82,71,100,104,80,104 |
| hel2120-text-contrast-desktop | 112 | 6 | -,-,-,-,-,-,-,-,109,119,92,144,115,105 |
| hel2120-text-contrast-phone-dark | 56 | 6 | -,-,-,-,-,-,-,-,53,55,61,75,58,52 |
| hel2120-text-contrast-phone-light | 52 | 6 | -,-,-,-,-,-,-,-,57,55,50,70,41,43 |
| state-surface-contrast-guard-narrow-1000 | 58 | 14 | 57,53,64,61,72,55,64,53,55,53,61,58,61,59 |
| state-surface-contrast-guard-narrow-1160 | 69 | 7 | -,-,-,-,-,-,-,69,82,66,91,61,75,57 |

Fewest samples: `hel2039-chat-opens-at-latest` (n=2, 68 and 113 s, so the 90 s weight is the mean of the two unrounded sums, about 90.4) and
`hel2038-converse-cutoff-recovery` (n=4). Both are disclosed, low-confidence weights (R2). Specs with n=14 here were not
in the old table only because it predates them; they exist in every run.

## Specs edited after 3306a9a56 (`git log --name-status 3306a9a56..HEAD -- e2e`) and importers of edited support files

Modified spec files: `focus-presence-guard` (8fb38903e, before run 11), `hel1781-ask-shared-dashboard` (c171d2531, run
2), `hel2083-image-tinted-rows` and `hel2103-gradient-error-banner` (16c120c7d, run 9), `hel2107-folder-header-heights`
(c1a24d060, after run 14). Modified support files: `hel1746-ask-ui.ts`, `modalScrollExtent/cases.ts` (c171d2531),
`state-surface-contrast-guard-narrow.ts` (e850b6dd7, run 8), `hel2029-backgrounds.ts`, `hel2103-banner.ts` (16c120c7d).

| spec | weight | edit lands in run | per-run sums (s) | note |
| ---- | ------ | ----------------- | ---------------- | ---- |
| focus-presence-guard | 206 (was 287) | 11 | 232,205,193,193,281,193,228,208,254,254 / 202,237,205,202 | pre-edit median 218, post-edit median 203.5; latest 202, within 4 s of the weight |
| hel2103-gradient-error-banner | 305 | 9 | pre 268,327,424,256,294,276,315,269 (median 285) / post 263,268,319,324,340,384 (median 321.5) | latest run 384 is 79 s above the weight; no clear post-edit step, both halves are noisy |
| hel2083-image-tinted-rows | 189 (was 184) | 9 | pre 199,159,216,227,251,168,163,172 (median 185.5) / post 207,187,188,227,186,190 (median 189) | no material shift |
| hel1781-ask-shared-dashboard | 26 | 2 | 25 / 26,26,26,31,26,39,27,26,26,26,33,27,26 | no shift |
| hel2107-folder-header-heights | 102 | after 14 | 137,111,89,134,133,147,95,139,88,100,102,101,90,93 | HEL-2127 rewrote it (+202 lines); its only post-edit run is the failed 49331857831, unmeasured (R1) |

Importers (per-run sums, runs 1-14):

| spec | weight | sums |
| ---- | ------ | ---- |
| hel2029-backgrounds-color-kind | 68 | 66,83,64,84,83,64,64,69,105,85,67,61,67,69 |
| hel2029-backgrounds-editor-indicator | 20 | 19,17,21,25,28,20,21,26,19,17,21,21,20,19 |
| hel2029-backgrounds-editor-share | 62 | 64,72,59,62,61,88,60,88,58,64,56,62,61,76 |
| hel2029-backgrounds-header | 61 | 56,58,77,53,57,63,58,69,57,63,66,76,80,59 |
| hel2029-backgrounds-maskless | 80 | 88,90,76,89,73,75,89,74,79,80,79,77,81,104 |
| hel2029-backgrounds-pinned | 173 | 221,165,201,164,182,179,194,166,167,178,164,169,224,164 |
| hel2029-backgrounds-render | 221 | 218,217,219,289,295,208,288,252,207,202,220,221,225,336 |
| hel2029-backgrounds-scrolled | 157 | 154,176,151,155,154,206,149,209,138,159,152,163,161,185 |
| hel2029-backgrounds-seam | 38 | 26,39,34,49,54,43,34,39,30,36,37,34,49,46 |
| hel2029-backgrounds-wiring | 18 | 13,19,16,22,26,20,28,18,15,16,14,18,17,17 |
| hel2083-image-background | 34 | 34,37,49,34,38,38,33,35,31,32,33,32,45,32 |
| hel2083-image-plates | 133 | 109,119,111,119,113,162,135,113,172,142,186,134,133,133 |
| hel2083-image-readability | 110 | 127,128,107,107,90,110,127,101,111,111,109,107,110,136 |
| state-surface-contrast-guard-narrow-1100-768 | 172 | 168,200,163,161,164,244,164,243,161,176,168,176,204,221 |
| state-surface-contrast-guard-narrow-390 | 105 | 103,104,126,104,105,106,104,123,106,99,106,146,106,102 |
| hel1746-ask-ui-dashboard-drawer | 48 | 38,46,59,49,52,43,61,58,68,46,46,46,48,76 |
| hel1746-ask-ui-output-sheet-and-narrow | 89 | 79,70,104,88,111,73,106,89,82,73,79,94,105,94 |
| hel1746-ask-ui-viewer-free-and-errors | 83 | 82,102,87,87,82,80,120,77,82,84,78,126,83,116 |
| hel1774-modal-scroll-* (6 specs) | 36 / 66 / 114 / 72 / 95 / 189 | dashboard-dialogs 33,38,36,45,47,36,44,30,40,37,31,32,34,57; dashboard-panels 68,60,56,56,62,94,79,66,86,66,77,53,67,70; pipeline-dialogs 115,122,114,112,162,106,129,116,139,113,111,135,113,109; pipeline-editor 74,83,67,72,69,107,71,109,64,72,67,72,75,88; pipeline-palettes 91,102,137,97,93,95,95,91,82,80,109,143,99,91; shell 165,159,228,170,217,157,237,201,176,167,173,213,223,202 |
| hel2032-refine-in-ask-dialog | 64 | 63,60,61,58,79,58,68,65,78,65,62,73,65,62 |

Reading the rows by edit point (backgrounds/banner support edited before run 9, narrow before run 8, ask-ui and
modal-scroll before run 3): no importer shows a step change at its edit; the run-to-run spread (leg CPU class and
runner noise) dominates, so none is a quantified residual beyond the noise. `hel2029-backgrounds-render` run 14 (336 s
against a 221 s weight) is the largest single-run outlier and looks like a slow-runner draw rather than the edit.

## The two named reset specs

| spec | before (s) | after (s) | per-run sums |
| ---- | ---------- | --------- | ------------ |
| hel1578-home-changed-dot | 255 | 114 | 128,134,106,128,110,112,131,104,111,115,113,111,119,148 |
| hel1392-remount-request-burst | 137 | 100 | 96,99,95,98,96,100,119,102,101,101,95,116,96,110 |

Claim check: the ticket says about 124 s and 31 s of sleep were removed. Measured drops are 141 s (255 to 114) and 37 s
(137 to 100): same order, not equal, because the old rows were medians over a different set of runners.

## Other table facts

`e2e/shard-weights.tsv`: 285 rows (old table 262), header lists the 14 run ids. Every old row name is still present
(`comm` of the sorted names: 0 removed, 23 added, exactly the 23 defaulted specs above); the plan prints no stale-row
line.

## Bias note on the weights themselves

Per-leg wall in CI is about 650 s (median `Run e2e` step) against about 1319 weighted s: the weighted seconds sum
per-test durations over two workers, so they are a relative measure only, as the README states.

## Residuals

- R1: `hel2107-folder-header-heights` post-HEL-2127 timing is unmeasured (only run 49331857831 contains it and that run
  failed). The weight 102 is the pre-edit median of a file that gained 202 lines; it may be low. Not hand-edited (README).
- R2: `hel2039-chat-opens-at-latest` has two samples and `hel2038-converse-cutoff-recovery` four.
- R3: any spec added on main after the base (HEL-2040 `hel2040-assistant-markdown`, HEL-2125
  `hel2125-audit-id-focus-ring`, others) defaults until a regeneration after it has a first-attempt-green main run.
  At the base `c1a24d060` no discovered spec is defaulted.
- Task 3.4 (D8) runs after a merge from main; none occurred at commit time, so none of this was re-run.
