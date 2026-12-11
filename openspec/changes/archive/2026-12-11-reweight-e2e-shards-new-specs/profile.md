# Profile: before runs (design D7 / D8), HEL-2074

Source: the five main `ci.yml` runs of 2026-12-11 that feed the regenerated table (the "before" set: they ran under the
HEL-2067 table, with the 13 new specs defaulted at 46 s): 48741413898, 48733750326, 48723777012, 48699523617,
48693336002. Job wall = `completedAt - startedAt` of the leg's own successful attempt's job (never the run's start);
`Run e2e` step = the "Run e2e suite ..." step of that job. Raw rows: `.concertino/scratch/HEL-2074/jobs-all.tsv`,
`analysis.txt`.

## Per-run, per-leg job wall (seconds)

| Run         | L1   | L2   | L3   | L4   | L5   | L6   | L7   | L8   | Max (min) | Mean (min) |
| ----------- | ---- | ---- | ---- | ---- | ---- | ---- | ---- | ---- | --------- | ---------- |
| 48741413898 | 1397 | 1001 | 1098 | 1170 | 1015 | 1151 | 1280 | 1413 | 23.6      | 19.8       |
| 48733750326 | 1044 | 1327 | 1271 | 1034 | 983  | 1398 | 1097 | 1371 | 23.3      | 19.8       |
| 48723777012 | 928  | 1446 | 1229 | 1375 | 1135 | 1495 | 1354 | 1422 | 24.9      | 21.6       |
| 48699523617 | 1075 | 1040 | 1218 | 982  | 968  | 1054 | 1029 | 1487 | 24.8      | 18.4       |
| 48693336002 | 1014 | 1279 | 1010 | 1041 | 1333 | 952  | 1365 | 1029 | 22.8      | 18.8       |

## Per-leg median and max across the five runs

| Leg | Median job (min) | Max job (min) | Median `Run e2e` (s) | Max `Run e2e` (s) |
| --- | ---------------- | ------------- | -------------------- | ----------------- |
| 1   | 17.4             | 23.3          | 859                  | 1196              |
| 2   | 21.3             | 24.1          | 1092                 | 1250              |
| 3   | 20.3             | 21.2          | 1036                 | 1086              |
| 4   | 17.4             | 22.9          | 852                  | 1185              |
| 5   | 16.9             | 22.2          | 851                  | 1126              |
| 6   | 19.2             | 24.9          | 993                  | 1286              |
| 7   | 21.3             | 22.8          | 1098                 | 1160              |
| 8   | 23.6             | 24.8          | 1232                 | 1270              |

**Before imbalance** (slowest leg's median `Run e2e` step minus the mean of the legs' medians): leg 8's median 1232 s minus
the mean 1002 s = **230 s**. This is the 5-run before figure, not the 25-run one the spec asks for.

The leg that is slow is not the same leg across runs (L8, L6, L6, L8, L7), which is what stale or defaulted weights
produce: the plan's legs were within 3 s of each other by weight yet measured legs ranged 952-1495 s in the same run.

## D8: slowest leg per before run, CPU model and leg factor

Leg factor here = the slowest leg's `Run e2e` step divided by the median step of the run's other seven legs. A second
column divides each leg's Playwright wall by its summed test duration first (wall per weighted second), so that "this
leg held more weight" is separated from "this leg's runner was slow".

| Run         | Slowest leg | Job (min) | CPU model (leg's `e2e-runner-shard-N` artifact) | Leg factor (step vs median of others) | Wall per summed second vs median of others |
| ----------- | ----------- | --------- | ----------------------------------------------- | ------------------------------------- | ------------------------------------------- |
| 48741413898 | 8           | 23.6      | AMD EPYC 9V74 80-Core Processor, 4 vCPU         | 1.25                                  | 1.002                                       |
| 48733750326 | 6           | 23.3      | AMD EPYC 7763 64-Core Processor, 4 vCPU         | 1.32                                  | 1.002                                       |
| 48723777012 | 6           | 24.9      | AMD EPYC 7763 64-Core Processor, 4 vCPU         | 1.11                                  | 0.999                                       |
| 48699523617 | 8           | 24.8      | AMD EPYC 7763 64-Core Processor, 4 vCPU         | 1.45                                  | 1.009                                       |
| 48693336002 | 7           | 22.8      | AMD EPYC 7763 64-Core Processor, 4 vCPU         | 1.34                                  | 0.995                                       |

Reading: in all five runs the slowest leg ran at the same speed per weighted second as the others (0.995-1.009). It was
slow because it was assigned more real work than the plan believed (leg factor 1.11-1.45), not because its runner was
slow. That is the cause this change addresses; it does not bring the mean leg under 20 min (design D8). For 48733750326 and
48723777012 the slowest leg is the re-run attempt's leg 6; for 48741413898 the re-run's leg 6 was 1151 s and the slowest
leg is leg 8 of attempt 1.

## After sample

Not available at this commit: the after figures come from the PR's own CI run(s), added to this file (or the PR body)
once they exist (task 3.3). Per design D7 they are indicative only: fewer than five counting runs, no same-window
control, no 25-run before imbalance, and the 15 s line was accepted as unmet at HEL-1361.
