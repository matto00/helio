## Why

HEL-2222 left the code AFTER a pivot step quadratic when pivot's generated column names share one String hash code
(measurements.md "D6 follow-up": 0.5 s per row conversion, 1.85 s per Output read at 16,000 names). The owner ruled
(2026-12-22) that pivot must not refuse such names, so every consumer of the wide row must stay linear on its own.

## What Changes

- `PivotStep` builds its value columns into a linear-to-build, insertion-ordered row map when the generated names are
  crowded onto one hash code (more than 8 per code); ordinary pivots keep today's `HashMap` exactly.
- `JsonTextLength.ofRow` measures a row without building a JSON object of it.
- Every write conversion `JsObject(row.map { anyToJsValue })` goes through one helper that maps values in place
  (`transform`), linear for any row map and in the same field order as today.
- `RowColumnOrder.orderRow` builds the ordered row in the same insertion-ordered map instead of a `VectorMap`
  (same iteration order, linear build).
- `OutputSummaryReducer.groupAndAggregate` groups by cell text in a `java.util` map instead of `Vector.groupBy`.
- Red-first CPU probes at 16,000 same-hash names using HEL-2248's same-run hashed-map baseline ratio, plus
  byte-identity tests on ordinary data that fail if row or column order changes.

## Non-goals

- No refusal, limit or error for same-hash names in pivot or anywhere else (owner ruling D6 / 2026-12-22).
- Changing the engine row type `Map[String, Any]`, or other steps chained after pivot that rebuild a row themselves.
- No migration, no API or schema change.

## Capabilities

### New Capabilities

- `same-hash-wide-rows`: code that writes, measures, orders or summarises a pipeline row stays linear when the row's
  column names share one hash code, and gives byte-identical output on ordinary data.

### Modified Capabilities

- `pipeline-value-keyed-steps`: the requirement "Value-keyed steps give the same output as before" gains one exception: a pivot row whose generated column names are
  crowded (more than 8 with one hash code) has the same keys and values but an insertion-ordered map instead of a `HashMap` (design D3).

## Impact

Backend only: `domain/steps/PivotStep.scala`, `domain/engine/{JsonTextLength,PipelineRowJson}.scala`, a new
insertion-ordered map in `domain/engine/`, `services/pipelines/{RowColumnOrder,RunExecutorSuccessOps,
RunSucceededWritesChain,PipelineRunPreview,PipelineRunQueries,PipelineRunBackfill}.scala`,
`domain/history/OutputSummaryReducer.scala`, and the other `JsObject(row.map anyToJsValue)` sites re-found by search
(`alerts/HistoryBaseline.scala`, `persistence/sources/DataSourceWriteBackOps.scala`, `sources/SampleRowJson.scala`,
`insights/InsightContextBuilder.scala`; full table in design.md). New tests under `backend/src/test/scala`.
