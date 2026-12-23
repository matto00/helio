# HEL-2234 mutations (raw runs committed beside this file)

Each run is the runner's whole output (`> file 2>&1`). Reverting means `git checkout 3d483a317 -- <file>` (main's code) for that one file, running the named spec, restoring the file.

## Probes go red when a site goes back to main's code

| Mutation | Spec run | Result | Raw |
| -- | -- | -- | -- |
| PivotStep reverted | WideRowConsumersSameHashSpec | only P1 red (ratio 1.27) | `mut-revert-pivot.txt` |
| JsonTextLength reverted | same | only P2 red (1.36) | `mut-revert-oflength.txt` |
| PipelineRowJson reverted | same | only P3 red (1.33) | `mut-revert-rowtojsmap.txt` |
| OutputSummaryReducer reverted | same | only P5 red (4.26) | `mut-revert-summary.txt` |
| SampleRowJson reverted | same | only P7 red (1.36) | `mut-revert-sample.txt` |
| InsightContextBuilder reverted | same | only P6 red (1.51) | `mut-revert-insight.txt` |
| RowColumnOrder reverted | RowColumnOrderSameHashSpec | P4 red (3.53) | `mut-revert-order.txt` |
| SchemaInferenceEngine reverted | WideRowRunSameHashSpec | R1 red (3.07, the cycle-1 whole-run ratio, superseded below), R2 green | `mut-revert-schema.txt` |
| RunExecutorSuccessOps reverted to `JsObject(rowMap.map ...)` | RowConversionSitesGuardSpec (G1) | only that site's case red | `mut-revert-g1-site.txt` |

Each conversion site has its own G1 case (file and expected count of `rowToJsMap(` calls), so reverting any one turns exactly its case red (one site shown).
The R1/R2 probes cover the run path as a whole, not each write site separately; G1 is the per-site proof (C2).

## Byte-identity tests go red when order changes (WideRowByteIdentitySpec)

| Mutation (an edit, not a revert) | Result | Raw |
| -- | -- | -- |
| RowColumnOrder builds the pairs reversed | "ordered by RowColumnOrder exactly as the VectorMap it replaced" red | `mut-order-reverse-and-nocomma.txt` |
| JsonTextLength.ofRow drops the comma count | "print the same text ... ofRow" red (52 against 55) | `mut-order-reverse-and-nocomma.txt` |
| PivotStep ordinary path `VectorMap.from(valueColumns)` instead of `HashMap.from` | "build the same rows, field order included" red on the empty-index fixture | `mut-order-pivot-vectormap-and-rowtojsmap.txt` |
| rowToJsMap builds a reversed VectorMap | "print the same text through rowToJsMap" red | `mut-order-pivot-vectormap-and-rowtojsmap.txt` |
| InsightContextBuilder.rowJson ordinary path builds a `VectorMap` of the reversed pairs (D10 S6) | "keep its fields in the order the previous insight pack printed them" red | `mut-order-insight.txt` |
| groupAndAggregate reverses the rows inside a group | red: 0.6 against 0.6000000000000001 | `mut-order-summary-ingroup.txt` |
| groupAndAggregate sorts categories in reverse | red | `mut-order-summary-categories.txt` |

Two mutations share a run in two of the files (a failing test is attributed to its own mutation by its name and message). Every mutation was restored; the final
`green-run.txt` is the full set of new specs on the shipped code.

## Cycle 2

- The S6 mutation above was missing from cycle 1 (evaluation-1 change request 2) and is now run.
- `ValueKeyedDifferentialSpec` (HEL-2222) pivot case: crowded rows compare by Map equality, `LinkedNameMap` class and index-fields-first order; every other trial still compares the printed text; a guard asserts at least one crowded row occurs.

## Cycle 4 and 5: probes after the crowded warm-ups, and R1 as an excess

R1 now uses `RequestCpu.excessBelowHashedMap`: it asserts min(same-hash run) minus min(the same run over ordinary values) is at most 0.8 of the hashed-map baseline, because a whole run's fixed cost is not the quadratic part. Its red run is therefore the
"excess ratio" lines below; the older whole-run R1 ratios in the first table and in `mut-warm-revert-*` belong to the previous R1 method. Ratios are read from the raw files.

| Mutation (a revert of one file to main's code) | Spec run | Probe red and ratio | Raw |
| -- | -- | -- | -- |
| SchemaInferenceEngine reverted (crowded warm-ups, old whole-run R1) | WideRowRunSameHashSpec | R1 red, ratio 3.59 (2080 ms against hashed map 580 ms) | `mut-warm-revert-schema.txt` |
| PivotStep reverted (crowded warm-ups, old whole-run R1) | WideRowConsumersSameHashSpec, WideRowRunSameHashSpec | R1 red, ratio 1.78 (1030 ms against 580 ms); P1 red, ratio 1.00 (490 ms against 490 ms) | `mut-warm-revert-pivot.txt` |
| InsightContextBuilder reverted (crowded warm-ups) | WideRowConsumersSameHashSpec | P6 red, ratio 1.45 (710 ms against 490 ms) | `mut-warm-revert-insight.txt` |
| PivotStep reverted (R1 as an excess) | WideRowRunSameHashSpec | R1 red, excess ratio 1.18 (850 - 190 = 660 ms, hashed map 560 ms) | `mut-excess-revert-pivot.txt` |
| SchemaInferenceEngine reverted (R1 as an excess) | WideRowRunSameHashSpec | R1 red, excess ratio 2.74 (1800 - 240 = 1560 ms, hashed map 570 ms) | `mut-excess-revert-schema.txt` |
