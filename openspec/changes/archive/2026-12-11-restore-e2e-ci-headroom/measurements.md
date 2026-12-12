# Measurements (HEL-2087)

Job wall = `completed_at - started_at` of the leg's job for that attempt (GitHub API). CPU model from each leg's
`e2e-runner-shard-<n>/identity.txt` (`cpu_model:`), matched to the attempt by artifact creation time inside the job
window. Attempts of one run are the HEL-1772 precedent for "sequential runs". Raw rows, scripts and logs stay in run
evidence (`.concertino/scratch/HEL-2087/`: `legs.tsv`, `substeps.tsv`, `fetch-reports.sh`, `specstats.mjs`).

## BEFORE (8 legs), 25 main runs 47917558893..48880871132, 33 run-attempts, 264 legs

| CPU class | legs (share) | success | failure | cancelled at 25 min | mean job, success (min) | max job, success (min) | success legs > 20 min | mean suite (min) | mean setup |
|---|---|---|---|---|---|---|---|---|---|
| Intel Xeon 6975P-C | 123 (47%) | 121 | 2 | 0 | 16.9 | 20.3 | 2 of 121 | 14.0 | 129 s |
| AMD EPYC 9V74 | 58 (22%) | 58 | 0 | 0 | 19.8 | 24.1 | 24 of 58 | 16.8 | 136 s |
| AMD EPYC 7763 (slowest class) | 46 (17%) | 35 | 1 | 10 | 22.7 | 24.9 | 34 of 35 | 19.4 | 161 s |
| AMD EPYC 9V45 | 14 (5%) | 14 | 0 | 0 | 16.5 | 19.2 | 0 of 14 | 14.0 | 112 s |
| Intel Xeon Platinum 8573C | 13 (5%) | 13 | 0 | 0 | 20.6 | 22.6 | 9 of 13 | 17.5 | 145 s |
| Intel Xeon Platinum 8370C | 5 (2%) | 4 | 0 | 1 | 22.7 | 24.6 | 4 of 4 | 19.4 | 157 s |
| Intel Xeon 6973P-C | 5 (2%) | 5 | 0 | 0 | 18.4 | 19.5 | 0 of 5 | 15.5 | 129 s |

Source: `legs.tsv` of the orchestrator planning measurement, recounted per class (success legs only, `job_s`). This
corrects the planning table: the Xeon 6975P-C row has 121 success and 2 failures (run 48741413898 attempt 1 leg 6 and
run 48723777012 attempt 1 leg 6), not 123 and 0, and the before mean/max seconds in the "before" columns below are
measured values, not minutes times 60. 27 of 33 run-attempts had at
least one EPYC 7763 leg; 10 of 11 cancelled legs ran on 7763, 1 on 8370C. Slowest classes seen: EPYC 7763 and Xeon
Platinum 8370C (5 samples).

Per run (counting attempts only, 8 of 8 legs green), slowest and mean leg job wall in s, with the slowest leg's CPU:

| run (attempt) | slowest | mean |
|---|---|---|
| 48880871132 (2) | 1399, leg 3, EPYC 9V74 | 1127 |
| 48854048740 (2) | 1477, leg 6, 8370C | 1224 |
| 48793309105 (2) | 1492, leg 8, EPYC 7763 | 1237 |
| 48741413898 (2) | 1413, leg 8, EPYC 9V74 | 1191 |
| 48733750326 (2) | 1398, leg 6, EPYC 7763 | 1191 |

### D5a before: per-leg median / max over those 5 counting attempts (s)

| leg | job median | job max | `Run e2e suite` median | max |
|---|---|---|---|---|
| 1 | 1195 | 1397 | 1002 | 1203 |
| 2 | 1075 | 1327 | 890 | 1129 |
| 3 | 1218 | 1399 | 1036 | 1222 |
| 4 | 1148 | 1175 | 961 | 995 |
| 5 | 1031 | 1435 | 868 | 1229 |
| 6 | 1151 | 1477 | 993 | 1277 |
| 7 | 1097 | 1280 | 910 | 1098 |
| 8 | 1371 | 1492 | 1189 | 1298 |

5-run imbalance (slowest leg's median test step minus the mean of the legs' medians): 1189 - 981.1 = **207.9 s**.
25-run imbalance over the counting attempts in the window (24 of 33 run-attempts qualified, every leg green):
907 - 878.0 = **29.0 s** (per-leg medians 841-907 s). The 5-run figure is larger because those five attempts are
the whole-run reruns after a flaky first attempt and carry the runner-class mix of that moment; both are reported.

### Named as not met / not like-for-like

