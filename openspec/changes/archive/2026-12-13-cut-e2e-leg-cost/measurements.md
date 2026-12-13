# Measurements (HEL-2093)

All "before" numbers come from main `ci.yml` push runs that already existed, on heads at or after 9d832e1b7 (the 12-leg
matrix): 14 completed runs, 168 e2e legs, every leg the latest successful attempt of its job. Nothing was rerun
(`gh run rerun` is never used to collect samples). Job wall = `completed_at - started_at` of the leg's job (GitHub API);
test step = the "Run e2e suite" step; CPU model from each leg's `e2e-runner-shard-<n>/identity.txt`. Scripts (copied
from HEL-2087's, plus `perfile.mjs`, `project.mjs`, `tails.mjs`, `calib.mjs`, `mkraw.mjs`) and the raw tables are in
`.concertino/runs/HEL-2093/evidence/` (`legs.tsv` raw rows, `raw.md` every leg's row by class, `perfile.tsv`, `tails.tsv`,
`calib.tsv`, `proj-*.txt`, `plan12-*.txt`).

Runs: 48927747141 (9d832e1b7), 48941232758, 48945848920, 48949343175, 48949950517, 48963025242, 48975815775, 49018261283,
49028691673, 49032421961, 49033105325, 49040764743, 49049762490, 49053094522 (db6bf22f6). Runs 48949343175, 49032421961,
49049762490 and 49053094522 had a second attempt (one failed leg rerun by GitHub's re-run-failed-jobs); the latest
successful job of each leg is used. Heads differ, so a leg's file membership differs a little between runs (the plan is
rebuilt from the tree every run).

## BEFORE: per CPU class (168 legs)

| CPU class | legs | share | mean job s | median job s | max job s | mean test step s | max test step s | legs > 1200 s |
|---|---|---|---|---|---|---|---|---|
| EPYC 7763 | 33 | 20% | 1132 | 1133 | 1248 | 927 | 1039 | 4 |
| Xeon 8370C | 5 | 3% | 1113 | 1124 | 1193 | 912 | 993 | 0 |
| Xeon 8573C | 15 | 9% | 1000 | 992 | 1150 | 822 | 968 | 0 |
| EPYC 9V74 | 20 | 12% | 968 | 961 | 1105 | 782 | 895 | 0 |
| Xeon 6973P-C | 10 | 6% | 892 | 892 | 991 | 725 | 816 | 0 |
| Xeon 6975P-C | 51 | 30% | 844 | 835 | 968 | 669 | 789 | 0 |
| EPYC 9V45 | 34 | 20% | 824 | 822 | 1014 | 672 | 855 | 0 |

All classes: 168 legs, mean 936 s, max 1248 s. The four legs over 1200 s are all EPYC 7763 (leg 6 twice: 1203 s and
1248 s, leg 1: 1204 s, leg 10: 1207 s). Setup (the "Run ./.github/actions/e2e-setup" step) is 149-178 s on a 7763.
The 8370C class (the only one besides the 7763 within 100 s of the line) is also an old-generation CPU.

Raw job seconds by class and leg (every leg of every run; leg membership shifts a little by head):

| class \ leg | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 7763 | 1204 | 1063, 1076, 1092, 1106, 1147 | 1089, 1140, 1184 | 1098, 1143, 1190 | 1137 | 1162, 1178, 1203, 1248 | 1049, 1133 | 1133 | 1047, 1078, 1086, 1148, 1168 | 1207 | 1050 | 1092, 1115, 1123, 1128, 1150, 1182 |
| 8370C | 1193 | - | 1142 | - | - | 1117 | - | 1124 | - | - | 988 | - |
| 8573C | 960, 1150 | 985 | 909, 1099 | 992 | 999 | 896 | 984, 1002, 1117 | 1052, 1092 | - | 886 | - | 881 |
| 9V74 | - | 992 | 975, 1000 | 870, 945 | 948, 968 | 897 | 867, 1073 | 930, 961, 1053 | - | 958, 1028, 1105 | 859, 986 | 918, 1029 |
| 6973P | 968 | 909 | 876 | - | 892 | 901 | 778 | - | 867, 900 | - | 842, 991 | - |
| 6975P | 902, 929, 941, 955, 960, 968 | 755, 854 | 824, 869, 883 | 825, 835, 836, 845, 851, 852, 862 | 796, 804, 813, 837, 864 | 822, 833, 839, 900, 915 | 749, 770 | 818, 819, 855, 863, 865 | 799, 800, 802, 802 | 821, 823, 826, 831, 860 | 793, 798, 810, 888 | 811, 821, 840 |
| 9V45 | 902, 929, 983 | 721, 794, 830, 857 | 756, 831 | 815 | 708, 738, 758, 822 | 871 | 686, 702, 811, 907 | 843, 849 | 732, 814, 869 | 816, 903, 940, 1014 | 699, 770, 837, 897 | 772, 840 |

