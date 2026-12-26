## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295` (planning artifacts untracked). `prior-reports.sh`: `READY count=0`.
Method: reading the code. Nothing was compiled or run at this gate, apart from `openspec validate --strict` (valid).

### What I verified (with evidence)

- **The defect is where the design says.** `ObjectStorageDriverCore.preview` for a plan without `objectMatch` calls
  `fetchInUnit(plan, 10, ...)` and returns `readRows`' rows raw; `SourceRefreshPreviewOps.objectPreview` passes
  `outcome.rows` straight to the response. No flattening on that path. `previewGcs`/`previewS3` add none.
- **The other paths flatten.** `inferSchema` goes through `SchemaInferenceEngine.inferFromObjects` (`detectColumns`, then
  `leaves`); a run goes through `EngineSourceLoadOps.flattenedRows`; prefix, glob and newest go through
  `ObjectRowUnion.union`, for schema, preview and run.
- **D1, no larger read.** `ObjectStorageRead.read` parses the whole object; `readRows` only does `rows.take(want)`. Reading 100
  instead of 11 rows changes only the claim (`objectClaimBytes`) and the charge, as `inferSchema` does today.
- **D1, the window matters.** `looksLikeMap` depends on coverage over the batch, so classifying 10 rows can differ from
  classifying 100. The >100-row schema/run gap is real, exists before this change, and is disclosed.
- **D2, one traversal.** `ObjectRowUnion.flatten` is `JsonFlattener.flattenJsObject` plus object leaf to compact text. The parse
  layer yields only objects for JSON and NDJSON. Not flattening in `fetchInUnit` is right: the engine classifies that output.
- **D2, rejected alternative.** `union` does refuse on `rows x columns > maxCells`, so the reason given holds.
- **D3, the key set.** Schema names are the leaves of the window; shown keys plus the window's missing leaves are the same set.
  Collisions, empty objects, null beside object and the depth bound all go through the same `leaves`.
- **D4, refusals.** The same-hash, too-long-names and too-many-columns texts are all matched by `SourceReadLimits.isLimitError`, so
  `previewGcs`/`previewS3` answer `422` through `namedConnectorFailure`, naming the source.
- **D5.** `SourceDetailPanel` renders the rows in `DataGrid`; `deriveColumns` unions keys over 50 rows and sorts; `formatCell`
  shows null and a missing key both as a dash.
- **REST and webhook.** `previewHead` flattens over the full batch; `previewWebhook` goes through the engine.
- **HEL-606.** Its branch has `detectColumns(objects, known: Option[KnownPaths] = None)`, so the planned call compiles with both.
- **AC coverage.** AC1: 2.1, 2.2. AC2: 1.2, 3.1. AC3: 1.1. The driver's limit and table notes: 1.4, 3.1. The fixture has the
  needed parts (`service`, stored `schemaNames`, both vendors). No API, schema file, migration or flag change is needed.
- **Existing spec.** The delta agrees with the existing requirements on shared traversal, name bounds and same-hash names.

### Stated selection criterion

"Whether a nested object is a struct (dotted columns) or a map (one column) is decided over all rows of a batch
(`JsonFlattener.detectColumns`). Classifying only the 10 shown rows can give another answer than the schema's 100. So the
preview reads the same `InferRows` rows as `inferSchema`, with the same claim, and classifies over them."

### Verdict: CONFIRM

### Non-blocking notes

1. **Task 1.2 has no mutation behind it.** It promises the prefix, pattern and newest guard is "shown to fail by a mutation", but the
   three mutations in 2.3 all act on the single-file code, which those modes never enter. Add a fourth, for example making
   `ObjectRowUnion.flatten` return the row unflattened, and record it in `mutations.md`.
2. **Keep `truncated` meaningful.** `preview` returns a `FetchOutcome`, and the design does not say what `truncated` becomes. Keep
   it as "the window held more than 10 rows". The service does not read it today.
3. **State the >100-row limit in `preview-columns.md`.** AC1 says the preview matches a run too. That is not guaranteed for a
   single file over 100 rows (a late column, or a map/struct decision that changes over the row cap). The table should say
   so instead of showing an unqualified match.
4. **The README sentence** "the single-object path is unchanged" (connectors README, multi-object section) sits beside the text
   task 3.2 edits; check it still reads correctly.
5. In 1.4, one same-hash case with the nine names spread over rows past the tenth would also prove the refusal comes from
   the window and not from the shown rows.