- Same-window count-based control: not met (no count-based sharding has existed since HEL-1361).
- The 15 s imbalance line: not met before (accepted at HEL-1361); the after value is reported below.
- Before vs after imbalance is not like-for-like: a 12-leg leg holds about 2/3 of an 8-leg leg's weight (1311-1314 vs
  1967-1970 weighted s in `plan`), so the spread in seconds is expected to shrink on its own.
- Weights changed during the before window (HEL-2067, HEL-2074); class means mix assignments.
- Before leg counts per class are not like-for-like with after: attempts of one run are not independent runs.

## Weights (task 3)

Regenerated with `weights --legs 8 --list` from runs 48880871132, 48854048740, 48793309105, 48741413898,
48733750326 (the 5 most recent main `ci.yml` runs whose latest attempt has all 8 e2e legs green with 8 reports; all
five are whole-run reruns; artifacts matched to the attempt by creation time). stderr: empty (no moved, stale or
dropped names). Table diff: 9 rows added (`hel2029-backgrounds-*`: color-kind 57, editor-indicator 20, editor-share 62,
header 62, maskless 94, pinned 278, render 225, seam 36, wiring 19 s), 0 removed, 163 changed of 239 rows (the 8-leg
table of HEL-2074 predates the faster runner mix and those specs). Rows per source spec: `hel2029-*` is in 3 of the 5
runs (merged at 6310080b9, run 48793309105), `hel2048-*` in 4 of 5, `hel2035-*` in 5 of 5. `plan 12` after the
regeneration: legs 1311-1314 weighted s (20-21 files), no `defaulted` file.

## AFTER (12 legs): final set, 5 counting attempts, 60 legs

**The spec's 20-minute line is NOT met on EPYC 7763 runners.** In this change's PR runs, 3 of the 12 legs that ran on
an EPYC 7763 were over 1200 s: leg 1 took 1271 s, 1203 s and 1245 s (all three on a 7763; leg 1 is the leg with the
heaviest 7763 overrun). The other nine 7763 legs ran 1009-1129 s. Owner ruling `accept` (2026-12-12; escalation id
`HEL-2087-1797036005442-7d44c3`, `escalation.answered`, `answer_source: human`, in
`.concertino/runs/HEL-2087/events.jsonl`) accepted this result and settles C1 for this run. The post-merge main watch
(5 consecutive all-green main runs) is the confirming measurement and is not claimed here.

PR: https://github.com/matto00/helio/pull/1429 (draft). Heads measured (3 distinct commits, one tree outside
`openspec/` and the jest-only merge):
- `db8144b641db8d608f8e7f8cee53e2ab035ff493`: run 48898806881 attempts 1 and 2.
- `6167900f7064b20dd2845133224313390e054259`: run 48907373046 attempt 1; `git diff db8144b64 6167900f7 -- . ':!openspec'`
  is empty (it differs only in `openspec/`).
- `3ab2a820e5cf88f3d7b672a5c4a4b42bbd107cd9` (merge of origin/main 3dda7b08b, HEL-2086, jest/npm test only): run
  48913757169 attempts 1 and 2. `git diff origin/main HEAD -- . ':!openspec'` still lists exactly the 6 files this
  change edits (`ci.yml`, `MISTAKES.md`, `e2e/README.md`, `e2e/shard-weights.tsv`, `playwright.config.ts`,
  `scripts/e2e-shard/reports.mjs`).

Counting attempts (every one of the 12 e2e legs green, every report and runner record present; attempts of one run are
the HEL-1772 precedent for sequential runs):

| run (attempt) | slowest leg | mean leg | max queue delay of any leg (start - run created) |
|---|---|---|---|
| 48898806881 (1) | 1271 s, leg 1, EPYC 7763 | 920 s | 185 s |
| 48898806881 (2) | 1203 s, leg 1, EPYC 7763 | 897 s | n/a (rerun) |
| 48907373046 (1) | 1129 s, leg 4, EPYC 7763 | 870 s | 337 s |
| 48913757169 (1) | 1245 s, leg 1, EPYC 7763 | 917 s | 813 s |
| 48913757169 (2) | 1091 s, leg 10, EPYC 7763 | 918 s | n/a (rerun) |

Measurement reruns (whole-run `gh run rerun <runId>`, NOT C11 failure reruns): run 48898806881 attempt 2 and run
48913757169 attempt 2. No C11 failure rerun was made. `docker-image` failed once in 48898806881 attempt 1 (Maven
launcher-jar download, unrelated; it is not an e2e leg and the measurement rerun was green).
Attempt-2 queue delay is not measurable from the run's `created_at`; for attempt 1 the extra legs (9-12) queued up
to 813 s on a busy account, which job wall excludes.