The per-leg 7763 medians (1049-1204 s) leave 0-150 s to the line; every 7763 leg is within ~160 s of 1200 s. The full
per-run, per-leg rows (run, head, job, test step, setup, attempt) are in `evidence/raw.md`.

Balance, the spec's metric (slowest leg's median test step minus the mean of the legs' medians): per-leg median test
steps over the 14 runs are 780, 750, 745, 679, 656, 735, 689, 700, 691, 715, 683, 756 s; slowest 780 s, mean 714.9 s,
imbalance **65.1 s** (HEL-2087's measurement was 299.2 s on fewer samples; the 15 s line is still not met). The
per-run job spread (max minus min over the 12 legs of one run) has a median of 359 s and is dominated by which CPU class
each leg drew (`evidence/imbalance.md`).

## BEFORE: per spec file, 7763 against the other classes

Per-file test time is the sum of every result's duration, from `playwright-json-shard-*` (`evidence/perfile.tsv`;
median over runs on that class; 126 files have at least 3 samples on both). The median 7763 / other ratio is **1.34**
(file medians 1.14-1.88). The sleeps are the low-ratio files: `hel1578-home-changed-dot` 272.7 s on a 7763 against
237.1 s elsewhere (1.15), `hel1392-remount-request-burst` 140.4 against 131.5 s (1.07) and `hel1392-remount-staleness`
63.2 against 56.9 s: wall-clock waits do not scale with CPU.

Heaviest files on a 7763 (summed test seconds; weight = the table before this change):

| file | weight | n 7763 | median 7763 s | n other | median other s | ratio |
|---|---|---|---|---|---|---|
| hel1749-home-opening-skeleton-lines | 262 | 3 | 393.9 | 11 | 301.1 | 1.31 |
| hel1582-sweep-375-maximal | 271 | 5 | 349.4 | 9 | 257.0 | 1.36 |
| hel2029-backgrounds-pinned | 278 | 1 | 347.8 | 13 | 277.0 | 1.26 |
| hel1665-home-phone-stability-dark-dashboards-first | 232 | 4 | 299.8 | 10 | 224.5 | 1.34 |
| hel2029-backgrounds-render | 225 | 1 | 286.9 | 13 | 209.9 | 1.37 |
| focus-presence-guard | 195 | 6 | 285.2 | 8 | 206.7 | 1.38 |
| hel1578-home-changed-dot | 239 | 3 | 272.7 | 11 | 237.1 | 1.15 |
| hel813-mobile-touch-target-floor | 179 | 1 | 266.7 | 13 | 201.2 | 1.33 |
| hel2033-pipeline-resizable-panes-handles | 231 | 2 | 262.6 | 12 | 208.3 | 1.26 |
| hel1668-phone-sheet | 215 | 5 | 258.3 | 9 | 178.7 | 1.45 |

