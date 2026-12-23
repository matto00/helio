# Measurements (HEL-2248)

Ratio = request CPU / CPU of one immutable `HashMap` of the probe's 16,000 names, both measured by `RequestCpu.belowHashedMap`
(process CPU, minimum of three back-to-back pairs). The bar is 0.8; D2's acceptance rule for a green run is at most 0.6.
Raw runner output sits beside this file as `.txt`. Figures are from this machine with other lanes running; the meter
resolves 10 ms.

## Planning measurements (`planning/`)

`g-run1.txt` and `g-run2.txt`: the old specs, 12 probes x 3 runs each, printed as `MEASURED` lines. `b-run1.txt` and `b-run2.txt`:
the temporary baseline probe (`planning/TmpBaselineProbeSpec.scala.txt`, not committed as a spec). `r-*.txt`: the old specs on
c7a0af5c9 (one run each, before the helper existed). Summary, as in design.md: HashMap@16000 530 to 560 ms, HashSet 520 to
550, VectorMap 1400 to 1500, `keys ++ empty` 1020 to 1080, HashMap@32000 2020 to 2170; `JsonParser` of a 0.6 to 3 MB body
about 10 ms.

## Green, idle (`green-idle.txt`: five specs plus `RequestNameLimitsSpec`, 38 tests passed; `green-idle-per-spec.txt`: one run per spec)

| Probe | green ratio (idle) | request / hashed map (ms) | green ratio (loaded) | request / hashed map (ms) |
| -- | -- | -- | -- | -- |
| draft save | 0.23 / 0.23 | 150 / 650, 140 / 610 | 0.24 | 160 / 660 |
| analyze-proposal | 0.08 / 0.09 | 60 / 730, 60 / 680 | 0.09 | 70 / 790 |
| draft preview step config | 0.24 / 0.33 | 150 / 630, 200 / 600 | 0.22 | 150 / 670 |
| draft preview frame row | 0.21 / 0.12 | 120 / 580, 70 / 590 | 0.24 | 170 / 710 |
| rename keys | 0.11 / 0.07 | 70 / 660, 40 / 590 | 0.07 | 50 / 680 |
| rename targets | 0.09 / 0.08 | 60 / 660, 50 / 590 | 0.08 | 50 / 640 |
| pipeline create | 0.05 / 0.05 | 30 / 650, 30 / 660 | 0.05 | 30 / 630 |
| stored-config GET | 0.07 / 0.09 | 40 / 600, 50 / 570 | 0.06 | 40 / 630 |
| source headers | 0.19 / 0.20 | 110 / 580, 120 / 590 | 0.20 | 130 / 660 |
| source parameters | 0.13 / 0.15 | 80 / 600, 90 / 600 | 0.16 | 100 / 630 |
| static dataset create | 0.12 / 0.13 | 70 / 600, 70 / 560 | 0.12 | 80 / 650 |
| dataset schema edit | 0.13 / 0.16 | 80 / 620, 90 / 570 | 0.18 | 90 / 510 |

The two idle columns are the two idle runs (`green-idle.txt`, `green-idle-per-spec.txt`). The largest green ratio of all runs is
**0.33** (draft preview step config, second idle run), under the 0.6 rule. The planning g of draft save was 0.47 to 0.51 against
the old specs on a busier machine; with the D4 warm-up it measured 0.23 to 0.24 here.

## Loaded (`green-loaded.txt`)

Design D6 asked for a second forked sbt JVM running a CPU-heavy spec. Two sbt servers cannot run in one build directory at
once (the second connects to the first), and a second tree would have meant a full recompile of its own, so the load was four
busy-loop shell processes at `nice -n 19` (exact PIDs 3645435, 3645436, 3645437, 3645438, all stopped by PID after the run;
none left). sbt also ran at `nice -n 19`, so the loops competed with it equally, but four loops on a 12-thread machine leave
most cores free, so this is a weak load test; the figures are
reported as measured and the CI attempts (task 2.13) are the real check. Five specs in one sbt run: 30 tests passed, ratios in
the table above, maximum 0.24.

