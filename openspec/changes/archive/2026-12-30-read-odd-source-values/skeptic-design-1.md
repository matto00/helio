## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
Reviewed at HEAD f7097d3f9475b147705cd292cbbab612293ffe9b. `prior-reports.sh`: `READY count=0`.

- D1 cause: `SqlRowReader.scala:113-115` is the only float/numeric line and builds `JsNumber(BigDecimal(v))`. Confirmed.
- D1 fix: spray-json 1.3.6 source (`JsValue.scala:100-104`): `apply(Double)` gives `JsNull` for NaN and for infinity, and
  `new JsNumber(BigDecimal(n))` otherwise. So finite values are unchanged. `PipelineRowJson.anyToJsValue` uses the same constructor.
- D1 one reader: `SqlRowReader.read` has one main caller (`SqlClaimedRead.scala:59`); schema, preview and run go through `executePooledRaw`.
- D1 consistency: `BigQueryTypes.numeric(..).getOrElse(JsNull)` is used by BigQuery (`:106`) and Snowflake (`SnowflakeTypes.scala:58`). Confirmed.
- D2 crash: `useSourcePreview.ts:125` calls `Object.keys(row)` on every row; the planning probe shows the TypeError. `fetchRestPreview` has one
  caller, so normalising there covers the page and the grid.
- D2 run: `PipelineRowJson.jsRowToRow` gives `Map("value" -> null)` for a null; `inferSchemaFromRows` and `ObjectPreviewRows` ignore it. Confirmed.
- D3: `jsValueToAny` turns each JSON number into a Double. Leaving long decimals out is sound and follows the ticket.
- D2 risk "a null as the first item ... Not made worse": **false**, see change request 1. I ran the real `unionHandler` (`combine.ts`) in a
  temporary jest file (removed again) with the null-first reply `[null, {"value":5}, {"value":7}]`, joined by name with `[{"value":1}]`:

  ```
  TODAY [{"value":null},{"value":5},{"value":7},{"value":1}]
  PLAN  [{"value":null},{"value":null},{"value":null},{"value":1}]
  ```

  The backend has the same rule by reading (`UnionStep.scala:111-119`: keys come from `rows.headOption`, then
  `row ++ missingFromCurrent.map(_ -> null)` overwrites the later rows). I did not run the backend.

### Stated selection criterion
"preview, schema and run agree on the value, the row count and the columns." (design.md, Goals)

### Verdict: REFUTE

One narrow but real defect in D2's run part. The rest of the plan is sound.

### Change Requests
1. **D2 "Run" / task 2.2 / Risks: an empty first row silently replaces real values with null.** When a reply's first item is `null` and its objects
   have a field named `value` (a common name in REST replies), today's `{"value": null}` row happens to supply the key `value`. With the empty row
   that key is gone, which changes two readers that take columns from the first row only:
   - the union step by name (`UnionStep.scala:111-119`, `combine.ts:196-210`): the real values of `value` are overwritten with null when the other
     side has `value` (output above). An existing pipeline would lose correct numbers without an error;
   - the Output editor's chart preview (`OutputPreviewPane.tsx:70`): `headers` goes from `["value"]` to `[]`, so a chart on `value` goes blank.

   Revise D2 so that no value a run reads today is lost, and correct the sentence "Not made worse". Two shapes that do it:
   (a) only a null item that is the run's first row holds every column of the reply as null (one row, so the "multiply a wide reply" objection
   does not apply, and it is the same idea as `ObjectPreviewRows.completed`); this also repairs the losses that null-first replies have today; or
   (b) leave a null item as `{"value": null}` when the reply's objects themselves have a column `value`, since then it adds no column.
   Another shape is fine if it meets the test below. Bring the spec delta's wording in line ("holds no value and adds no column" fits both).
   Add to task 1.2 a case with the null **first** and objects that have `value`: the run's rows, joined by name with a side that has `value`,
   keep their numbers. This case is green on today's code, so label it a guard and show it red against a plain empty row (task 4.1).

### Non-blocking notes
- `flattenedRows` is shared by every connector and by the webhook path without a stored shape, not only by REST. D2 and the README text should say
  that the rule applies to all of them.
- The schema can mark `id` as never empty while the null item's row has none, because nullability counts objects only. That is so today and the
  plan does not claim otherwise; one line in D2 would keep a reader from taking "agree" to include it.
- The spec delta names the preview for SQL; the source page has no SQL preview (`useSourcePreview.ts` answers "not supported"), so for D1 "the cell
  shows as a missing value" is about the API preview, pipelines and panels. Say so in the PR text.
- `fetchRestPreview` must keep `newestObject` when it rebuilds the reply (gcs and s3 use it).