Calibration (`evidence/calib.tsv`, 33 successful 7763 legs): job seconds = about **225 s** + (sum of the leg's test
seconds) / 2 (mean overhead 231 s; setup is 149-178 s of it; leg 1's 312 s is the worker tail below).

## BEFORE: leg tails (D5)

Per leg and worker, the end offset of the last test (`evidence/tails.tsv`). The two workers end within 20 s of each
other on 7763 legs on average (mean gap 20.5 s, other classes 25.7 s), with one pattern: on leg 1,
`hel2029-backgrounds-pinned.spec.ts` (277 s on other classes, 348 s on a 7763) is the last file to finish in **14 of 14**
leg-1 samples (every class), with the other worker finishing 64-213 s earlier (11 of 14 over 110 s; the 7763 sample
1204 s: workers ended at 994 s and 799 s, 195 s apart). No other file is a repeat tail by more than ~110 s
(`hel2083-image-plates` 96-114 s in 3 of 12 leg-2 samples, `hel2083-image-readability` 64-86 s in 5 samples, in a
period when its leg also changed).

D5 decision: **take the split of `hel2029-backgrounds-pinned.spec.ts`** (task 3.3). It is the one measured serial tail:
its 227-line body is a single unit alphabetically late in its leg, so the second worker idles at the end. Splitting by
describe/loop block (pinned-body and user-colour/edit-mode tests in one file, the scrolled-rows leak tests in the other)
halves the largest serial unit; titles, viewports and themes stay as they are. The other files are not split.

## BEFORE: `plan 12` on 8e71ef77c (stale weights) and projection

`plan 12` on 8e71ef77c with the table of 5 runs from before the 12-leg change: 21-22 files and 1381-1386 weighted s per
leg, 18 files defaulted to the median (48 s). Projecting per file onto a 7763 (`evidence/proj-old.txt`; per-file 7763
median where at least 3 samples, else other-class median x 1.34, then 225 s + sum/2): 1079-1255 s (sum/2) and 1089-1365 s
(2-worker in-order makespan), mean about 1165 s, against the 1131 s observed mean on the main runs (the model is
conservative by ~3%).

## Regenerated weights (task 3.2)

Regenerated with `node scripts/e2e-shard.mjs weights --legs 12 --list evidence/list.json <runDir>...` (`list.json` is
`npx playwright test --list --reporter=json --project=dev` on this branch, so the re-attribution by title path is
current), from the five most recent main `ci.yml` runs whose latest attempt had all 12 e2e legs green with 12 reports:
49053094522 (db6bf22f6), 49049762490 (66f1049f2), 49040764743 (dac1cf676), 49033105325 (840d58e90), 49032421961
(611952caa). Run on this branch AFTER the 3.3 split so the split files are attributed by title path. The table is never
hand-edited. stderr (`evidence/weights2.err`): "re-attributed 60 result(s) of 12 test(s) away from the file the report
names", i.e. the 12 `scrolled rows are not legible ...` tests (5 results each) moved from `hel2029-backgrounds-pinned` to
`hel2029-backgrounds-scrolled`. Result: 265 rows; 17 new spec files that were defaulted before now carry a measured weight,
the two split files weigh 147 s (pinned) and 145 s (scrolled) where the one file weighed 293 s; after regeneration the plan
has exactly one defaulted file, `hel2094-shared-pipelines-palette-recents.spec.ts` (55 s, merged after the runs).

The regenerated table raises the planned load: `plan 12` was 1381-1386 weighted s per leg on the old table and is now
**1603-1607 s** (the old table was stale: the same five runs show 17,763-20,368 s of test time in total, 1,480-1,697 s per
leg). The weights are medians over runs on mixed CPU classes (about 20% of legs on a 7763), so they are not 7763 seconds.

## Split of hel2029-backgrounds-pinned (task 3.3, D5)

`hel2029-backgrounds-pinned.spec.ts` (28 tests) is split by test group into itself (12 `pinned body cell ...` tests and the
4 `scrimmed flat ...` pinned-fill tests, 16 in all) and `hel2029-backgrounds-scrolled.spec.ts` (the 12 `scrolled rows are not
legible ...` tests). Titles, viewports, themes and every assertion are unchanged: `playwright test --list` shows the same 28
titles before and after (`evidence/titles-*`), and a full local run of both files passed 28/28 (`green-e2e-2029.txt`, 1.8 min
at 2 workers). Both halves are separate serial units, so the 293 s unit that finished last in every leg-1 sample is now a
147 s and a 145 s unit.

## Task 3.1 / 4 / 5: the hook, its proof and the migrated specs

- Backend: 19 new ScalaTest cases (`TestHookRateLimitResetSpec` 12, `TestHooksConfigSpec` 4, `InMemoryRateLimiterResetSpec` 3),
  red as a compile failure first (`red-backend.txt`), green 19/19, then four mutations each shown failing named tests
  (`mutations-backend.txt`): mount unconditionally, ignore `K_SERVICE`, reset every key, exempt-always and no PAT refusal. The
  related rate-limit, CORS-expose and token specs ran 104/104 green (`backend-ratelimit-specs.txt`).
- Deploy scan: `scripts/check-no-e2e-test-hooks-in-deploy.mjs` (+ selftest, 9 cases; planting the flag in a cd-*.yml flag and
  comment, an infra script, a nested infra file, `Dockerfile` and `backend/Dockerfile` each fails naming the file and line; a
  mutation that disables the matcher fails 6 of them) wired into the `checks` job next to `check:deploy-env-no-emails`.
- e2e: the bare removal of the two hel1578 waits failed the spec at the sixth page load (`red-e2e.txt`); with
  `resetRateWindow(page)` in their place `hel1578-home-changed-dot` and `hel1392-remount-request-burst` pass in full (8/8,
  1.4 min at 2 workers, `green-e2e-1.txt`), on a lane backend from `e2e-backend.sh lane-start` (hook present). The
  twelve-pipelines test went from about 140 s of waits to 28.9 s in all.
- Disclosure, deviation from standing constraint C1 (red first, committed before the implementation): only the backend red
  (`red-backend.txt`) was committed before its implementation (41c784cea). The e2e red (`red-e2e.txt`) was committed in
  52d518ed5, the same commit as `e2e/support/rateWindowReset.ts` and the two spec migrations, not before them. The deploy
  scan's selftest landed in that same commit with the scan, and the `rateWindowReset` jest spec (b0ad261ee) was added
  after its helper. Their failing evidence is the mutation runs (`mutations-backend.txt`, the deploy-scan matcher mutation
  above, and the CI-throw mutation recorded in cycle 2). History is not rewritten; the red runs themselves are real.

## Task 1.5: per-file 7763 projection of the regenerated plan, and E1

Method (`evidence/project.mjs`, calibrated on 33 successful 7763 legs, `calib.tsv`): per file, the median test seconds on a
7763 where at least 3 samples exist (`perfile.tsv`), else (other-class median, else weight) x 1.34; a leg's job = 225 s +
the sum of its files' seconds / 2, with the D3 saving taken PER FILE (124 s off `hel1578-home-changed-dot`, 31 s off
`hel1392-remount-request-burst`, summed per leg; never 155 s off every leg). The second column is the same with the leg's files run
in order on two workers (a file is one serial unit), which adds the tail the plain half-sum ignores. The model ran about 3%
above the observed 7763 mean on the old plan (1165 s against 1131 s).

