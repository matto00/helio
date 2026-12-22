# Measurements, HEL-2222

Machine: Ryzen 5 7600X, shared with two other lanes, `nice -n 19`, one sbt JVM (`-J-Xmx3g`, forked test JVM `HELIO_TEST_JVM_XMX=2g`). Probe: `measurement-runs/Hel2222Probe.scala.txt`
(it uses `testsupport/ValueKeyedSites`, which calls each step's public `apply` or `evaluate`). Every row is 3 runs (5 for the ordinary tables); the table gives
the median and, in brackets, the spread (max - min), both in ms. Raw runner output, verbatim: `measurement-runs/`. The base numbers were taken on the lane
worktree while it was still at the base commit `92412ad1e` (the red specs and the probe were the only additions, no implementation code), so the "after" numbers
are taken in the same tree, in the same sbt setup. This replaces the detached worktree of task 1.1: nothing about the base differs, and it saves a second full
compile. The probe ran twice; the first run (`probe-base-1`, scratch only) had a `dedupe whole row` site whose rows differed in another field, so it measured
nothing; the site was fixed and the whole probe re-run (the table below is that run).

## 1.1 Base: same-hash values (`SameHashNames.sameHash`, 2^14 strings with one hash code), step by step

Note: this table, and `red-run.txt`'s join and lookup reds, came from the first harness whose `rightOf` used a quadratic `keys.distinct`. The step-only base is
`measurement-runs/probe-base-3-output.txt` (fixed harness, section 3.3), which is ONE run of 3 repeats per row (the "after" side is 3 separate runs); the gap
is more than 100x, so the single run does not change any conclusion.

| Site | 4,000 same-hash | 4,000 ordinary | 8,000 same-hash | 8,000 ordinary | 16,000 same-hash | 16,000 ordinary |
| -- | -- | -- | -- | -- | -- | -- |
| aggregate group by | 175.9 (19.8) | 2.5 | 751.7 (5.5) | 4.3 | 3194.1 (57.7) | 12.7 |
| aggregate count_distinct | 29.7 (9.0) | 1.0 | 113.2 (0.3) | 1.7 | 463.1 (9.0) | 3.2 |
| groupby | 166.4 (1.3) | 2.2 | 754.7 (20.3) | 5.0 | 3213.7 (22.0) | 6.8 |
| pivot index | 170.8 (2.4) | 2.5 | 756.9 (8.6) | 5.0 | 3189.2 (8.4) | 13.4 |
| pivot column (D6, includes its names) | 131.2 (0.8) | 1.7 | 615.3 (6.3) | 3.6 | 2650.5 (10.0) | 6.8 |
| window partition | 171.7 (2.5) | 2.4 | 780.2 (4.8) | 4.2 | 3162.2 (40.6) | 8.6 |
| dedupe first | 98.8 (19.3) | 0.8 | 397.2 (1.3) | 1.1 | 1600.9 (16.6) | 2.1 |
| dedupe last | 95.0 (2.6) | 1.0 | 388.8 (4.4) | 1.5 | 1553.1 (20.6) | 3.1 |
| dedupe whole row | 183.4 (76.8) | 0.9 | 755.3 (12.1) | 1.5 | 3088.3 (52.3) | 2.9 |
| join inner | 156.4 (7.2) | 3.3 | 686.1 (12.9) | 5.3 | 2949.4 (30.8) | 13.8 |
| join (row cap, runs `checkOutputSize`) | 188.0 (3.2) | 4.0 | 829.5 (15.0) | 5.7 | 3666.0 (18.0) | 12.1 |
| lookup | 156.9 (2.5) | 2.8 | 670.5 (1.8) | 5.1 | 2953.2 (5.6) | 9.8 |
| fillnull mode | 57.2 (1.6) | 1.1 | 224.1 (0.3) | 1.2 | 904.9 (11.7) | 2.0 |
| assert unique | 26.8 (1.4) | 0.6 | 103.2 (0.1) | 0.9 | 416.3 (0.9) | 2.0 |

Growth is quadratic (twice the values, four times the time). The ticket's figure (HEL-2212 measured `groupBy` over 16,000 same-hash strings at 2,196 ms) is
reproduced and corrected: 2.9 to 3.7 s on this machine for the steps that group (2.2 s was a bare `groupBy` over strings, the steps key by a `Vector` of the
values or build rows around it).

Same-hash `Long` values (`(i << 32) | i`, `##` 0 for every one): `aggregate group by` 157.1 / 681.4 / 2910.5 ms at 4,000 / 8,000 / 16,000; `join inner` 129.8 /
540.6 / 2364.3 ms. The same as strings, so the cost is not specific to strings.

Values whose hash codes differ but share one bucket (`SameHashNames.sameBucket(16384)`), `join inner`: see `red-run.txt` ("join, one bucket": 833 ms of CPU against 13 ms).

## 1.1 Base: ordinary throughput, 100,000 rows

| Site | 1,000 groups | 100,000 groups |
| -- | -- | -- |
| aggregate group by | 22.4 (7.6) | 105.3 (7.3) |
| aggregate count_distinct | 13.5 (0.8) | 18.2 (1.4) |
| groupby | 17.8 (2.7) | 93.2 (14.9) |
| pivot index | 21.7 (9.0) | 135.3 (14.3) |
| window partition | 62.8 (30.5) | 120.8 (14.9) |
| dedupe first | 10.6 (2.4) | 16.8 (6.3) |
| dedupe last | 14.8 (4.2) | 24.6 (5.0) |
| dedupe whole row | 14.3 (2.5) | 26.8 (6.6) |
| join inner | 44.4 (3.8) | 113.5 (13.5) |
| join (row cap) | 47.1 (3.3) | 110.0 (8.5) |
| lookup | 43.1 (5.3) | 109.0 (6.9) |
| fillnull mode | 10.1 (1.9) | 15.2 (3.6) |
| assert unique | 10.0 (0.5) | 15.3 (4.1) |

## 1.3 D6: `pivot`'s generated column names (for the owner's decision)

`pivot` writes one output column per distinct pivot value, named `<values>_<v>`, into the output row, a Scala `immutable.Map` (the row type is out of scope, HEL-2212
D1). With the pivot values sharing one hash code the generated names share one too. Building that map alone, as `pivot` builds it (`names.map(_ -> value).toMap`),
before any grouping:

| Pivot values | same-hash | ordinary |
| -- | -- | -- |
| 4,000 | 38.9 ms (0.9) | 0.5 ms |
| 8,000 | 161.7 ms (5.3) | 1.1 ms |
| 16,000 | 658.2 ms (12.1) | 1.6 ms |

Quadratic, about 400 times the ordinary time at 16,000. The whole `pivot column` step was 2,650 ms at 16,000 on the base, so about a quarter of that remains after the
grouping is fixed. The names themselves already exceed `SourceReadLimits.MaxSameHashNames` (8 per hash code) at 9 values, the limit HEL-2212 uses for column names
in reads. (The answer to the D6 question goes below.)

### Owner answers (escalation HEL-2222-1797961652386-f25e84, recorded via `concertino answer`)

- D6 = `leave-reported`: no refusal limit and no code for pivot's generated column names.
- D1 = `accept`: the few ordinary-data rows over 10% (section 3.3, `Hel2222Paired`) are accepted; no further tuning.

### D6 follow-up: what runs on a pivot's wide output row AFTER the step (`Hel2222PivotRow`, 3 runs per row, median and spread in ms)

None of these functions is changed by HEL-2222 (not in `git diff --name-only 92412ad1e...HEAD`), so one run on the change stands for the base. Raw lines:
`measurement-runs/pivotrow-1-output.txt`, probe source `measurement-runs/Hel2222PivotRow.scala.txt`. Same-hash names are `x_<value>` for values sharing one `##`.

| What | Where | 4,000 | 8,000 | 16,000 | Ordinary at 16,000 | Shape |
| -- | -- | -- | -- | -- | -- | -- |
| The row build | `PivotStep` (`HashMap.from`, was `.toMap`) | 27.3 (2.8) | 113.8 (0.9) | 457.3 (5.2) | 1.7 | quadratic |
| The engine's row-size measure | `JsonTextLength.ofRow` (`JsObject(row.map ...)`) | 31.8 (3.6) | 122.6 (0.8) | 507.3 (16.4) | 1.7 | quadratic |
| The write conversion of the row | `JsObject(row.map { anyToJsValue })` in `RunExecutorSuccessOps:46`, `RunSucceededWritesChain:91`, `PipelineRunPreview:202,289`, `PipelineRunQueries:75`, `PipelineRunBackfill:173` | 26.6 (0.6) | 122.9 (0.9) | 500.1 (7.5) | 0.8 | quadratic |
| The union of the row keys, one wide row | `RowColumnOrder.columns` (a `java.util.HashSet`, HEL-2212) | 2.2 (1.3) | 2.5 (0.9) | 3.6 (0.3) | 2.3 | linear |
| The union across groups, n rows of one column | `RowColumnOrder.columns` | 1.8 (0.6) | 2.6 (0.3) | 3.9 (0.3) | 2.1 | linear |
| Ordering a stored row on a read | `RowColumnOrder.orderRow` (`VectorMap[String, JsValue](...)`) | 74.8 (2.0) | 429.1 (14.8) | 1847.3 (36.4) | 5.0 | quadratic, and 4x the row build |

The union of keys across groups, the thing the security review asked about, is already linear (HEL-2212). The cost comes from rebuilding the wide row as an
immutable `Map` at each conversion (about 0.5 s at 16,000 each time a row is written or measured) and, worst, from `VectorMap` in `RowColumnOrder.orderRow`,
which every read of the Output's rows pays: 1.85 s at 16,000 names, about 4 times the row build the owner ruled on (457 ms in this run; 622-658 ms in the
earlier probe, which also included the grouping). Nothing was fixed (owner D6 ruling: leave-reported). Reported to the caller.

