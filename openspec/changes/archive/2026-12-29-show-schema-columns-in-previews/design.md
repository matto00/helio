## Context

Where a preview of rows is made, on main 960eaee00:

| Place | Columns today | Change |
| --- | --- | --- |
| `GET /api/sources/:id/preview`, REST (Google Sheets included) | the 10 shown rows' | the detected schema's (D1) |
| the same, webhook | the 10 shown rows' | the stored schema's (D2) |
| the same, GCS and S3, one object | the schema's (HEL-2268) | row key order only (D3) |
| the same, prefix, pattern or newest file | the schema's (every row null-filled) | none (they do not use `ObjectPreviewRows`) |
| source page (`useSourcePreview`, `DataGrid`) | the reply's, natural sort | the reply's, schema order (D4) |
| helio-mcp source preview (`helioApi/sources.ts`) | passes the reply through | none needed |
| Add source, `POST /api/sources/infer` | the detected schema itself | none |
| Connector and source test | no rows shown | none |
| step preview, draft preview, run | columns come from analyze (the stored schema) | none |

REST detection (`RestSchemaInference.fromPage`) and the REST preview (`rowsForConfig`) both read `RestRootSelector.read` of one
response: every row of page one, or up to the row cap for a `header_row` source. So the preview already holds the rows the schema
is found in and needs no more of the user's API.

## Decisions

### D1: The REST preview goes through `ObjectPreviewRows`

`previewHead` is deleted and `ObjectPreviewRows(rows, 10)` is called inside `fetchExtract`, in the same permit. It classifies with
`JsonFlattener.detectColumns` (the call behind `detectMapPaths`, so the same limits and texts), flattens the shown rows and adds the
missing columns as null. It becomes `private[helio]`.

Differences to handle:
- **Rows that are not objects.** REST keeps them in the preview today (schema detection ignores them). They stay, in place; the nulls go
  into the first shown row that IS an object. With none among the shown rows, nothing is added. The file drivers' result must not
  change: `ObjectPreviewRows` drops non-objects for them today, so they pass only the objects.
- **A map column.** `previewHead` left the object as a JSON object; `ObjectRowUnion.flatten` writes its JSON text, which is what a run
  stores and what the existing spec scenario asks ("no preview column holds a nested object"). The app shows the same characters.

"The schema" for REST is the one found in the rows just read, as for GCS and S3, not the saved one. If the API's data changed since the
last refresh, the preview shows the live columns; the saved schema follows at the next refresh.

### D2: The webhook preview uses the stored schema's names

The rows in hand are not enough: in `incremental` mode the preview reads only the newest deliveries that hold 10 rows, and columns stay in
the schema after their rows are dropped. Reading all rows instead would cost up to 128 MiB per preview and still miss dropped columns.
After a switch back to `replace` the same holds until the next delivery. So both modes read the stored column list, after the rows,
through `StoredSchemaLists.withLists` in the caller's own scope (`SchemaScope.Owned`; `preview` passes the user in). A webhook list
is bounded at ingest (1,000 columns), so this is normally read without a claim; a `replace` list with very long names can take one, and a
`Left` of `withLists` is passed on. A source deleted between the two reads has no extra names, not an error. Database only.

The shown rows keep their values and flattening (the engine's). `ObjectPreviewRows` gets a second entry that takes rows already flat plus
column names, and both entries share the step that adds nulls and orders. A delivery between the two reads can give names of the
newer list; they show as empty and the next preview is right. A source with no rows previews no rows, as today.

A run reads every stored row, so its columns are the schema's, except a column whose last row was dropped: the schema still lists it, the
preview shows it empty and a run's rows do not hold it. That is a schema/run difference `incremental-source-sync` prescribes.

### D3: Order

Every schema of these kinds lists columns in code-unit order of the full dotted name (`inferFromObjects` sorts; `ColumnMerge` uses a
`TreeMap`), and a run's columns are shown in schema order. Each previewed row's keys are written in that order with a `LinkedNameMap`
(today a hashed map: no order past four keys). So the order also holds for a reader that takes keys as they first appear, the first object
row holds every column: its own values, null for the rest. Only that row, so a wide, sparse reply is not multiplied by ten.

### D4: The source page

`DataGrid` sorts derived columns naturally (`age` before `Zip`, `a2` before `a10`), unlike the schema list above it and a pipeline's rows.
`useSourcePreview` returns `headers` for row previews too: the rows' keys ordered by `orderColumns` (the client's one column-order rule)
with the source's `inferredSchema` names; a live column the saved schema lacks follows in code-unit order. Names are taken with
`Object.keys` per row, as `deriveColumns` does. Memoised on rows and schema. `SourceDetailPanel` already passes `headers` to the grid and does not change. `orderColumns` filters with `indexOf` per
name, which is quadratic; a REST schema can have hundreds of thousands of names, so that becomes a pass over a `Set` with the same result.
The rule is one for every kind previewed as rows, so GCS, S3, Twitch and Snowflake previews also take their schema's order.

### D5: Cost

The rest of the rows are walked once (`leaves`), as schema detection of the same reply does. Names held are bounded by the limits
`detectColumns` checks first (750,000 columns, 16,777,216 characters of distinct nested names), which one shown row can already
reach today, so the worst case does not grow. Webhook: at most 1,000 names.

## Risks

- HEL-2293 and HEL-2321 edit the source page; this change touches only `useSourcePreview` there.
- Existing specs that compare whole preview rows with differing keys see the added nulls in the first row; that is the intended change.

## Planner Notes

Self-approved: D1's JSON text for map columns, D3's complete first row, D4's page order. No product question, permission or migration.
