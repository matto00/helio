# HEL-2263 profile: the `main` runs that used HEL-2152's e2e weights (14 legs)

Extends the record in `openspec/changes/archive/2026-12-24-reweight-e2e-shards-after-profile/profile.md`, which had no
`main` run with its new table. Times are seconds. Job = `completed_at - started_at` of the leg's job (queueing
excluded); step = its "Run e2e suite" step. CPU model from the leg's runner record. Every figure is from **attempt 1**.

Runs: every `main` push run of CI from a3fb755b5 (the merge of HEL-2152) that had finished when this was written,
18 runs, 252 legs. 
11 runs count (green on attempt 1); 7 do not. The longest unbroken stretch of counting runs is 5 (52009742991 to 52096747191).
The counting set below is every counting run, in commit order. The tree grew during the window, and specs added after a3fb755b5
had no weight row. For a rerun leg, the attempt-1 runner record is the older of the two artifacts of that name.

## Every run

| run | commit | counts | not green on attempt 1 | slowest leg | job | CPU | mean leg | x mean | legs > 1200 | stopped at 25 min |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 51729167983 | a3fb755b5 | yes | - | 6 | 1431 | AMD EPYC 7763 | 1190 | 1.20 | 8 | - |
| 51739010059 | e401f67d5 | yes | - | 3 | 1398 | AMD EPYC 7763 | 1191 | 1.17 | 9 | - |
| 51750891981 | 6f3ac786c | yes | - | 4 | 1387 | AMD EPYC 7763 | 1200 | 1.16 | 6 | - |
| 51780865229 | aa1568811 | no | e2e (1) cancelled, backend (0) cancelled | 1 | 1513 | AMD EPYC 7763 | 1204 | 1.26 | 8 | leg 1 (1513 s, AMD EPYC 7763) |
| 51791138037 | 20e0bbe36 | no | e2e (13) failure, e2e (4) cancelled, e2e (12) failure | 4 | 1504 | AMD EPYC 7763 | 1187 | 1.27 | 5 | leg 4 (1504 s, AMD EPYC 7763) |
| 51824757211 | d398d6561 | no | e2e (13) failure | 1 | 1433 | AMD EPYC 7763 | 1103 | 1.30 | 3 | - |
| 51853657116 | 2769a5ba2 | no | security cancelled, e2e (4) failure, e2e (1) failure | 4 | 1432 | AMD EPYC 7763 | 1153 | 1.24 | 5 | - |
| 51866728757 | fef23d2dd | yes | - | 1 | 1448 | AMD EPYC 7763 | 1069 | 1.35 | 3 | - |
| 51872088642 | ca0b53247 | yes | - | 6 | 1344 | AMD EPYC 7763 | 1133 | 1.19 | 5 | - |
| 51899300766 | 538c5bc97 | yes | - | 2 | 1389 | AMD EPYC 7763 | 1141 | 1.22 | 5 | - |
| 51907297012 | 92dcc42bf | no | e2e (12) failure | 12 | 1314 | AMD EPYC 7763 | 1087 | 1.21 | 4 | - |
| 52001111270 | ad2f6335d | no | e2e (11) failure | 6 | 1418 | AMD EPYC 7763 | 1124 | 1.26 | 3 | - |
| 52009742991 | 79437e2f6 | yes | - | 7 | 1407 | AMD EPYC 7763 | 1183 | 1.19 | 8 | - |
| 52016547302 | 01776fa43 | yes | - | 4 | 1401 | AMD EPYC 7763 | 1189 | 1.18 | 6 | - |
| 52023564505 | 3e0b46921 | yes | - | 1 | 1461 | Intel Xeon Platinum 8370C CPU @ 2.80GHz | 1164 | 1.26 | 5 | - |
| 52077697853 | 9a5696e64 | yes | - | 1 | 1477 | AMD EPYC 7763 | 1240 | 1.19 | 8 | - |
| 52096747191 | eafddcf19 | yes | - | 2 | 1404 | AMD EPYC 7763 | 1139 | 1.23 | 5 | - |
| 52137452251 | 8c5e5b1c2 | no | e2e (13) failure | 1 | 1487 | AMD EPYC 7763 | 1209 | 1.23 | 7 | - |