| option | legs | weighted s per leg | projected 7763 job, sum/2: mean / max / legs over 1150 / over 1200 | 2-worker makespan: mean / max / legs over 1150 / over 1200 |
|---|---|---|---|---|
| current matrix | 12 | 1603-1607 | 1169 / 1196 / 9 / 0 | 1212 / 1271 / 12 / 9 |
| legs-13 | 13 | 1481-1484 | 1097 / 1207 / 1 / 1 | 1136 / 1312 / 3 / 1 |
| legs-14 | 14 | 1374-1378 | 1034 / 1158 / 1 / 0 | 1078 / 1163 / 2 / 0 |

Per-leg rows are in `evidence/proj-final-12.txt`, `proj-final-13.txt`, `proj-final-14.txt` (D3 savings applied; the plans
are `plan12-final.txt` etc.). On the current 12 legs 9 of 12 legs project above 1150 s on a 7763 even by the plain half-sum
(1141-1196 s), and 12 of 12 above it with the two-worker tail, so **E1 fires** (design D6): the regenerated plan is the same
total work spread over the same number of legs, and the per-leg load has grown about 16% since the table HEL-2087
regenerated (new specs, a stale table) while the D3 cut removes about 155 s of worker time in all. The matrix is not changed
here: leg count is an owner decision (design D6, E1). The projection for legs-13 and legs-14 is for the same regenerated
weights; a 13- or 14-leg `plan` would also need `--legs` in the regeneration command, which does not change the table.

## Cycle 2 (owner rulings legs-14 and change-spec-line, 2026-12-12)

