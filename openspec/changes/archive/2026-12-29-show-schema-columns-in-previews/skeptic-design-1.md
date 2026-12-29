## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed on HEAD 960eaee0063e26b36db848b0b3b7bb0917d80b76 (the plan files are uncommitted). By reading code only; nothing was run.

### What I verified (with evidence)

- `prior-reports.sh` returned `READY count=0`: this is the first design round.
- **The fault is as stated.** `SourceRefreshPreviewOps.previewHead` classifies over all rows but flattens only `take(10)`;
  `SourceWebhookOps.previewWebhook` does `rows.take(10)` or `takeRight(10)`. Neither adds a column from other rows.
- **D1, same rows, one request.** `RestSchemaInference.fromPage` and `rowsForConfig` both call `RestRootSelector.read(json, config)`.
  `fetchExtract` makes the one read and extracts inside its permit. The preview already holds the rows the schema comes from.
- **D1, same limits and texts.** `detectMapPaths` is `detectColumns(_).map(_.mapPaths)`, so a refusal does not change.
- **D1, map column.** `ObjectRowUnion.flatten` writes an object leaf with `compactPrint`; the run's `jsValueToAny` does the same. The existing
  spec already says no preview column holds a nested object.
- **D1, non-object rows.** `ObjectPreviewRows` drops them today and REST keeps them. The plan names both and has a task for each side (1.2, 1.3).
- **D2 is needed.** In `incremental` mode the preview reads only the newest deliveries, and `ColumnMerge` never removes a column, so the rows in
  hand cannot give the list. `StoredSchemaLists.withLists(refs)(f)` exists for a request with no unit, reads ordinary lists with no claim and
  claims otherwise. The 1,000-column bound holds in both modes (`WebhookPayloadReader.columnsOf`, `ColumnMerge.violation`).
- **D2 and the source-scan guard.** `StoredSchemaReadSiteSpec` counts `.inferredSchema` and `inferred_schema` only; a read through `StoredSchemaLists` is
  the route it prescribes.
- **D3 order.** `fieldsAndUntyped` ends in `sortBy(_._1)` and `ColumnMerge.merge` uses a `TreeMap`: both are code-unit order, as is `orderColumns`' `<`.
- **D4.** `SourceDetailPanel` already passes `headers` as columns; `DataGrid` sorts naturally only when it gets none. `orderColumns` has the
  quadratic `indexOf` as described. `columnOrder.ts` imports nothing, and another feature already imports it, so no import cycle.
- **Coverage of the ticket.** Same columns (1.4, 1.5), same order (1.2, 2.2), empty cell (1.2), one nested three-way test per kind (3.1, 3.2). The driver
  limits (no extra request, migration, text or flag) are C3. The red run and the mutations are tasks 1.1 and 3.5.
- No placeholder, deferred decision or missing contract file: the reply's shape does not change, and the API notes and README are task 1.6.

### Stated selection criterion

"It reuses the code the GCS and S3 previews use; no request is added." (proposal.md)
"The rows in hand are not enough: in `incremental` mode the preview reads only the newest deliveries that hold 10 rows, and columns stay in the schema after their rows are dropped." (design.md D2)

### Verdict: CONFIRM

### Non-blocking notes

1. **Prefix, glob and newest-file sources.** The Context table says GCS and S3 get "row key order only (D3)", but a multi-object preview does not
   pass through `ObjectPreviewRows`: its rows come from `ObjectRowUnion.reconcile`, which builds a hashed `toMap`. No task covers that. The new
   requirement is for REST and webhook only and D4 orders the page for all, so this does not block. Limit the table row to one-object
   sources, or order the keys there too.
2. **A reply whose first 10 elements are all non-objects.** D1 adds nothing then, while the spec says the preview has "exactly the columns schema
   detection finds". Add that exception to the requirement, so spec and code agree.
3. **"So this is an ordinary read" (D2).** Columns are bounded at 1,000, but I found the name-length bound (640,000) only on the incremental path. A `replace`
   list with very long names could take the claimed route. `withLists` handles it; pass on its `Left` (busy or too wide), do not assume it cannot happen.
4. **A source deleted between the row read and the list read** gives no list (`lookup.get` is `None`). Treat that as no extra names, not an error or an exception.
5. **`headers` and non-object rows.** Derive the names as `deriveColumns` does (`Object.keys` per row), so that a scalar row is shown as today.
6. **Twitch and Snowflake page order (D4)** goes a little past the ticket. It is disclosed and follows from one shared code path; name it in the PR text.