**2 e2e legs were stopped at the 25-minute limit**, in 2 of 18 runs. HEL-2152 counted 6 of 28 runs in its window.
In 7 runs the whole run was green only on attempt 2. Failed legs are test failures or cancellations; this profile does not diagnose them.

**The 20-minute line is not met:** the slowest leg passed 1200 s in 11 of 11 counting runs.

## Per CPU model: counting runs (11 runs, 154 legs)

| CPU model | legs | share | mean job | max job | mean step | legs with job > 1200 |
| --- | --- | --- | --- | --- | --- | --- |
| AMD EPYC 7763 | 42 | 27% | 1369 | 1477 | 1146 | 42 |
| AMD EPYC 9V74 | 29 | 19% | 1153 | 1276 | 960 | 5 |
| AMD EPYC 9V45 | 27 | 18% | 987 | 1220 | 823 | 1 |
| Intel Xeon 6975P-C | 26 | 17% | 986 | 1091 | 810 | 0 |
| INTEL XEON PLATINUM 8573C | 20 | 13% | 1225 | 1338 | 1024 | 15 |
| Intel Xeon 6973P-C | 6 | 4% | 1098 | 1251 | 921 | 1 |
| Intel Xeon Platinum 8370C CPU @ 2.80GHz | 4 | 3% | 1359 | 1461 | 1137 | 4 |

Slowest CPU model by mean job: AMD EPYC 7763 (1369 s).

## Per CPU model: all runs, attempt 1 (18 runs, 252 legs)

Includes legs that failed or were stopped, so their times are cut short or cut off at the limit.

| CPU model | legs | share | mean job | max job | mean step | legs with job > 1200 |
| --- | --- | --- | --- | --- | --- | --- |
| AMD EPYC 7763 | 62 | 25% | 1379 | 1513 | 1157 | 62 |
| AMD EPYC 9V74 | 56 | 22% | 1152 | 1341 | 960 | 10 |
| Intel Xeon 6975P-C | 51 | 20% | 977 | 1091 | 801 | 0 |
| AMD EPYC 9V45 | 36 | 14% | 990 | 1220 | 826 | 1 |
| INTEL XEON PLATINUM 8573C | 30 | 12% | 1228 | 1385 | 1027 | 21 |
| Intel Xeon 6973P-C | 9 | 4% | 1090 | 1251 | 913 | 1 |
| Intel Xeon Platinum 8370C CPU @ 2.80GHz | 8 | 3% | 1318 | 1461 | 1098 | 8 |

Slowest CPU model by mean job: AMD EPYC 7763 (1379 s).

HEL-2152's set B, on the table before (quoted): EPYC 7763 36 legs, mean 1347, max 1499, 36 over 1200; Xeon 6975P-C 52 legs, mean 961, max 1066.
The two sets are different trees, so this is not a controlled comparison.

## Per leg, counting runs

| leg | job median | job max | step median | step max |
| --- | --- | --- | --- | --- |
| 1 | 1251 | 1477 | 1053 | 1252 |
| 2 | 1258 | 1404 | 1045 | 1185 |
| 3 | 1156 | 1440 | 970 | 1199 |
| 4 | 1296 | 1444 | 1081 | 1218 |
| 5 | 1263 | 1400 | 1055 | 1178 |
| 6 | 1133 | 1436 | 942 | 1208 |
| 7 | 1257 | 1452 | 1051 | 1231 |
| 8 | 1154 | 1384 | 947 | 1170 |
| 9 | 1160 | 1332 | 971 | 1117 |
| 10 | 1252 | 1309 | 1038 | 1091 |
| 11 | 987 | 1167 | 826 | 970 |
| 12 | 1148 | 1372 | 954 | 1162 |
| 13 | 1117 | 1300 | 936 | 1074 |
| 14 | 1025 | 1467 | 865 | 1213 |