## 1.2 Value-keyed sites, re-derived by a fresh search (D8)

Searched `domain/steps/*.scala` and `domain/engine/*.scala` for `groupBy`, `groupMap`, `toSet`, `distinct`, `mutable.{Map,Set,HashMap,LinkedHashMap}`, `HashSet`,
`HashMap`, `toMap`, then read each hit to see whether its key is a cell value (not a column name, a step id or an Int index).

| Site | Key | Same as the design table |
| -- | -- | -- |
| `AggregateStep.scala:141` `rows.groupBy` | `Vector[Any]` of group-by values | yes |
| `AggregateStep.scala:160` `.toSet.size` (`count_distinct`) | a value | yes |
| `GroupByStep.scala:77` `rows.groupBy` | `Vector[Any]` | yes |
| `PivotStep.scala:108` `rows.groupBy` | `Vector[Any]` index | yes |
| `PivotStep.scala:118` `groupBy(_.getOrElse(column, null))` | a pivot value | yes |
| `JoinStep.scala:62` `rightRows.groupBy` (+ `rightIndex.getOrElse` at `:79`, `:85`, `index.get` in `checkOutputSize` at `:97`) | a value | yes |
| `LookupStep.scala:98` `refRows.groupBy` (+ `refIndex.get` at `:101`) | a value | yes |
| `DedupeStep.scala:102` `mutable.Map` and `:111` `mutable.Set` | `Vector[Any]`, or the sorted row | yes |
| `WindowStep.scala:209` `indexed.groupBy` | `Vector[Any]` | yes |
| `FillNullStep.scala:210` `mutable.LinkedHashMap` (mode) | a value | yes |
| `AssertStep.scala:198` `nonNullValues.distinct` (`unique`) | a value | yes |

