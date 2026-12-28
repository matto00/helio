# HEL-2312 measurements

## Before (finished runs, 21 to 28 December; no CI run was started for this)

| Figure | Value |
|---|---|
| Backend start to healthy, per group | median 123 s (265 groups, 15 runs) |
| Other setup from the same moment | median 62 s |
| Blocking wait per run | 13.0 to 23.9 runner minutes |
| Start to healthy with nothing to compile (run 52244467527) | 45, 56, 60 s |
| Restore of the entry (compile jobs) | 8 to 20 s, median 14 s |
| Full main compile, group against compile job (factor.txt) | factor 0.67, 0.97, 0.85 |

## Method

Read from job logs of finished runs. Per browser group: `T` = start of "Start backend" to the `backend healthy` line;
`other` = the same start to the start of "Wait for backend health". Per run, from its own `backend-compile` job (which
restores the same entry): `R` = restore seconds, `inc` = seconds to bring the main classes up to date.

- today: `max(T, other)`
- with the restore: `R + max(60 + f * inc, other)`, `f` = how much slower a group compiles than the compile job
- restore only for at most 15 changed files under `backend/src/main` and no build definition change
- whole run: each run's real job durations replayed through a 20-runner queue, 200 queue orders, changing only the
  browser groups' durations

The scripts and fetched logs are in the ticket's scratch folder (not tracked). Their output is in `estimate.txt`
(per group, without the limit), `wall.txt` (runner minutes and whole-run time, with and without the limit),
`sensitivity.txt` and `factor.txt`.

## Replayed result with the limit (f = 1, 62 pull request and 32 main runs)

| | Pull requests | Main |
|---|---|---|
| Mean saving, runner minutes per run | 6.7 | 7.2 |
| Runs that restore nothing and work as today | 26 of 62 | 11 of 32 |
| Mean / smallest saving when it restores | 11.6 / 8.3 | 11.0 / 6.0 |

The whole run is 19 s shorter on average over 15 runs; run 52368388159 ends 8 s later while saving 3.2 runner minutes.

## Sensitivity: mean saving in runner minutes (pull requests / main)

| Case | Mean |
|---|---|
| Group compiles 1.5x slower than the compile job | 6.0 / 6.2 |
| Group compiles 2x slower (one push would then lose 2.0) | 5.2 / 5.2 |
| Restore takes 6 s longer | 5.7 / 6.1 |
| Ready takes 70 s, not 60, and the restore 3 s longer | 4.9 / 5.1 |

## Pass condition for the pull request's own CI run, before merge

That run changes no backend file. All of these must hold, otherwise do not merge, report the figures and stop:

1. Every browser group restored the entry, and its log says `main source files compiled: 0`. The restored entry is the
   newest on `main`; if `main` moved, compare the restored key with the pull request's base before calling a non-zero
   count a failure.
2. The summed saving is at least 5 runner minutes. Per group, `W` = the start of the first step after "Restore sbt
   dependency cache" ("Decide whether to restore ..." with this change, "Start backend" before it) to the
   `backend healthy` line, so the restore's own cost counts. Saving = sum over groups of (median `W` of the same group
   in the comparison runs, minus this run's `W`).
3. The whole run is not longer. Raw run times differ by minutes from one run to the next and other changes to the tests may land first,
   so this is judged by replay, as above: this run's own job durations, and the same durations with the mean saving per
   group from condition 2 added back to every group, through the 20-runner queue with the same 200 orders. The mean with the restore must not be
   higher. The raw run time, the time queued and the longest group are written down beside it.

**Comparison runs, fixed before the run starts:** the 15 runs in `wall.txt` (52196669117, 52202642855, 52239446383, 52243676734,
52278792844, 52309336646, 52315408713, 52326580881, 52330782610, 52331027167, 52331126329, 52350585438, 52354010874,
52363287616, 52368388159). The statistic is the median per group name. The first CI attempt of the final code counts; a
rerun of a single job does not replace its figure. The separate `e2e-slow` workflow, which this pull request also starts, is not counted.

**Added before the run started, because HEL-2300 merged in between and made the browser tests shorter:** the 15 runs do not
contain HEL-2300, which changed test time and not setup. So they are used only for setup time per group, as `W` above, and
job start to `backend healthy` is reported beside it with the same statistic. Totals (runner minutes, whole run, longest group)
are compared only with runs that contain HEL-2300. There is one such run: 52392002968 (browser jobs 236.5, all jobs 306.6
runner minutes). One run cannot carry a verdict on totals, so condition 3 stays the replay.

**Control, also before the run:** `measure.mjs` (a copy is beside this file) on the finished runs without a restore,
`control-no-restore.txt`. Condition 2 gave -3.4 to +2.5 runner minutes, so 5 is outside its noise. Condition 3 gave a longer run
whenever the saving was negative. Its first form added each group's own difference back and called every one of these runs
shorter, which would have passed with nothing saved; the mean per group removes that. The same bias may flatter the 19 s in
"Replayed result" above, which used per-group changes. In 52354010874 one group has no healthy line, so it gives no result
of its own. If that happens in the pull request's run there is no verdict and nothing is merged.

The result is written in the pull request's description, not here: a commit with it would start another full CI run.