### Per CPU class (60 legs; success 60, failure 0, cancelled 0)

| CPU class | legs (share) | mean job (s) | max job (s) | legs over 1200 s | before mean / max (s, success) |
|---|---|---|---|---|---|
| EPYC 7763 (slowest class seen) | 12 (20%) | 1113 | 1271 | 3 of 12 (all leg 1) | 1364 / 1495 |
| Xeon 6975P-C | 27 (45%) | 813 | 870 | 0 | 1012 / 1218 |
| EPYC 9V74 | 8 (13%) | 933 | 1046 | 0 | 1186 / 1443 |
| Xeon Platinum 8573C | 5 (8%) | 946 | 986 | 0 | 1239 / 1354 |
| Xeon 6973P-C | 4 (7%) | 909 | 1030 | 0 | 1102 / 1170 |
| EPYC 9V45 | 4 (7%) | 775 | 810 | 0 | 991 / 1151 |
| Xeon Platinum 8370C | 0 | - | - | - | 1363 / 1477 |

The 8370C was NOT observed in the after set. The 7763 was observed (12 legs), so the 7763 figures are measured, not
projected. 7763 mean fell from 1364 s to 1113 s (-18%) and its max from 1495 s to 1271 s (before figures: success legs only, `job_s` from `legs.tsv`); no leg was cancelled or
failed, against 10 cancelled 7763 legs before. Per-leg raw rows: scratch `after-cpu.tsv`.

### D5a after: per-leg median / max over the 5 counting attempts (s)

| leg | job median | job max | `Run e2e suite` median | max |
|---|---|---|---|---|
| 1 | 1203 | 1271 | 1001 | 1062 |
| 2 | 792 | 1052 | 618 | 839 |
| 3 | 833 | 1117 | 649 | 915 |
| 4 | 932 | 1129 | 746 | 928 |
| 5 | 803 | 986 | 624 | 799 |
| 6 | 845 | 940 | 662 | 764 |
| 7 | 776 | 1009 | 590 | 817 |
| 8 | 855 | 975 | 672 | 796 |
| 9 | 859 | 1046 | 689 | 846 |
| 10 | 984 | 1109 | 805 | 907 |
| 11 | 852 | 1029 | 690 | 838 |
| 12 | 831 | 925 | 676 | 741 |

After imbalance (slowest leg's median test step minus the mean of the legs' medians): 1001 - 701.8 = **299.2 s**.
The 15 s line is NOT met. Leg 1 is the outlier: it landed on a 7763 in 3 of 5 attempts, and its work is about 1.36x its
weighted seconds on that class (attempt 2 of run 48898806881: 1781 s of test time against 1312 weighted s; the largest
files ran `hel2029-backgrounds-pinned` 349 s vs 278 weighted, `hel1668-schema-panel-copy` 184 vs 141,
`hel1632-live-output-server-step-and-screenshots` 166 vs 119). Excluding leg 1 the other 11 legs' median test steps are
590-805 s. Not like-for-like with the 8-leg before (207.9 s over 5 runs, 29.0 s over 24 counting attempts): the before
24-attempt figure averaged runner classes over many runs, and neither before value is a same-window count-based control.

### Main-branch 8-leg context (not this branch)

Main run 48907675935 (merge 3dda7b08b, 8 legs, attempt 1): `e2e (3)` was cancelled at 1520 s on a Xeon Platinum 8370C
(test step 1324 s); `e2e (1)` failed after 1049 s on a Xeon 6975P-C (the failing test name was not verified here);
`e2e (7)` took 1422 s on a second 8370C and `e2e (6)` 1410 s on an 8573C. This confirms the 8370C is the other slow
class, and it was not seen in the 12-leg set. It is context for the post-merge watch, not a measurement of this change.

### Interim record (first two attempts, written before the ruling)

Measured commit at that time: `db8144b641db8d608f8e7f8cee53e2ab035ff493`
(no origin/main movement since a599a03f3; the merge of origin/main was a no-op).

Counting attempts so far (every one of the 12 e2e legs green, every report and runner record present). The
`docker-image` job failed in attempt 1 on an unrelated Maven download (`failed to download launcher jar:
repo1.maven.org`), so `ci-complete` failed; it is not an e2e leg. Attempt 2 is the whole-run measurement rerun
(`gh run rerun 48898806881`, a MEASUREMENT RERUN, not a C11 failure rerun) and went green.