Not value-keyed (read and excluded): every other hit in `domain/steps` is keyed by a column name, a config string or an `Int` row index (`FillNullStep:143`
`lastSeen` by column, `WindowStep:230,285,307,319,336` and `WindowRolling:42-48` by `Int`, `UnionStep:111-112` and `SelectStep:51` by names). In `domain/engine` no
hit is keyed by a cell value (`PipelineRowJson:127` takes 3 fixed kind strings).

Outside the steps and engine, reported and not changed (D8): `domain/history/OutputSummaryReducer.scala:43` `rows.groupBy(r => jsString(cell(r, groupBy)))` keys a
map by a cell's text for an Output summary; the same degradation applies to chosen values there.

HEL-2215's worktree (`git diff --name-only origin/main...`) touches none of the nine step files nor `ValueGroups`/`ValueCanon` (new); it does change
`SourceReadLimits.scala` (read only here).

## 3.3 After the change (same probe, 3 runs, medians in ms; raw lines in `measurement-runs/probe-*-output.txt`)

Harness note: the base table in section 1.1 above came from the first harness, whose `rightOf` (join and lookup) used `keys.distinct`, itself quadratic on
same-hash values. That harness was fixed (a `LinkedHashSet`) and the base RE-measured in a detached worktree at `92412ad1e` (`probe-base-3`), one run of 3
repeats per row (median, spread of its repeats). The "after" columns are three separate runs (`probe-after-2/3/4`), each the median of 3 repeats. Base and after
ran on the same machine, back to back, other lanes sharing it.

16,000 values: base (same-hash | ordinary) -> after run 1 / 2 / 3 (same-hash | ordinary):

