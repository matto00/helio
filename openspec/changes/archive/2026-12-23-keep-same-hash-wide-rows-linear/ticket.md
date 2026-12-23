# HEL-2234: Wide pivot rows with same-hash column names are slow to write and to read back

## Description

HEL-2222 made the value-keyed pipeline steps linear for values chosen to share one String hash. The wide row that pivot
builds from such values is still slow in code after the step. Measured at 16,000 same-hash pivot values, median of 3
runs, against 1 to 5 ms for ordinary values:

* Row build in `PivotStep`: 457 ms
* Engine row-size measure, `JsonTextLength.ofRow`: 507 ms
* Each write conversion (`RunExecutorSuccessOps:46`, `RunSucceededWritesChain:91`, `PipelineRunPreview:202,289`,
  `PipelineRunQueries:75`, `PipelineRunBackfill:173`): 500 ms
* `RowColumnOrder.orderRow` (VectorMap) on every read of the Output's rows (`OutputRowReads:67`,
  `OutputHistoryService:78`): 1,847 ms per read

All grow with the square of the count. Only pivot can produce such names, because sources refuse more than 8 per hash
code. The owner chose not to refuse it in pivot (2026-12-22), so the fix belongs in these consumers.

Also in scope: `OutputSummaryReducer.scala:43` groups by a cell's text and has the same weakness.

## Acceptance Criteria

- Each path above stays linear for same-hash names, measured before and after (16,000 names, median of 3).
- Ordinary-data output is byte-identical, row and column order included, proved by a test that fails if order changes.
- No refusal or limit is added in pivot or anywhere else (owner ruling 2026-12-22).

## Origin

origin_kind: followup; origin_ticket: HEL-2222 (archived change `2026-12-22-keep-value-keyed-steps-linear`,
measurements.md "D6 follow-up").
