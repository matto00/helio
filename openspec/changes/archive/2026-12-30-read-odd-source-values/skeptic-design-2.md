## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
Reviewed at HEAD f7097d3f9475b147705cd292cbbab612293ffe9b (only the change folder is untracked). `prior-reports.sh`: `READY count=1`.
`openspec validate read-odd-source-values --strict`: valid. I ran no test suite; the rest is by reading code and the probe output.

- D1 cause and fix: `SqlRowReader.scala:113-115` is the only float/numeric line and wraps the double in `BigDecimal`. `JsNumber(v)` is the constructor
  `PipelineRowJson.anyToJsValue` uses for a Double, pinned to `JsNull` for NaN at `PipelineStepParitySpec.scala:60`.
- D1 driver behaviour (not looked at in round 1): the read is a prepared statement on a pooled connection, so pgjdbc may send a repeated query's
  numerics in binary. In the 42.7.13 sources (the version in `build.sbt:256`) both forms give the double and do not throw: text through
  `Double.parseDouble` (`PgResultSet.java:3604`), binary through `ByteConverter.numeric`, which has cases for NaN and both infinities
  (`ByteConverter.java:167-172`). So the one-expression fix is enough in both modes.
- D2 page: `fetchRestPreview` (`dataSourceService.ts:123`) has one production caller, `useSourcePreview.ts:78`. `{}` survives `Object.keys` at `:125` and
  in `deriveColumns`; `formatCell(undefined)` gives the dash (`dataGridHelpers.ts`). `newestObject` is in the response type and the plan keeps it.
- D2 run: `jsRowToRow` (`PipelineRowJson.scala:107-110`) gives `Map("value" -> null)` for a null. The probe file shows the three rows and
  `availableRowCount` 3. Nothing in tasks.md or the spec deltas changes this any more.
- D2 webhook claim: `WebhookPayloadReader.objectRows` (`:162`) refuses a delivery with an item that is not an object. Confirmed.
- Spec deltas: "adds no column" is now said of the source page only; the run scenarios ask for the row and its empty value, which is today's
  behaviour. No contradiction with the design's kept extra column.
- Tests: `RestPreviewColumnsSpec` already has the preview and run harness the guards need; mocking `httpClient` for the page case is necessary, since the
  existing panel tests mock the service, where the fix is. Task 4.1 shows each new test red.
- Every acceptance criterion of both tickets has a decision and a task; long decimals are measured and left out with a reason, as the ticket asks.

### Stated selection criterion
"both reads survive; for a SQL source preview, schema and run agree on the value; for a REST source the page and a run agree on the rows." (design.md, Goals)

### Prior change requests
- skeptic-design-1.md #1, argument 1: "**D2 "Run" / task 2.2 / Risks: an empty first row silently replaces real values with null.** [...] Revise D2 so
  that no value a run reads today is lost" — RESOLVED. The run is not changed: D2 "Run: no change", proposal "A run is unchanged", and no task touches
  `jsRowToRow` or `flattenedRows`. That covers both named readers: union by name keeps the key `value` from the first row (`UnionStep.scala:111-119`),
  and the Output editor's chart preview keeps its header.
- skeptic-design-1.md #1, argument 2: "correct the sentence "Not made worse"" — RESOLVED. The Risks text now says that the first-row loss "is so today for
  any reply with a sparse first row", which is true, since the run does not change.
- skeptic-design-1.md #1, argument 3: "Bring the spec delta's wording in line ("holds no value and adds no column" fits both)." — RESOLVED. "Adds no column"
  applies to the source page only, which is right for the chosen shape.
- skeptic-design-1.md #1, argument 4: "Add to task 1.2 a case with the null **first** and objects that have `value`: the run's rows, joined by name with a
  side that has `value`, keep their numbers. [...] label it a guard and show it red against a plain empty row (task 4.1)." — RESOLVED, no longer
  applies as written: it guarded a change that was dropped. The guards of 1.2 assert that a run's null item is exactly `{"value": null}`, which
  fails if somebody puts an empty row there later.

### Criterion drift
Old: "preview, schema and run agree on the value, the row count and the columns." New: as quoted above; the columns are no longer promised for a REST
reply with a null item. Ruled a `substitution` in that one part, and accepted: it is justified on its own (the ticket asks that the page and a run agree on
what a null item is and whether it counts, not on columns; removing the column loses real numbers), the remaining difference is stated openly in design D2
and the proposal's non-goals, and the prior argument is answered under it.

### Verdict: CONFIRM

### Non-blocking notes
- Task 4.1: also mutate the null's row to an empty row (not only drop it), since that is the mistake the first plan made and the `{"value": null}`
  assertion exists to catch it.
- Name the kept empty `value` column in the PR text and to the driver, so that nobody reads "the two agree" as including columns.
- Task 1.1: assert the ordinary numbers beside the odd ones, as the spec scenario asks, and the `float`, can-be-empty type from schema detection.
