# HEL-2152 profile: e2e shard balance with HEL-2131's weights, and what the new weights are expected to do

All times are seconds. Job = `completed_at - started_at` of the leg's own job (queueing excluded); step = the
"Run e2e suite" step. CPU model from each leg's `e2e-runner-shard-N/identity.txt`. Printed by `gen-profile.mjs`
(copy in `.concertino/runs/HEL-2152/evidence/`). Medians and means are taken unrounded and rounded only when printed.
"Before" columns are quoted from HEL-2131's archived `profile.md` (14 runs with the table it replaced, taken on an
older tree with fewer specs, so before against after is not a controlled comparison).

## Sets

The `e2e-ci-sharding` spec asks for at least 5 sequential main runs. Read here as runs in commit order, where a run
that does not count (red, cancelled, or green only on a later attempt) is skipped and never replaced by reordering.

- **Set A (strictly consecutive, no run of any kind between them):** 49392493064, 49408307732, 49419575016, 49441982033, 49457140179.
- **Set B (the 13 newest counting runs, 50933026154 to 51569284925):** 50933026154, 50941895767, 50951827158, 50959858033, 51167930242, 51178706427, 51187775363, 51309935062, 51408157168, 51477269331, 51489294973, 51558927271, 51569284925.
  The window holds 28 main runs; 15 are skipped and listed below.

**Set B is cut off.** 6 of the 28 runs in its window had an e2e leg cancelled at the 25-minute
limit (1500 s) on attempt 1. Those runs are not in set B, so set B's maxima, and everything derived from them
(including the leg-count projection), are cut off at 1500 s and read low.

## Per leg, job wall

| leg | before median | before max | A median | A max | B median | B max |
| -- | -- | -- | -- | -- | -- | -- |
| 1 | 822 | 1156 | 1127 | 1152 | 1182 | 1369 |
| 2 | 781 | 1056 | 814 | 1174 | 1058 | 1184 |
| 3 | 778 | 1025 | 893 | 1091 | 1106 | 1384 |
| 4 | 902 | 1177 | 799 | 841 | 941 | 1253 |
| 5 | 790 | 1113 | 866 | 901 | 1158 | 1486 |
| 6 | 855 | 1070 | 802 | 1105 | 958 | 1390 |
| 7 | 911 | 1300 | 871 | 1095 | 945 | 1332 |
| 8 | 763 | 1188 | 978 | 1100 | 1135 | 1499 |
| 9 | 839 | 1191 | 1025 | 1085 | 1102 | 1354 |
| 10 | 883 | 1066 | 846 | 860 | 1016 | 1261 |
| 11 | 843 | 1121 | 801 | 1059 | 935 | 1390 |
| 12 | 848 | 1146 | 844 | 996 | 1102 | 1424 |
| 13 | 836 | 1190 | 959 | 1194 | 1023 | 1411 |
| 14 | 922 | 1088 | 935 | 1088 | 1070 | 1413 |

## Per leg, `Run e2e` step

| leg | before median | before max | A median | A max | B median | B max |
| -- | -- | -- | -- | -- | -- | -- |
| 1 | 651 | 954 | 940 | 1029 | 970 | 1135 |
| 2 | 612 | 853 | 648 | 954 | 871 | 976 |
| 3 | 603 | 823 | 718 | 894 | 890 | 1152 |
| 4 | 715 | 969 | 655 | 669 | 748 | 1035 |
| 5 | 614 | 913 | 683 | 789 | 951 | 1261 |
| 6 | 701 | 898 | 661 | 899 | 783 | 1156 |
| 7 | 727 | 1080 | 743 | 900 | 764 | 1098 |
| 8 | 588 | 983 | 817 | 902 | 957 | 1277 |
| 9 | 677 | 983 | 850 | 919 | 916 | 1129 |
| 10 | 718 | 858 | 699 | 730 | 825 | 1021 |
| 11 | 679 | 906 | 643 | 867 | 766 | 1161 |
| 12 | 678 | 929 | 661 | 873 | 909 | 1204 |
| 13 | 665 | 968 | 812 | 983 | 839 | 1197 |
| 14 | 746 | 897 | 774 | 894 | 882 | 1164 |