Measured imbalance (slowest leg's median step minus the mean of the 14 medians): **100 s** (leg 4). HEL-2152 had 108 s in set B.
A leg draws a different CPU each run, so this measures the runner draw as well as the weights.

## Why seven runs do not count

- 51780865229: `e2e (1)` was stopped at the 25-minute job limit after all its tests passed (129 passed in 21.2 min).
  `backend (0)` was cancelled in "Compile and test" after 1106 s, past that job's 18-minute limit.
- 51791138037: `e2e (4)` was stopped at the 25-minute job limit after all its tests passed (150 passed; the
  cancellation landed in a post step). `e2e (12)` and `e2e (13)` each had one failing test.
- 51824757211: one failing test on `e2e (13)`.
- 51853657116: one failing test on each of `e2e (1)` and `e2e (4)`; the `security` job was cancelled in its SBOM step.
- 51907297012: one failing test on `e2e (12)`.
- 52001111270: one failing test on `e2e (11)`.
- 52137452251: one failing test on `e2e (13)`.
Lines from the attempt-1 job logs (ANSI codes and timestamps removed, cut at 260 columns):

```
== 51780865229 e2e (1) cancelled
userCleanup: removed 5 of 136 conversation folders, 0 failed
  129 passed (21.2m)
##[error]The operation was canceled.
== 51791138037 e2e (13) failure
  ✘   15 [dev] › e2e/hel1575-dashboard-tabs-dot-away.spec.ts:117:7 › HEL-1575 changed dot and own edits › a run while the tab is active, then leave and return within the TTL: still warm (38.8s)
userCleanup: removed 18 of 132 conversation folders, 0 failed
  1 failed
  138 passed (20.0m)
##[error]Process completed with exit code 1.
== 51791138037 e2e (4) cancelled
userCleanup: removed 16 of 155 conversation folders, 0 failed
  150 passed (20.8m)
##[error]The operation was canceled.
== 51791138037 e2e (12) failure
  ✘   65 [dev] › e2e/hel1656-pull-to-refresh-per-size-pull.spec.ts:226:9 › HEL-1656 pull to refresh at 390 › an upward drag scrolls the page and never engages (18.2s)
userCleanup: removed 0 of 116 conversation folders, 0 failed
  1 failed
  124 passed (16.2m)
##[error]Process completed with exit code 1.
== 51824757211 e2e (13) failure
  ✘   15 [dev] › e2e/hel1575-dashboard-tabs-dot-away.spec.ts:117:7 › HEL-1575 changed dot and own edits › a run while the tab is active, then leave and return within the TTL: still warm (35.8s)
userCleanup: removed 18 of 132 conversation folders, 0 failed
  1 failed
  138 passed (16.8m)
##[error]Process completed with exit code 1.
== 51853657116 e2e (4) failure
  ✘    2 [dev] › e2e/hel1444-footnoted-chart-canvas-inline-control.spec.ts:22:5 › HEL-1444 D2 is keyed on the chart output (footnote-less chart inlines, table stays stacked) (30.2s)
userCleanup: removed 16 of 155 conversation folders, 0 failed
  1 failed
  149 passed (20.2m)
##[error]Process completed with exit code 1.
== 51853657116 e2e (1) failure
  ✘   20 [dev] › e2e/hel1562-landing-page.spec.ts:55:7 › HEL-1562 landing page › a signed-in user is sent from / to /home, and signing out brings the landing page back (238ms)
userCleanup: removed 0 of 134 conversation folders, 0 failed
  1 failed
  146 passed (19.6m)
##[error]Process completed with exit code 1.
== 51907297012 e2e (12) failure
  ✘  102 [dev] › e2e/hel2033-pipeline-resizable-panes-handles.spec.ts:207:7 › HEL-2033 resizable pipeline panes: handles (live) › an unsized editor painted above its range: a shrinking drag paints what it commits and stays inside t
userCleanup: removed 0 of 127 conversation folders, 0 failed
  1 failed
  134 passed (18.1m)
##[error]Process completed with exit code 1.
== 52001111270 e2e (11) failure
  ✘   75 [dev] › e2e/support/hel1684-draft-structural/mode.ts:90:13 › HEL-1684 draft structure actions: desktop, light (live) › duplicate step: Discard restores the saved pipeline with no request (9.3s)
userCleanup: removed 0 of 142 conversation folders, 0 failed
  1 failed
  163 passed (13.6m)
##[error]Process completed with exit code 1.
== 52137452251 e2e (13) failure
  ✘   15 [dev] › e2e/hel1574-shell-rail-rail-and-list.spec.ts:181:7 › HEL-1574 shell rail and context list › creates a folder, files a dashboard in it, and both survive a reload (11.4s)
  1 failed
  126 passed (14.1m)
##[error]Process completed with exit code 1.
```