### Was the old weights table stale? (verified, claim refined)
Cycle 1 said "stale" for the jump from 1381-1386 (old table, `plan 12` on the branch base) to 1603-1607 weighted s per
leg (regenerated). Checked against the two tables and their source runs (`runtotals.mjs`, `git show 8e71ef77c:e2e/shard-weights.tsv`):
- Old table: 244 rows, sum 15745 s, from runs 48880871132 48854048740 48793309105 48741413898 48733750326 (all 8-leg or
  fewer reports, 15012-16425 total test s per run, 0-2 legs on an EPYC 7763 of 8). New table: 262 rows, sum 19215 s, from
  49053094522 49049762490 49040764743 49033105325 49032421961 (12 legs, 17763-20368 total test s, 2-6 legs on a 7763 of 12).
- Of the +3470 s: 1564 s are the 18 files added since (each used to default to 48 s in `plan`); 1906 s (+12.1%) are the
  244 files in both tables (121 up by more than 10%, 21 down by more than 10%). Largest per-file growth: focus-presence-guard
  195 to 287, hel1665-home-phone-stability-light-summary-first 181 to 256, hel1583-glass-nav-dark 92 to 158.
- Cause of the 12.1%: the new source runs drew more legs on the slow EPYC 7763 (up to 6 of 12 against at most 2 of 8), so
  the same files cost more seconds; plus real spec growth. "Stale" is therefore right only for the 18 missing files (they
  were defaulted); the rest of the jump is CPU mix, which the weights (medians over five runs) now carry.
- Consequence: the 1603-1607 figure is in 7763-heavy seconds; the model comparison for E1 used per-file 7763 medians.

### 14-leg weights and plan
Command (unchanged inputs, no new runs): `node scripts/e2e-shard.mjs weights --legs 12 --list list3.json <5 run dirs>` with
`list3.json` = `npx playwright test --list --reporter=json --project=dev` on the merged tree (merge of origin/main
`e2d6bd2e1`). Source runs 49053094522 49049762490 49040764743 49033105325 49032421961 (12 legs each, hence `--legs 12`;
weights are per-file sums so they do not depend on the matrix size). Output identical to the committed
`e2e/shard-weights.tsv`. Stderr (60 re-attributed results, pinned to scrolled) in evidence `weights3.stderr.txt`.

`node scripts/e2e-shard.mjs plan 14` (evidence `plan14-merged.txt`): legs weighted 1374, 1375, 1375, 1375, 1377 ... 1378 s
(spread 4 s, under the 15 s plan line of the modified spec); one defaulted file, hel2094-shared-pipelines-palette-recents
(55 s, new on main after the source runs).

### Full backend suite (cycle 2)
`cd backend && DATABASE_URL=<lane db> DB_USER=matt HELIO_TEST_SHARD_COUNT=16 HELIO_TEST_SHARD_INDEX=<0..15> nice -n 19 sbt -J-Xmx3g testFull`,
one shard per run (each under the 600 s tool timeout), run on the merged tree. All 16 shards EXIT=0, 0 failed; 13,079
tests succeeded, 16 canceled (assumption-skipped). Summaries in evidence `testfull/shard-N-summary.txt`.

### resetRateWindow fallback (cycle 2)
`scripts/lib/rateWindowReset.spec.ts` (jest, fake page): 4 cases pass (204 returns without waiting and sends the CSRF header;
404 with CI unset waits `RATE_WINDOW_WAIT_MS` and does not throw; 404 with CI set throws naming
`HELIO_E2E_TEST_HOOKS=true`; any other status throws). Mutation: dropping `&& !process.env.CI` fails the CI-throw case
(evidence `fallback-green.txt`, `fallback-mutation.txt`).

