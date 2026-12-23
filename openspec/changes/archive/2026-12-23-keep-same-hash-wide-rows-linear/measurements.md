# HEL-2234 measurements

Method: `RequestCpu.belowHashedMap` (process CPU, three back-to-back pairs of "one hashed map of the names" then the work); every run prints a `MEASURED` line.
Medians below are of the three printed runs (the helper asserts on the minimum). Raw runs: `red-run-unit.txt`, `red-run-routes.txt` (main, before any production edit).
16,000 names with one hash code against 16,000 ordinary names (control). Baseline = one immutable `HashMap` of the same names, about 450-560 ms here.

## 1.1 Wide search (main 3d483a317), every hit

In scope: S1..S7 of design.md (PivotStep, JsonTextLength.ofRow, the six write conversions, HistoryBaseline:88, DataSourceWriteBackOps:140, PipelineRowJson rowToJsMap and nested map,
SampleRowJson.encode, RowColumnOrder.orderWith, InsightContextBuilder.rowJson, OutputSummaryReducer.groupAndAggregate).

Out of scope, with the reason (a row is built or looked up by a step that runs AFTER pivot, or the cost is per-name lookups on the engine row type, which this change does not replace):
- `DataSourceWriteBackOps:75,:143` `row.getOrElse(name)` per declared column, `:141` `.toMap` over inferred fields: lookups on a crowded `HashMap` row (row type) and a names map; write-back to a source from a 16,000-column row.
- `UnpivotStep:90`, `SelectStep:52` (`filterKeys.toMap`), `LookupStep:105`, `JoinColumnNaming:50`, `ReshapeSchemaInference:53,122`, `ColumnSchemaInference:72`, `MultiInputSchemaInference`, `ComputeTypeWarnings:21`: steps/schema inference chained after pivot that rebuild a row or a names map themselves.
- `CsvObjectRows:25`, `CsvRowParser:23`, `PipelineRowJson.jsRowToRow:107` and `parseStaticRows`: source side (sources refuse more than 8 same-hash names).
- `PatchSet*`, `ProposalPanelSupport`, protocol `fields.toMap`: not engine rows.

## Before (main): median of 3, ms CPU, 16,000 same-hash against the control

| Path | same-hash | hashed map | ratio (min/min) | ordinary control ratio |
| -- | -- | -- | -- | -- |
| P1 PivotStep row build (S1) | 570 | 450 | 1.00 | 0.04 |
| P2 JsonTextLength.ofRow (S2) | 610 | 450 | 1.28 | 0.02 |
| P3 rowToJsMap (S3/S4 helper) | 590 | 450 | 1.31 | 0.00 |
| P4 RowColumnOrder.orderRow (S5) | 1680 | 450 | 3.67 | 0.00 |
| P5 groupAndAggregate (S7) | 2000 | 480 | 4.15 | 0.04 |
| P6 InsightContextBuilder.pack (S6) | 740 | 490 | 1.43 | 0.06 |
| P7 SampleRowJson.encode (S4) | 600 | 480 | 1.25 | 0.00 |
| R1 pivot run, service level | 4630 | 560 | 7.88 | 0.25 |
| R2 Output rows read, service level | 1970 | 560 | 3.46 | 0.05 |

## Which proof covers which site

| Site | CPU proof | Order / identity proof | Per-site guard |
| -- | -- | -- | -- |
| S1 PivotStep | P1, R1 | WideRowByteIdentitySpec (pivot, crowded pivot equals the old row, index clash) | |
| S2 JsonTextLength.ofRow | P2, R1 | ofRow == compactPrint length | G1 (no row rebuild) |
| S3 six write conversions | P3, R1 | rowToJsMap text == old `row.map` text | G1, one case per file |
| S4 HistoryBaseline, DataSourceWriteBackOps, PipelineRowJson nested, SampleRowJson | P3, P7 | text equality | G1, one case per file |
| S5 RowColumnOrder | P4, R2 | text equals the VectorMap's | |
| S6 InsightContextBuilder | P6 | field order equals the old `.toMap` order | |
| S7 OutputSummaryReducer | P5 | tuple equality incl. float-sum order | |
| extra: SchemaInferenceEngine.inferShallowFromJsObjects | R1 | existing SchemaInference specs (shard run) | |

## After (this change): median of 3, ms CPU (raw: `green-run.txt`)

| Path | before | after | ratio (min/min) | allowance | ordinary control median |
| -- | -- | -- | -- | -- | -- |
| P1 PivotStep row build | 570 | 90 | 0.04 | 0.25 | 60 |
| P2 JsonTextLength.ofRow | 610 | 0 | 0.00 | 0.25 | 0 |
| P3 rowToJsMap | 590 | 0 | 0.00 | 0.25 | 0 |
| P4 RowColumnOrder.orderRow | 1680 | 20 | 0.02 | 0.25 | 10 |
| P5 groupAndAggregate | 2000 | 30 | 0.06 | 0.25 | 10 |
| P6 InsightContextBuilder.pack | 740 | 110 | 0.09 | 0.25 | 40 |
| P7 SampleRowJson.encode | 600 | 0 | 0.00 | 0.25 | 0 |
| R1 pivot run, service level | 4630 | 410 | 0.47 | 0.80 | 160 |
| R2 Output rows read, service level | 1970 | 80 | 0.12 | 0.50 | 40 |