Measured imbalance (slowest leg's median step minus the mean of the 14 medians):
before **77 s**, A **204 s** (leg 1), B **108 s** (leg 1).
A leg draws a different CPU each run, so this measures runner draw as well as weights.

## Per CPU model

### Set A (70 legs)

| CPU model | legs | share | mean job | max job | mean step | legs with job > 1200 |
| -- | -- | -- | -- | -- | -- | -- |
| Intel Xeon 6975P-C | 27 | 39% | 812 | 871 | 657 | 0 |
| AMD EPYC 9V74 | 14 | 20% | 966 | 1152 | 811 | 0 |
| AMD EPYC 9V45 | 11 | 16% | 798 | 959 | 664 | 0 |
| AMD EPYC 7763 | 8 | 11% | 1122 | 1194 | 938 | 0 |
| INTEL XEON PLATINUM 8573C | 8 | 11% | 999 | 1105 | 829 | 0 |
| Intel Xeon Platinum 8370C | 2 | 3% | 1062 | 1127 | 907 | 0 |

### Set B (182 legs)

| CPU model | legs | share | mean job | max job | mean step | legs with job > 1200 |
| -- | -- | -- | -- | -- | -- | -- |
| Intel Xeon 6975P-C | 52 | 29% | 961 | 1066 | 779 | 0 |
| AMD EPYC 9V74 | 36 | 20% | 1131 | 1404 | 934 | 3 |
| AMD EPYC 9V45 | 36 | 20% | 953 | 1070 | 786 | 0 |
| AMD EPYC 7763 | 36 | 20% | 1347 | 1499 | 1120 | 36 |
| INTEL XEON PLATINUM 8573C | 17 | 9% | 1221 | 1370 | 1012 | 9 |
| Intel Xeon Platinum 8370C | 3 | 2% | 1317 | 1413 | 1090 | 3 |
| Intel Xeon 6973P-C | 2 | 1% | 999 | 1051 | 812 | 0 |

Set B's table is read with the note above: 6 of 28 runs in the window hit the limit and are absent.

### Before (quoted)

| CPU model | legs | share | mean job | max job | mean step | legs with job > 1200 |
| -- | -- | -- | -- | -- | -- | -- |
| Intel Xeon 6975P-C | 99 | 51% | 813 | 987 | 637 | 0 |
| AMD EPYC 9V45 | 25 | 13% | 816 | 1036 | 663 | 0 |
| AMD EPYC 7763 | 23 | 12% | 1120 | 1300 | 912 | 1 |
| AMD EPYC 9V74 | 22 | 11% | 968 | 1155 | 789 | 0 |
| Intel Xeon Platinum 8573C | 17 | 9% | 983 | 1088 | 795 | 0 |
| Intel Xeon 6973P-C | 7 | 4% | 851 | 920 | 691 | 0 |
| Intel Xeon Platinum 8370C | 3 | 2% | 1080 | 1190 | 882 | 0 |

## Slowest leg per run

### Set A

| run | commit | slowest leg | job | CPU | x mean leg of run | legs > 1200 |
| -- | -- | -- | -- | -- | -- | -- |
| 49392493064 | 792eedfc3 | 13 | 1194 | AMD EPYC 7763 | 1.21 | 0 |
| 49408307732 | 50e385fac | 6 | 1105 | INTEL XEON PLATINUM 8573C | 1.21 | 0 |
| 49419575016 | 6779ed801 | 13 | 1169 | AMD EPYC 7763 | 1.29 | 0 |
| 49441982033 | 1173de3a4 | 3 | 1087 | AMD EPYC 7763 | 1.26 | 0 |
| 49457140179 | 546137808 | 1 | 1147 | AMD EPYC 7763 | 1.35 | 0 |

### Set B

| run | commit | slowest leg | job | CPU | x mean leg of run | legs > 1200 |
| -- | -- | -- | -- | -- | -- | -- |
| 50933026154 | 44cef5165 | 13 | 1302 | AMD EPYC 7763 | 1.22 | 2 |
| 50941895767 | 8ba658017 | 8 | 1370 | INTEL XEON PLATINUM 8573C | 1.23 | 4 |
| 50951827158 | de75fa4bf | 12 | 1424 | AMD EPYC 7763 | 1.29 | 5 |
| 50959858033 | 81bce1272 | 5 | 1430 | AMD EPYC 7763 | 1.34 | 4 |
| 51167930242 | 3d3f9808d | 5 | 1436 | AMD EPYC 7763 | 1.34 | 4 |
| 51178706427 | cf912ba6a | 5 | 1486 | AMD EPYC 7763 | 1.30 | 5 |
| 51187775363 | 37ae812dc | 3 | 1352 | AMD EPYC 7763 | 1.23 | 5 |
| 51309935062 | 44937da21 | 8 | 1499 | AMD EPYC 7763 | 1.34 | 4 |
| 51408157168 | cb5ad3115 | 12 | 1393 | AMD EPYC 7763 | 1.32 | 3 |
| 51477269331 | 4d3988e12 | 8 | 1446 | AMD EPYC 7763 | 1.33 | 3 |
| 51489294973 | 240cfaa84 | 8 | 1494 | AMD EPYC 7763 | 1.30 | 5 |
| 51558927271 | 8af1ba481 | 1 | 1331 | AMD EPYC 7763 | 1.23 | 3 |
| 51569284925 | 211392b7a | 9 | 1350 | AMD EPYC 7763 | 1.21 | 4 |

## Skipped runs in the set B window

Attempt-1 jobs API (`actions/runs/<id>/attempts/1/jobs`). These are in no median and not in the weight set.

| run | commit | attempt 1 result and reason | slowest e2e leg | job | hit limit |
| -- | -- | -- | -- | -- | -- |
| 50969486267 | a7a4c4c5d | attempt 1 failure: e2e (3) failure, e2e (6) failure, e2e (8) cancelled | 8 | 1511 | yes |
| 51064693873 | 991907455 | attempt 1 failure: e2e (6) failure | 1 | 1390 | no |
| 51084778537 | 92412ad1e | attempt 1 failure: e2e (6) failure, e2e (9) failure | 12 | 1430 | no |
| 51117575407 | 8f571f2f1 | attempt 1 failure: e2e (9) failure | 12 | 1403 | no |
| 51137824760 | 12e626cd4 | attempt 1 failure: e2e (7) failure, e2e (10) failure, backend (1) failure | 8 | 1492 | no |
| 51214111771 | ed3de9e81 | attempt 1 failure: backend (1) failure | 13 | 1331 | no |
| 51272980800 | 8969f98fe | attempt 1 cancelled: e2e (8) cancelled | 8 | 1515 | yes |
| 51283463755 | 2b4ea63ee | attempt 1 failure: e2e (12) failure | 14 | 1452 | no |
| 51296645290 | c7a0af5c9 | attempt 1 failure: e2e (8) cancelled, backend (1) failure | 8 | 1503 | yes |
| 51332245750 | 4f50199c2 | attempt 1 failure: e2e (5) cancelled, backend (0) failure | 5 | 1508 | yes |
| 51373922767 | 3d483a317 | attempt 1 failure: backend (1) failure | 12 | 1461 | no |
| 51434594615 | f4c9bf578 | attempt 1 failure: security failure | 12 | 1432 | no |
| 51446211893 | 33b8fb18a | attempt 1 cancelled: e2e (8) cancelled | 8 | 1507 | yes |
| 51508782710 | 649078483 | attempt 1 cancelled: e2e (8) cancelled | 8 | 1520 | yes |
| 51523474877 | 3bb55c670 | attempt 1 failure: e2e (4) failure | 9 | 1415 | no |

Runs in the window that hit the limit: **6 of 28**, leg 8 in 5 of them.

## Runner speed: same spec, different CPU

Fit: log(per-run file time) = log(file) + log(CPU), by medians, files over 5 s only; factor relative to the Xeon
6975P-C.

| CPU model | factor (set B) | observations | factor (all 44 runs) |
| -- | -- | -- | -- |
| Intel Xeon Platinum 8370C | 1.44 | 68 | 1.40 |
| AMD EPYC 7763 | 1.44 | 835 | 1.45 |
| INTEL XEON PLATINUM 8573C | 1.29 | 394 | 1.30 |
| AMD EPYC 9V74 | 1.16 | 832 | 1.20 |
| Intel Xeon 6973P-C | 1.11 | 47 | 1.11 |
| AMD EPYC 9V45 | 1.01 | 833 | 1.02 |
| Intel Xeon 6975P-C | 1.00 | 1187 | 1.00 |

## Weights: CPU-corrected leg loads

Each file's time is divided by its CPU's factor (median over set B); each planned leg's load is the sum for its
files on the current tree.

| table | specs on default | planned spread | heaviest | mean | heaviest / mean |
| -- | -- | -- | -- | -- | -- |
| current (HEL-2131) | 53 | 2 | 1706 | 1536 | 1.111 |
| new (in sample) | 0 | 3 | 1558 | 1536 | 1.015 |

The new table was built partly from set B, so its row is flattering. Out of sample (the held-out runs are not in the
weights; the CPU factors were fitted on all of set B, held-out runs included, a small effect):

| held out | current table | newest 6 others | newest 10 | newest 15 | all others |
| -- | -- | -- | -- | -- | -- |
| 6 alternate set B runs | 1.106 | 1.045 | 1.044 | 1.044 | 1.018 |
| 7 alternate set B runs | 1.115 | 1.041 | 1.040 | 1.031 | 1.026 |
| 4 newest runs | 1.121 | 1.062 | 1.031 | 1.040 | 1.024 |

## How much of set B's leg spread is weights, how much is the runner

Standard deviation of the log over set B's 182 legs (0.10 is about 10%):

| part | sd of log |
| -- | -- |
| measured step | 0.160 |
| CPU factor of the leg | 0.145 |
| CPU-corrected load of the leg (what weights control) | 0.054 |
| left over (step / (load x factor)) | 0.046 |

The parts are not independent, so they do not add up. The runner draw is the larger part, and no weight table
changes it.

## Projection: a leg on an EPYC 7763 at 14 to 20 legs

This is a projection, not a measurement.

- Data: the 36 set B legs on a 7763. Measured job: min 1203, mean 1347, max 1499; 36 of 36 over 1200 s.
- Predicted step = 0.736 x the leg's CPU-corrected load. Actual over predicted ranges 0.94 to 1.11.
- Each leg keeps its own overhead (job minus step), mean 227 s.
- Even split: every leg gets 21500 / legs of corrected load (338 specs).

| legs | corrected load per leg | expected 7763 job | slowest 7763 job | 7763 legs over 1200 | slowest, on the new plan's heaviest leg (in sample) |
| -- | -- | -- | -- | -- | -- |
| 14 | 1536 | 1357 (over) | 1484 (over) | 36 of 36 (100%) | 1503 (over) |
| 15 | 1433 | 1282 (over) | 1401 (over) | 36 of 36 (100%) | 1438 (over) |
| 16 | 1344 | 1216 (marginal) | 1328 (over) | 21 of 36 (58%) | 1347 (over) |
| 17 | 1265 | 1158 (under) | 1264 (over) | 5 of 36 (14%) | 1288 (over) |
| 18 | 1194 | 1106 (under) | 1206 (marginal) | 1 of 36 (3%) | 1238 (over) |
| 19 | 1132 | 1060 (under) | 1155 (under) | 0 of 36 (0%) | 1191 (marginal) |
| 20 | 1075 | 1018 (under) | 1109 (under) | 0 of 36 (0%) | 1149 (under) |

"Marginal" means within 25 s of the line.

- **Expected** 7763 leg under 1200 s: from **17 legs** (1158 s); clear of the margin from 17.
- **Slowest** 7763 leg under 1200 s: from **19 legs** (1155 s, under); clear of the margin from 19 legs (1155 s).
- A real plan is not an even split: on the new plan's own heaviest leg (last column) the slowest 7763 job is under
  1200 s from 19 legs (1191 s, marginal) and clear of the margin from 20.
- The variation used here is itself cut off at 1500 s (runs that hit the limit are not in set B), so the slowest
  figures can only be low.
- About 21 s of each step (median of step minus half the leg's test time) does not look divisible; the table
  divides it anyway, which makes the higher leg counts slightly optimistic. The split over more legs is assumed even.
- Spec growth is not included. Every added spec moves these figures up.

## What the new weights alone buy at 14 legs

| leg considered | corrected load | expected 7763 job | slowest 7763 job | against 1500 |
| -- | -- | -- | -- | -- |
| even split (no plan is this good) | 1536 | 1357 | 1484 | marginal |
| new plan's heaviest leg, in sample | 1558 | 1374 | 1503 | marginal |
| new plan's heaviest leg, worst out-of-sample ratio 1.026 | 1576 | 1387 | 1517 | marginal |
| current plan's heaviest leg | 1706 | 1482 | 1623 | over |

- 7763 legs **still pass 1200 s**: 36 of 36 even with a perfect split. This change does **not** meet the 20-minute line.
- The heaviest corrected load falls from 1706 to 1558 (in sample), about 120 s off the slowest 7763 job.
- Against the 1500 s limit: an average 7763 leg is expected under it (1357 s), but the slowest case on the
  heaviest leg is 1503 to 1517 s. **The limit is not safe at 14 legs**: a slow 7763 on a heavy leg can still reach
  it. The 1.026 ratio is itself soft: the evaluator (`evaluation-1.md`) saw it move between about 1.01 and 1.05 when only
  the order of equal-weight files changed, which would put the slowest case nearer 1550 s.
- A CPU slower than any seen here, or more spec growth, is not covered.

## Does splitting the slowest spec help?

| slowest files (set B, CPU-corrected) | seconds | on a 7763 |
| -- | -- | -- |
| `hel1749-home-opening-skeleton-lines.spec.ts` | 302 | 433 |
| `hel2103-gradient-error-banner.spec.ts` | 296 | 425 |
| `hel2029-backgrounds-render.spec.ts` | 232 | 334 |
| `hel1582-sweep-375-maximal.spec.ts` | 229 | 329 |
| `hel1665-home-phone-stability-dark-dashboards-first.spec.ts` | 227 | 325 |

| legs | mean leg load | slowest file / mean leg | heaviest planned leg | with that file halved |
| -- | -- | -- | -- | -- |
| 14 | 1536 | 0.20 | 1558 | 1581 |
| 17 | 1265 | 0.24 | 1295 | 1298 |
| 18 | 1194 | 0.25 | 1233 | 1235 |
| 19 | 1132 | 0.27 | 1176 | 1170 |
| 20 | 1075 | 0.28 | 1124 | 1108 |

**Not in any way that matters.** The slowest file is 20% of a mean leg at 14 legs (28% at 20), so the planner
fills the rest of its leg with other files. Halving it changes the heaviest leg by -16 to 12 s of 7763 step
time across these leg counts (positive is a saving), which is the planner's own noise. A file runs in one
worker (`fullyParallel: false`) and a leg has two, so a file would only set a leg's time if it approached half the
leg's test time. What lowers the slowest leg is less work per leg (more legs or cheaper tests) or faster runners.
Limit of this check: it works on file sums and does not model the order in which the two workers take files.

No leg count or time limit is changed here. The spec clause "a leg slower than 20 minutes ... leg count or per-leg
cost is revisited" is answered by this report, which goes to the owner.

## Indicative after sample

One PR run with the new table: 51711750686 (PR #1581), printed by `pr-sample.mjs` and `prcheck.mjs`. **Indicative
only**: it is a single run, it is not on main, and it is not a counting run, because leg 5 failed on attempt 1 and
passed on its one rerun. The failure was `hel2034-add-source-suite.ts:178`, a layout measurement in the add-source form
that is a listed flake; this change does not touch that form.

| leg | attempt | result | job | `Run e2e` step | CPU |
| -- | -- | -- | -- | -- | -- |
| 1 | 1 | success | 1418 | 1215 | AMD EPYC 9V74 |
| 2 | 1 | success | 1388 | 1166 | AMD EPYC 7763 |
| 3 | 1 | success | 1385 | 1154 | AMD EPYC 7763 |
| 4 | 1 | success | 1225 | 1013 | AMD EPYC 9V74 |
| 5 | 1 | failure | 1071 | 899 | AMD EPYC 9V74 |
| 6 | 1 | success | 1227 | 1028 | INTEL XEON PLATINUM 8573C |
| 7 | 1 | success | 1035 | 871 | AMD EPYC 9V45 |
| 8 | 1 | success | 1075 | 902 | AMD EPYC 9V74 |
| 9 | 1 | success | 1076 | 893 | AMD EPYC 9V74 |
| 10 | 1 | success | 1260 | 1056 | AMD EPYC 7763 |
| 11 | 1 | success | 1109 | 918 | AMD EPYC 9V74 |
| 12 | 1 | success | 918 | 766 | AMD EPYC 9V45 |
| 13 | 1 | success | 1120 | 932 | AMD EPYC 9V74 |
| 14 | 1 | success | 1072 | 896 | AMD EPYC 9V74 |
| 5 | 2 | success | 956 | 788 | Intel Xeon 6975P-C |

With leg 5 from attempt 2: mean job 1162, slowest leg 1 at 1418 (AMD EPYC 9V74, 1.22x the mean), legs over 1200 s: 6, slowest step minus mean step 244.

Attempt 1, load against runner:

| leg | corrected load | measured test time / (load x CPU factor) |
| -- | -- | -- |
| 1 | 1516 | 1.19 |
| 2 | 1521 | 1.05 |
| 3 | 1530 | 1.03 |
| 4 | 1558 | 1.09 |
| 5 | 1515 | 0.85 |
| 6 | 1519 | 1.03 |
| 7 | 1553 | 1.09 |
| 8 | 1540 | 0.99 |
| 9 | 1558 | 0.95 |
| 10 | 1548 | 0.93 |
| 11 | 1546 | 0.99 |
| 12 | 1513 | 0.98 |
| 13 | 1534 | 1.00 |
| 14 | 1549 | 0.98 |

- The new weights did their part: the CPU-corrected loads of the 14 legs lie between 1513 and 1558 s, within 3%.
- The leg times still spread, because of the runners. Leg 1 had an average load on an EPYC 9V74 whose specs all ran about
  1.2 times slower than usual for that CPU (set B's slowest 9V74 leg was 1.25 times slower). So a slow machine of a fast
  model can also pass 20 minutes; the projection above covers the EPYC 7763 only.

## Gaps

- **No run of main with the new table exists yet.** The at-least-5-run after-profile of the new table is missing; only
  this PR's own CI run will be added, as an indicative sample. Everything about the new table above is a calculation.
- Set B and the projection are cut off at 1500 s, as said above.
- The CPU models of the legs that hit the limit were not looked up.
- Job wall excludes runner queueing.
- The CPU factors assume one speed ratio per CPU model for every spec.