## AFTER (PR 1451, 14 legs, five counting attempts)
Counting attempts on PR 1451 (all 14 legs green, ordinary pushes only, no `gh run rerun`): 49073166508 (b0ad261ee, first
push), 49075814887 (dd8107c65, evidence commit), 49077583305 (772340267, merge of origin/main), 49080206775 (8b2960e78,
evidence commit), 49083201214 (7a0ecee23, evidence commit). Raw rows: evidence `legs-pr.tsv`; tables generated by
scratch `after.mjs` (job s / test step s / setup s per leg; the CPU is the record's `cpu_model`).
Merge of origin/main (4b39fefb3): `plan 14` now has five defaulted files (hel2094 palette-recents, four hel2097 move-picker
specs, 55 s each; they have no main-run rows yet), planned weighted load 1389-1395 s per leg (spread 6 s).
Fourth counting attempt: 49080206775 (8b2960e78, evidence commit).

(Note: attempts 1 and 2-5 use different partitions of the same weight table: attempt 1 ran before the first merge of
origin/main, the rest after, with five new defaulted spec files.)

### Per attempt (latest successful job of each leg; counting = all 14 legs green)

| run | slowest leg (job s) | mean leg (job s) | slowest CPU | legs on 7763 | max 7763 job s |
|---|---|---|---|---|---|
| 49073166508 | 1072 (leg 13) | 863 | EPYC 7763 | 3 | 1072 |
| 49075814887 | 1036 (leg 6) | 829 | EPYC 7763 | 2 | 1036 |
| 49077583305 | 1105 (leg 13) | 893 | EPYC 7763 | 5 | 1105 |
| 49080206775 | 1210 (leg 1) | 878 | EPYC 7763 | 3 | 1210 |
| 49083201214 | 1139 (leg 9) | 863 | EPYC 7763 | 3 | 1139 |

### Raw legs (job s / test step s / setup s / CPU)

| run | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 49073166508 | 1031/837/154 EPYC 7763 | 980/789/155 EPYC 7763 | 771/588/134 Xeon 6975P-C | 902/737/125 EPYC 9V74 | 808/630/133 EPYC 9V74 | 821/654/126 EPYC 9V74 | 897/703/144 EPYC 9V74 | 787/623/120 EPYC 9V45 | 794/636/118 EPYC 9V45 | 808/629/131 Xeon 6975P-C | 805/646/116 Xeon 6975P-C | 816/639/134 Xeon 6975P-C | 1072/874/157 EPYC 7763 | 791/611/133 Xeon 6975P-C |
| 49075814887 | 739/582/113 EPYC 9V45 | 823/646/130 EPYC 9V74 | 767/582/135 Xeon 6975P-C | 763/609/115 Xeon 6975P-C | 970/771/155 EPYC 7763 | 1036/836/157 EPYC 7763 | 776/621/118 Xeon 6975P-C | 705/529/132 Xeon 6975P-C | 772/595/132 Xeon 6975P-C | 762/604/117 EPYC 9V45 | 904/735/128 EPYC 9V74 | 913/746/129 EPYC 9V74 | 794/624/126 Xeon 6975P-C | 885/716/131 EPYC 9V74 |
| 49077583305 | 836/656/137 EPYC 9V74 | 777/594/136 Xeon 6975P-C | 718/557/118 Xeon 6975P-C | 1086/889/159 EPYC 7763 | 999/798/164 EPYC 7763 | 759/580/132 Xeon 6975P-C | 781/621/123 Xeon 6975P-C | 953/762/155 EPYC 7763 | 748/594/116 Xeon 6975P-C | 874/704/132 EPYC 9V74 | 1077/884/156 EPYC 7763 | 949/771/135 EPYC 9V74 | 1105/901/165 EPYC 7763 | 845/687/116 Xeon 6973P-C |
| 49080206775 | 1210/982/180 EPYC 7763 | 750/589/119 Xeon 6975P-C | 710/566/105 EPYC 9V45 | 803/638/121 Xeon 6975P-C | 829/656/129 EPYC 9V74 | 820/651/122 EPYC 9V45 | 897/725/131 Xeon 6973P-C | 994/788/163 EPYC 7763 | 805/616/148 Xeon 6975P-C | 1036/819/169 EPYC 7763 | 1022/840/139 INTEL XEON PLATINUM 8573C | 803/625/133 Xeon 6975P-C | 796/605/143 Xeon 6975P-C | 815/637/131 Xeon 6975P-C |
| 49083201214 | 762/587/131 Xeon 6975P-C | 768/605/121 Xeon 6975P-C | 1067/856/168 EPYC 7763 | 911/727/132 EPYC 9V74 | 758/595/119 Xeon 6975P-C | 729/545/137 Xeon 6975P-C | 757/582/132 Xeon 6975P-C | 1004/787/168 EPYC 7763 | 1139/930/163 EPYC 7763 | 821/633/142 Xeon 6975P-C | 732/582/107 EPYC 9V45 | 904/725/133 EPYC 9V74 | 798/617/136 Xeon 6975P-C | 926/746/131 EPYC 9V45 |

### Per CPU class (all counting legs)

| CPU | legs | share | mean job s | max job s | legs > 1200 s |
|---|---|---|---|---|---|
| EPYC 7763 | 16 | 23% | 1047 | 1210 | 1 |
| INTEL XEON PLATINUM 8573C | 1 | 1% | 1022 | 1022 | 0 |
| EPYC 9V74 | 14 | 20% | 875 | 949 | 0 |
| Xeon 6973P-C | 2 | 3% | 871 | 897 | 0 |
| EPYC 9V45 | 8 | 11% | 784 | 926 | 0 |
| Xeon 6975P-C | 29 | 41% | 776 | 821 | 0 |

Counting attempts: 5; legs: 70; legs over 1200 s: 1; max job s: 1210
Measured imbalance (slowest leg's median test step minus mean of the legs' medians): 99.1 s (reported, not bounded)

### Slowest CPU class seen and the spec lines
- Slowest class (the five counting attempts' figures; the later post-merge run 49167704578 saw a 1319 s 7763 leg, see the
  fourth-merge section below): AMD EPYC 7763 (16 of 70 legs, 23%; mean 1047 s, max 1210 s). Every other class: at most 1022 s.
- Planned weighted-load spread from `plan 14` (the modified balance line): 6 s (1389-1395 weighted s per leg), at most 15 s. Met.
- Measured imbalance (slowest leg's median test step minus the mean of the legs' medians), report-only: 99.1 s over the five
  attempts (it follows which CPU class each leg drew, not the plan; before: 65.1 s on 12 legs over the 14 main runs of the BEFORE set).
- "Every leg under 1200 s on EPYC 7763 across at least 5 counting attempts": NOT met. 15 of 16 7763 legs were under 1200 s
  (max 1139 s apart from one); one leg, attempt 4 leg 1, took 1210 s (test step 982 s, setup 180 s). Before this change 4 of
  33 7763 legs were over 1200 s (max 1248 s); the 7763 mean moved from 1132 s to 1047 s. The post-merge main watch is the
  confirming measurement.

### Why leg 1 (investigation, owner ruling investigate-leg-1)
Hypothesis (unverified claim from the brief): the node_modules/apt cache-save inputs only `matrix.shard == 1` receives slow leg 1.
- Cache save: the save steps in `.github/actions/e2e-setup/action.yml` require `github.event_name == 'push'` and
  `github.ref == 'refs/heads/main'` and a restore miss, so on PR runs they never execute. On main (14 12-leg runs, leg 1
  n=16) leg 1's setup median is 129 s against 133 s for the other legs. Refuted as a cause for PR attempts and not visible on main.
- Leg 1 is not systematically the slowest: the slowest 7763 leg per attempt was leg 13, 6, 13, 1, 9. Per-step medians over
  the PR runs (evidence `steps.tsv`): setup 145 s vs 132 s, test step 746 s vs 642 s for leg 1 vs the others, which comes from
  the two attempts where leg 1 drew a 7763.
- By class, leg 1's test step vs the other legs of the same class (`leg1-vs-others.md`): 9V74 0.92x, 9V45 0.93x, 6975P-C 0.97x
  (leg 1 faster than the rest), 7763 1.10x from two samples (837 s, ordinary; 982 s, the outlier). So the content of leg 1 is
  not heavier than the others.
- The outlier (49080206775 leg 1): its per-file seconds sum to 1911 s against a plan weight of 1392 s (1.37x); the same
  files that also ran on leg 1 in attempt 1 (also a 7763) took 1.02-1.35x as long (`leg1-files-...md`); the other 7763 legs
  of that run were 1.13-1.18x. The runner record shows no steal, iowait 0.23 %, 88 % CPU busy, no swap
  (`leg1-load-49080206775.txt`), the same as the two comparison 7763 legs. A uniform per-file slowdown on one VM with no
  visible contention is runner variance, not spec content.
- On the 12-leg main runs the leg-1 test median was 784 s vs 728 s (+8 %): that was the old pinned-backgrounds tail, which
  this PR split (D5).
- Conclusion: no cheap, testable fix; the cause is per-VM variance on the slowest class. Not changed: matrix count (14),
  weights, partition. 

### Third merge of origin/main (112445887, includes the schedule side-list and move-picker work)
No conflicts. `plan 14` (evidence `plan14-merge3.txt`): 1394-1399 weighted s per leg, spread 5 s (at most 15 s). Six
defaulted files at 55 s each, none with a main-run row yet: hel2094 palette-recents, hel2096 shared-pipeline-schedule-sidelist
(new since the last check) and four hel2097 move-picker specs. The five counting attempts above predate this merge; the
planned spread is unchanged in kind and the measured results are not re-taken.

### Fourth merge of origin/main (bd51630fc) and the owner's acceptance (cycle 3)
No conflicts; `e2e/shard-weights.tsv` untouched by the merge. `plan 14` (evidence `plan14-merge4.txt`): 1418-1422 weighted s
per leg, spread 4 s (at most 15 s). Twelve defaulted files at 55 s each (no main-run row yet): hel2094 palette-recents,
hel2096 schedule-sidelist, four hel2097 move-picker specs, hel2103 gradient-error-banner, hel2106 empty-folder-width, hel2107
folder-header-heights, hel2108 folder-move-error, hel2111 contrast-guard-boot-wait, state-surface-contrast-guard-narrow-1000.
`e2e/support/db.cjs` (HEL-2049) was verified in the merged code: it reads `E2E_DATABASE_URL` else `DATABASE_URL`, plus `DB_USER`.
Leg factor of the slow leg: 1210 s / 878 s (mean leg of run 49080206775) = 1.38x.
Owner ruling (escalation HEL-2093-1797156580842-164120, events.jsonl line 48, `answer_source` human, 2026-12-13):
accept-and-deliver. The owner accepted that the criterion "every leg under 1200 s on EPYC 7763 across 5 counting attempts"
is not met (1 of 16 7763 legs at 1210 s).

### Post-merge observation: run 49167704578 on c88ca3aa3 (not a counting attempt)
All green, 26 of 26 jobs. It ran after the fourth merge and the skeptic-note fixes, on the 14-leg matrix with the weights
unchanged. Raw e2e leg job walls from the GitHub API (`/actions/runs/49167704578/jobs?filter=latest`), leg: seconds:
1: 765, 2: 886, 3: 752, 4: 1043, 5: **1319**, 6: 762, 7: 1026, 8: 717, 9: 803, 10: 1078, 11: 768, 12: 1087, 13: 1074, 14: 1086
(mean leg 940 s). Leg 5 ran on an EPYC 7763 and took 1319 s: 119 s over 1200 s, 1.40x the run's mean leg, and 181 s under
the 25-minute timeout (1500 s). CPU classes below are read from each leg's `e2e-runner-shard-N/identity.txt` (`cpu_model`),
not from any report. Five legs ran on an EPYC 7763: legs 5, 7, 10, 12 and 13 at 1319, 1026, 1078, 1087 and 1074 s (7763 mean
1116.8 s); only leg 5 was over 1200 s. The others: legs 1, 3, 6, 8 and 9 Xeon 6975P-C (765, 752, 762, 717, 803 s), leg 2
EPYC 9V74 (886 s), leg 4 Xeon 8573C (1043 s), leg 11 EPYC 9V45 (768 s), leg 14 Xeon 8370C (1086 s). This is a second 7763 leg
over the 20-minute line; it is not part of the five counting attempts and is not folded into their tables.
Run 49172184107 on the next head e020e8cac (all green, also not a counting attempt; leg walls 1017, 757, 783, 842, 1225, 776,
896, 682, 828, 904, 770, 1055, 1063, 827 s, mean 887.5 s; classes again from the runner artifacts): leg 5 ran on an EPYC 7763
at 1225 s (25 s over 1200 s); the other 7763 leg, leg 13, took 1063 s; leg 12 was the Xeon 8370C (1055 s). Leg 5 was over
1200 s on a 7763 in two consecutive green runs, so the HEL-2131 weight regeneration should look at leg 5's file set.
Owner ruling (escalation HEL-2093-1797199655370-296404, events.jsonl line 61, `answer_source` human): accept-and-deliver,
for this observation as well. Standalone follow-up HEL-2131: regenerate the weights from post-merge main runs (12 defaulted
files and the post-merge CPU mix).