(The first of the three runs of each probe carries JIT warm-up; the assertion is on the minimum, as HEL-2248's helper does.)

R1 first measured 1,920 ms (ratio 3.49) after the six conversion sites, `ofRow`, pivot and ordering were fixed: a sampling profile of the run showed the rest in
`SchemaInferenceEngine.inferShallowFromJsObjects` (a Scala immutable `Map` of per-column accumulators, called by `RunSucceededWritesChain` after the snapshot write). It is on the
path the ticket's "write" cost sits on, so it was brought into scope and now accumulates in a `java.util.HashMap` (the result is sorted by key, so output is unchanged). R1 goes red again
when that one file is reverted (`mut-revert-schema.txt`, 1,750 ms).

Every path is red on main, so no path is dropped (task 1.4 has nothing to record).
R1 and R2 are service-level (`WideRowRunSameHashSpec`, the design's allowed fallback): a route run would add API source seeding and the HTTP encode of 16,000 columns to a measurement of the code after the step (the per-user run limit, 10 per window, would admit four runs; the static payload caps were not checked); the service-level run goes through the real `PipelineRunService.submit` (pivot, the engine row-size check, the snapshot write) and `OutputRowReads.rows`.

## Cycle 4: crowded warm-ups (skeptic-final-1), allowances unchanged

P1, P2, P3, P5, P6, P7 now warm on 2,000 same-hash names; R1 and R2 warm with a full-size same-hash pivot run (and read); the ordinary control has its own plain warm-up.
Five runs of `WideRowRunSameHashSpec`, each saved whole: `warm-run-1.txt` (also the P specs), `warm-run-2-taskset.txt`, `warm-run-3-taskset.txt`, `warm-run-4-taskset.txt` (all `taskset -c 0-3`), `warm-run-5.txt`.

| Run | R1 ratio (allowance 0.80) | R2 (0.50) | R1 control | R2 control |
| -- | -- | -- | -- | -- |
| 1 | 0.47 | 0.13 | 0.29 | 0.04 |
| 2 (taskset) | 0.65 | 0.13 | 0.38 | 0.07 |
| 3 (taskset) | 0.51 | 0.12 | 0.32 | 0.05 |
| 4 (taskset) | 0.55 | 0.17 | 0.38 | 0.09 |
| 5 | 0.47 | 0.13 | 0.36 | 0.07 |

Worst R1 is 0.65, above the 0.6 the skeptic asked to be raised. The warm-up did not change the picture much because the remaining cost is not JIT: after the first run the same-hash
run costs about 270-340 ms against about 160-190 ms for the ordinary control, a steady gap of roughly 1.7x (the tree-bin `compareTo` cost, plus the `LinkedNameMap` copy in the
conversion). Run 1 of each triple is still the high one (about 600 ms) because it also pays the first big allocation and GC, so the minimum comes from run 3. The allowance was not
widened. If CI shows this flaking, the next step is a lower-variance measure (for example comparing R1 against the control's own CPU in the same run), not a larger allowance.

P ratios in these runs: P1 0.04-0.06, P2 0.00, P3 0.00, P5 0.04-0.06, P6 0.10-0.12 (allowance 0.25), P7 0.00. Raw: `warm-run-1.txt`, `warm-run-2-taskset.txt`, `warm-run-3-taskset.txt`.

Mutations with the new warm-ups (the warm-up masks nothing): `mut-warm-revert-schema.txt` (R1 3.59), `mut-warm-revert-pivot.txt` (R1 1.78 and P1 1.00), `mut-warm-revert-insight.txt` (P6 1.45).

## Cycle 5: R1 asserts the excess over its ordinary twin (allowance 0.80 unchanged)

`RequestCpu.excessBelowHashedMap`: three back-to-back triples (hashed map, the same run over 16,000 ordinary values, the run over 16,000 same-hash values); the assertion is
min(same-hash run) - min(ordinary twin run) <= 0.8 x min(hashed map). A whole run's fixed cost (CSV read, snapshot write) is not the part under test and is subtracted. The separate
ordinary control and R2 stay as they were (R2 is a read of one stored row, not a whole run, and sits at 0.10 to 0.13 of its 0.5 allowance, so the reasoning does not apply).

Can it go red (the new R1 against main's code for one file): `mut-excess-revert-pivot.txt` excess ratio 1.18 (850 - 190 = 660 ms), `mut-excess-revert-schema.txt` excess ratio 2.74 (1800 - 240 = 1560 ms). (Corrected in the doc-only round: cycle 5's hand-back and this line had the two swapped.)

Five green runs, whole output: `excess-run-1.txt`, `excess-run-2-taskset.txt`, `excess-run-3-taskset.txt`, `excess-run-4-taskset.txt` (taskset -c 0-3), `excess-run-5.txt`.

| Run | R1 excess ratio (allowance 0.80) | request - twin (ms) | R2 | R1 control |
| -- | -- | -- | -- | -- |
| 1 | 0.08 | 250 - 200 | 0.10 | 0.22 |
| 2 (taskset) | 0.02 | 220 - 210 | 0.13 | 0.31 |
| 3 (taskset) | -0.06 | 220 - 250 | 0.13 | 0.31 |
| 4 (taskset) | -0.05 | 230 - 260 | 0.10 | 0.26 |
| 5 | 0.03 | 240 - 220 | 0.10 | 0.23 |

A negative figure means the same-hash run's smallest CPU was below the twin's smallest, i.e. no measurable excess. The 0.8 allowance sits against a worst green 0.08, while the pivot revert, the smallest
regression R1 has to catch, measures 1.18 (the schema revert measures 2.74).