| Step | Base same-hash | Base ordinary | After same-hash (3 runs) | After ordinary (3 runs) |
| -- | -- | -- | -- | -- |
| aggregate group by | 3212.7 | 11.1 | 10.1 / 11.0 / 12.0 | 10.1 / 9.0 / 12.2 |
| aggregate count_distinct | 463.9 | 2.9 | 5.9 / 6.0 / 6.7 | 2.2 / 2.4 / 2.6 |
| groupby | 3225.5 | 9.6 | 8.3 / 8.8 / 10.0 | 5.3 / 5.9 / 5.6 |
| pivot index | 3150.9 | 11.4 | 13.3 / 13.7 / 13.7 | 12.1 / 11.6 / 10.6 |
| window partition | 3207.6 | 8.6 | 10.4 / 10.5 / 11.1 | 6.1 / 5.9 / 6.1 |
| dedupe first | 1590.5 | 2.4 | 7.5 / 7.4 / 7.4 | 1.9 / 2.2 / 2.3 |
| dedupe last | 1548.7 | 2.5 | 8.1 / 8.0 / 8.2 | 2.6 / 2.8 / 2.9 |
| dedupe whole row | 3046.8 | 3.1 | 15.1 / 15.3 / 16.2 | 3.2 / 2.6 / 2.8 |
| join inner | 2490.3 | 11.9 | 16.4 / 18.3 / 17.6 | 8.0 / 9.6 / 10.3 |
| join left (row cap) | 3202.3 | 12.6 | 18.5 / 20.0 / 20.8 | 8.5 / 9.5 / 11.9 |
| lookup | 2503.0 | 10.6 | 15.5 / 16.1 / 17.7 | 7.7 / 8.8 / 8.5 |
| fillnull mode | 925.3 | 2.7 | 5.9 / 6.0 / 5.9 | 1.9 / 2.7 / 2.5 |
| assert unique | 446.3 | 2.1 | 5.5 / 6.0 / 5.8 | 1.6 / 1.9 / 2.8 |
| aggregate group by, Longs | 2892.4 | | 10.0 / 11.0 / 11.3 | |
| join inner, Longs | 2021.3 | | 14.1 / 15.4 / 14.7 | |
| pivot column (the step) | 2626.2 | 11.8 | 699.8 / 692.8 / 694.7 | 6.7 / 6.6 / 6.1 |
| pivot names as a Map (D6) | 673.7 | 2.1 | 625.5 / 623.3 / 622.4 | 1.9 / 1.9 / 1.9 |

Criterion "no same-hash row worse than about 3x its ordinary row": met for every row except (a) dedupe first/last/whole row, assert unique and fillnull mode,
whose ordinary rows are 2-3 ms so the ratio is 2.5-5x on 3-12 ms of absolute difference, and (b) the pivot column step, which stays at ~0.7 s because of D6
(its names Map is untouched, 0.62 s of it). Reported, not hidden: the ratios there are against very small ordinary times; every changed same-hash row is
2 to 3 orders of magnitude below the base.

### Ordinary throughput, new against today's implementation, in ONE JVM (`Hel2222Paired`, D1's 10% criterion)

`Hel2222Paired` runs each step's old implementation (the oracle copy, `OldValueKeyedSteps`) and the new one alternately 25 times per row and prints the median
of the per-pair ratios new / old (three runs, `paired-4/5/6-output.txt`). The earlier same-machine alternating base/after runs of `Hel2222Throughput`
(`thr-*-output.txt`) agree in direction but are noisy (another lane's load moved the base itself by 2x between runs 1-2 and 3-4), which is why the paired
probe was added.

| Rows / groups | Ratio new / old, 3 runs | Verdict against 10% |
| -- | -- | -- |
| 100000 / 1000: aggregate, groupby, dedupe first/last/whole, fillnull, assert | 0.7-1.2 | within noise, or faster |
| 100000 / 1000: pivot index | 1.12 / 1.27 / 1.15 | over 10% (+2-3 ms) |
| 100000 / 1000: window partition | 1.46 / 1.45 / 1.70 | over 10% (new ~44-100 ms, up to ~+40 ms) |
| 100000 / 1000: join inner, lookup | 1.15-1.30 | over 10% (+6-11 ms) |
| 100000 / 100000: aggregate, groupby, pivot index, window, join, lookup, count_distinct, dedupe last/whole | 0.4-0.94 | faster |
| 100000 / 100000: dedupe first | 0.99-1.02 | within noise |
| 100000 / 100000: fillnull mode | 1.53 / 1.60 / 1.71 | over 10% (+4-5 ms of ~9) |
| 100000 / 100000: assert unique | 1.13 / 1.22 / 0.98 | mixed |
| 2000 / 50: most steps | 0.7-1.2 | within noise |
| 2000 / 50: fillnull mode | 1.34-1.42 | over 10% (0.1 ms) |
| 2000 / 50: join inner, lookup | 1.47-1.70 | over 10% (+0.4-0.5 ms of ~1 ms) |

So the 10% ceiling is NOT met on a few ordinary rows (window with few large groups, join and lookup probing, fillnull mode over distinct values). The
absolute cost is milliseconds, and the many-groups cases are faster than today. Raised to the owner with the D1 numbers in the return.