| run (attempt) | slowest leg | mean leg | max queue delay (leg start - run created) |
|---|---|---|---|
| 48898806881 (1) | 1271 s, leg 1, EPYC 7763 | 920 s | 185 s |
| 48898806881 (2) | 1203 s, leg 1, EPYC 7763 | 897 s | n/a (see below) |

Attempt 2's legs started 1372-2196 s after the original run's creation (it is a rerun); relative to its own first leg
the last leg started 824 s later, so queueing for the extra legs is real on a busy account; job wall (the
requirement) excludes queue time.

### Per-leg, both attempts (job wall s / `Run e2e suite` s / setup s; CPU)

| leg | attempt 1 | attempt 2 |
|---|---|---|
| 1 | 1271 / 1062 / 166, EPYC 7763 | 1203 / 1001 / 159, EPYC 7763 |
| 2 | 804 / 618 / 139, 6975P-C | 772 / 618 / 114, EPYC 9V45 |
| 3 | 828 / 646 / 134, 6975P-C | 833 / 649 / 137, 6975P-C |
| 4 | 813 / 659 / 116, 6973P-C | 932 / 746 / 138, EPYC 9V74 |
| 5 | 986 / 799 / 145, 8573C | 889 / 715 / 129, EPYC 9V74 |
| 6 | 853 / 666 / 137, 6975P-C | 845 / 660 / 136, 6975P-C |
| 7 | 1009 / 817 / 153, EPYC 7763 | 961 / 769 / 145, 8573C |
| 8 | 855 / 672 / 135, 6975P-C | 844 / 661 / 135, 6975P-C |
| 9 | 1041 / 831 / 162, EPYC 7763 | 859 / 689 / 127, 8573C |
| 10 | 822 / 633 / 139, 6975P-C | 870 / 674 / 147, 6975P-C |
| 11 | 852 / 690 / 124, EPYC 9V74 | 942 / 740 / 155, 8573C |
| 12 | 905 / 741 / 127, EPYC 9V74 | 809 / 645 / 120, 6975P-C |

### Per CPU class (24 legs, 2 attempts; all legs success, 0 failure, 0 cancelled)

| CPU class | legs (share) | mean job (s) | max job (s) | legs > 1200 s | before mean / max (s, success) |
|---|---|---|---|---|---|
| EPYC 7763 (slowest seen before) | 4 (17%) | 1131 | 1271 | 2 of 4 (1271, 1203; both leg 1) | 1364 / 1495 |
| Xeon 6975P-C | 10 (42%) | 836 | 870 | 0 | 1012 / 1218 |
| EPYC 9V74 | 4 (17%) | 895 | 932 | 0 | 1186 / 1443 |
| Xeon Platinum 8573C | 4 (17%) | 937 | 986 | 0 | 1239 / 1354 |
| Xeon 6973P-C | 1 (4%) | 813 | 813 | 0 | 1102 / 1170 |
| EPYC 9V45 | 1 (4%) | 772 | 772 | 0 | 991 / 1151 |
| Xeon Platinum 8370C | 0 | - | - | - | 1363 / 1477 (4 success; not observed after) |

The slowest class (EPYC 7763) WAS observed after (4 legs). Leg 1 landed on a 7763 in both attempts and was the
only leg over 1200 s (1271 s and 1203 s, the second by 3 s); the other two 7763 legs ran 1009 s and 1041 s (legs 7 and 9
of attempt 1). Leg 1's work is 1781 s of test time against 1312 weighted s in attempt 2 (1.36x, the
7763 factor), with `hel2029-backgrounds-pinned` 349 s actual vs 278 weighted, `hel1668-schema-panel-copy` 184 vs 141,
`hel1632-live-output-server-step-and-screenshots` 166 vs 119: on the 7763 each file is 1.2-1.5x its cross-class
median weight, and leg 1 holds the largest share of them.

### After imbalance (D5a), 2 attempts only (below the 5 required)

Per-leg median test step (mean of 2): leg 1 1031.5 s, others 618-793 s; mean of medians 725.0 s; imbalance
1031.5 - 725.0 = **306.5 s**, entirely leg 1's runner class (7763 both times). Not like-for-like with before, and
over the 15 s line: the 15 s clause is NOT met.

### Status against D5b

A counting after leg (leg 1, EPYC 7763) was over 1200 s in the first 2 of 2 attempts (1271 s, 1203 s). No D4 cut was
taken (profile.md: none keeps every test's intent), so the executor escalated (options more-legs-13, more-legs-14,
accept, halt). The owner answered `accept` (escalation id `HEL-2087-1797036005442-7d44c3`); the final set above
completes the 5 counting attempts, and the AC3 verdict is: NOT met on EPYC 7763, met on every other class seen.