## Local wall time of the five spec files

ScalaTest "Run completed", one sbt run per spec in one session, sbt start and compile excluded.

| Spec | before (run 1 / run 2, s) | after (s) |
| -- | -- | -- |
| DraftSaveSameHashSpec | 5.3 / 6.4 | 7.8 |
| DraftPreviewSameHashSpec | 5.5 / 6.5 | 9.8 |
| ProposalSameHashRoutesSpec | 6.8 / 6.5 | 7.8 |
| StepSameHashRoutesSpec | 4.7 / 4.8 | 11.9 |
| SourceSameHashRequestRoutesSpec | 7.7 / 8.1 | 15.0 |
| total | 30.0 / 32.2 | 52.3 |

About 20 s added locally. On CI (up to about 3x per unit of work, two forked JVMs on 4 vCPUs) that is up to about 60 s over the
backend legs; the legs' wall times against ci-sbt's 720 s deadline are recorded at task 2.13.

## Package runs (task 2.12, in shards; raw output in the lane scratch `evidence/pkg-*.txt`)

| Shard | Result |
| -- | -- |
| `com.helio.api.routes.sources.*` | 321 passed, **1 failed**: `DataSourceRoutesRowsAppendSpec` "apply display name overrides to the committed DataType" (`None was not equal to Some("Identifier")`, spec line 79). This is HEL-2249. The spec uses neither `RequestCpu` nor `SameHashNames`, and it fails in the package run only. |
| pipelines: C*, D*, I*, J*, R*, U*, W* | 426 passed |
| pipelines: O* | 237 passed |
| pipelines: PipelineA*, PipelineC* | 164 passed |
| pipelines: PipelineR*, PipelineS* | 294 passed |
| pipelines: Pro*, PipelineRoo*, PipelineCyc*, PipelineCap* | 48 passed |
| pipelines: S* | 91 passed, 2 canceled |

HEL-2249 overlap: `RequestCpu` and `SameHashNames` hold no mutable state (a `private val` MXBean handle, `val`s, a `@volatile var consumed`
that only the baseline writes and nothing reads, so the map build is not optimised away). The sources package failure is
there with the new helper and does not use it; no shared cause seen.

## CI attempts (task 2.13)

The `MEASURED ... ratio` lines of each attempt are extracted from the four backend job logs by `grep -o` (no other log
line kept) into `ci-attempt<N>-ratios.txt`. Rule: every ratio at most 0.6, else an escalation before merge.

Attempt 1 (PR #1568, run 51355724800, head of the archive commit, all checks green): all 12 probes 0.04 to 0.13, worst
draft save and preview frame row at 0.13. The CI baseline (one `HashMap` of 16,000 names) measured 1170 to 1710 ms, two to
three times the local 530 to 600 ms, while the ratios fell: the runner's inflation hits both sides, as intended.

The final-gate skeptic's contended local run (sbt pinned to 2 cores, busy loops pinned to their SMT siblings; raw output in
the run's evidence, `skeptic-final/pinned-contended.txt`) showed the same: baseline 930 to 1110 ms, worst ratio 0.18.

Backend legs, job wall time (start to completion, including setup):

| Leg | main at 4f50199c2 (run 51332245750) | PR attempt 1 |
| -- | -- | -- |
| backend (0) | 11m23s | 8m55s |
| backend (1) | 12m34s | 12m12s |
| backend (2) | 11m44s | 10m24s |
| backend (3) | 11m26s | 10m39s |

No increase measurable against the run-to-run spread; ci-sbt's deadline is per sbt invocation, and no leg came near it.

Attempt 2 is the CI run of the commit that adds this record. Committing its figures would start a third run, so they are
checked against the same rule before merge and posted as a comment on PR #1568.
