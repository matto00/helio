## Context

Reproduced on main f7097d3f9 with temporary probes (output in `evidence/`):

| Case (PostgreSQL 14.10, embedded) | preview | schema | run |
| --- | --- | --- | --- |
| `NaN`, `Infinity`, `-Infinity` in `float4`, `float8`, `numeric` (9 cases, a normal row beside each) | "SQL execution failed" | same | same |
| `1e400::numeric` | "SQL execution failed" | same | same |

Cause: `SqlRowReader.loop` builds `JsNumber(BigDecimal(rs.getDouble(i)))`; `BigDecimal(Double)` throws
`NumberFormatException` for a value that is not finite. MySQL has no such value, but takes the same line.

The page: `fetchRestPreview` answers `[{id:1}, null, {id:3}]` as sent, and `useSourcePreview`'s `Object.keys(row)` throws
`TypeError: Cannot convert undefined or null to object` while rendering, so the page is replaced by the error boundary.
A run of the same reply succeeds: the item is the row `{"value": null}`, counted as a row (`availableRowCount` 3).

## Goals / Non-Goals

**Goals:** both reads survive; for a SQL source preview, schema and run
agree on the value; for a REST source the page and a run agree on the rows.

**Non-Goals:** exact decimals; REST items that are scalars; the first-row column rules of the union step and Output editor.

## Decisions

### D1. A SQL value that is not a finite number is null

`JsNumber(BigDecimal(v))` becomes `JsNumber(v)`: spray's `Double` constructor gives `JsNull` for a non-finite value and
`JsNumber(BigDecimal(v))` for every other, so no finite value changes (`SqlReadShapesSpec`'s recorded digests stay
as they are). `PipelineRowJson.anyToJsValue` relies on the same rule, and `PipelineStepParitySpec` pins it.

Why empty: JSON has no NaN or infinity, so rows stored in `node_snapshots` can't hold one. BigQuery and Snowflake already
read `NaN` and `inf` as null (`BigQueryTypes.numeric`), and a pipeline already writes a computed one as null (probed:
`anyToJsValue` of NaN and both infinities is null; `a / 0` is null through `DivisionByZero`). Text such as `"NaN"` would
turn the column into a string column and break sums.

The source page has no preview for SQL sources; users meet these cells in pipelines and panels, API clients in the preview too.

What follows for the user, to be said in the PR: the cell shows as a missing value. Filters, sums, averages, charts and
"fill empty" treat it as missing, a count of the column does not count it, and the column is marked as one that can
be empty. In the database a NaN would have made the sum NaN; in Helio the sum is that of the other rows.

All readers go through this one line (create and infer, test query, preview, refresh, run, sample, pipeline preview; there
is no incremental SQL read on main), so nothing else changes. A `float8[]` column is text (`{NaN,1}`) and works today.
Alternative rejected: catching the exception per cell, which keeps a second rule beside spray's.

### D2. A null item in a REST reply is a row with no values

- **Counted.** A run counts it today, and so do the row cap and `availableRowCount`. The preview's 10 rows include it. Kept:
  dropping it would change row counts of existing dashboards.
- **Page.** `fetchRestPreview` turns a null row into `{}`, at the service boundary where wire shapes are normalised
  (`MISTAKES.md`), and keeps the reply's other fields (`newestObject`). Its wire type says `Record | null`, so TypeScript
  asks for it. The grid then shows `—` in each column and neither `useSourcePreview` nor `deriveColumns` can meet a null.
  `deriveColumns`' other callers pass rows of a run or of a schema, which are always objects, so it needs no guard.
- **Run: no change.** A null item is the row `{"value": null}`, for every reply: beside objects, among plain values
  (`[1, null, 2]`) and alone. Tests pin the count and these rows.
- **Known difference, kept.** Beside objects, that row gives a table panel an always empty column `value` which the schema and
  the preview don't have. The first plan removed it with an empty row. Rejected: `UnionStep` (by name), `combine.ts` and the
  Output editor's chart preview take a side's columns from its first row, so for `[null, {"value": 5}]` an empty first row
  would replace real numbers with null in a saved pipeline (design review 1). An empty extra column is the smaller fault.
- **Other callers.** A webhook delivery with an item that is not an object is refused, so a null never gets there. SQL,
  BigQuery, Snowflake, file and Twitch rows are always objects. There is no incremental REST read on main.
- The preview API still answers `null` (spec: an element that is not an object is shown as it is), so API and MCP
  clients see no change.
- Not covered by "agree": a column's "can be empty" mark counts objects only, today and after.

### D3. Long decimals: not here

Measured: `12345678901234567890.123456789` is read as `12345678901234567000` and `0.1234567890123456789012` as
`0.12345678901234568`. A fix in this line would change values and one column type (`float` for `integer`) in previews, while a run would
still store a double, because every JSON number becomes a `Double` there on purpose (HEL-893 D5). It needs
its own decision. Listed for the driver as a possible ticket.

## Tests

- Backend, real PostgreSQL (embedded, as `SyncMarkerRunPathSpec`): one new spec reads all nine kinds plus `1e400` beside normal
  rows, through `executePooled`, `inferSchemaPooled` and `InProcessPipelineEngine.loadRowsWithStats`, and checks that they agree.
- Backend: `RestPreviewColumnsSpec` gets guards for the unchanged run: a null among objects, `[1, null, 2]` and `[null, null]`.
  Preview and run have the same row count. They are green today and shown red under a mutation that drops nulls.
- Frontend, jest: `dataSourceService.test.ts` for the normalisation, and one page-level case with `httpClient` mocked (not the
  service), so that the real service and hook run. No browser test: jest sees the exception and the rows.
- The other tests are red first, on the unchanged code, and red again under a mutation of the fix.

## Risks / Trade-offs

- A NaN disappears silently → accepted; it is how missing values, BigQuery and Snowflake behave. No text is added.
- A null as the reply's first item: the union step and the Output editor's chart preview take columns from the first row only,
  so they miss the objects' other columns. That is so today for any reply with a sparse first row; reported to the driver.

## Planner Notes

Self-approved: null for non-finite, normalising in the service, no change to the backend's preview or run for a null item.
