## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at cc598434ddae4476f099b5a32777c0873aac0084 (artifacts uncommitted). By reading the code; nothing was compiled or run.

### What I verified (with evidence)

- The fault is real in the code. `ObjectStorageDriverCore` has `InferRows = 100`, used by one-file `inferSchema` and `preview`; the run's `fetchInUnit` keeps `maxRows + 1`. Prefix, pattern and newest already use `storedRowCap(plan.rowCap)`.
- The file is downloaded and parsed whole before the cut (`ObjectStorageRead.read`, then `rows.take(want)` in `readRows`), so D1 adds no request, byte or parse.
- `GcsConnectorDriver:127` and `S3ConnectorDriver:136` put `rowCap` in the plan for one-file sources too, so D1 can read it. Both forms let the user set it.
- The `readNotice` to `rowCapNotice` path exists: `CreateSourceEnvelope:147`, `SourceRefreshPreviewOps.toInferredSchema`, and the toast in `GcsSourceForm` and `S3SourceForm`. No wire change is needed.
- D4's list of `detectColumns` refusals is complete (three `Left`s). One file cannot reach the 750,000-column one. `isLimitError` matches exact texts, so registering the new ones is necessary, and is planned.
- The preview and refresh callers classify through `SourceReadRefusal`, so the `422` and source name hold once the texts are registered.
- `SourceReadLimits.scala` is 398 lines, as stated.
- `prior-reports.sh`: READY count=0.

The approach (D1 to D3) is sound. The objections below are about a false premise, a false reach claim and unamended specs.

### Stated selection criterion

"All of columns, struct-or-map classification, type and nullability then come from the same rows as a run's, for any file: past the cap a run does not read either."

### Verdict: REFUTE

### Change Requests

1. **Two main specs would contradict the shipped behaviour, and no delta is planned for them.** The proposal lists only `nested-json-flattening`.
   - `openspec/specs/pipeline-run-truncation-reporting/spec.md:170` says a kind that observes no count SHALL "emit no advisory rather than a guess, with one exception: a `gcs` or `s3` source with `objectMatch`". D2 makes a one-file source (no `objectMatch`, no count) emit one.
   - `openspec/specs/multi-object-storage-read/spec.md:97-99` says infer "of such a config" (prefix or pattern) returns `readNotice`, "and SHALL omit it otherwise and for every other source kind". A one-file config now returns it.

   Add MODIFIED deltas for both requirements, and list both capabilities in the proposal.

2. **Task 4.2 rests on a false premise: "the columns and types cannot differ" for CSV and Parquet.** As written, only nullability is tested, and `format-table.md` would report the wrong fault, which the ticket's scope notes ask for by format. From the code:
   - CSV types can differ. `CsvObjectRows` gives `JsString`, and `SchemaInferenceEngine.inferJsonType` types a date-like string as timestamp. Dates in rows 1-100 and text in row 120 give timestamp from the sample and string from the run's rows. (CSV column names cannot differ.)
   - Parquet types can differ. A DOUBLE column with whole values for 100 rows and `1.5` later is integer, then float (`n.remainder(1) == 0` counts as integer). An optional INT column that is null for 100 rows is string, then integer.
   - Parquet columns can differ. `ParquetRowJson.writeMap` writes a MAP column as a JSON object, so it goes through the same struct-or-map classification as JSON, and late keys are late columns.

   Rewrite 4.2 to test a CSV type change (date then text) and a Parquet type change (null then number, or whole then fractional). Also test a Parquet MAP column whose keys or shape change after row 100, or, if no fixture can build one cheaply, record it as the same fault with the reason. Drop the parenthetical. Add a CSV or Parquet type scenario to the spec delta, whose only type scenario is numbers then text.

3. **D4's claim about `SchemaReadLimits.TooWideMessage` is false: "No single file source can reach it (at most 222 MB by that estimate)".** 222 MB is `heldBytes` only. A patch set with one edit, a rename or delete of one source of any kind (`PatchSetDataSourceResolvers` -> `PatchSetSourceStates.charge`), charges `stateBothBytes`, about `275 x columns + 15 x chars + 2 MiB`.
   - Worked example: one JSON row `{"<12-char parent>":{700,000 six-char keys: 1}}`, about 7.7 MB of body, under 750,000 values, 13.3 M name characters (limit 16.8 M), and a struct because it is one row. `heldBytes` is 189 MB, but the charge is 394,097,152 bytes against a pool of 369,098,752. The answer is `TooWideMessage`, which says "set the root selector".

   The scope note asks for every such text a file source can reach. Correct the claim, then do one of these:
   - give this text wording that fits a source of any kind, or a file wording where the source kind is known (`PatchSetSourceStates.read` has the source). REST texts must stay, and `PatchSetPipelineResolvers:174` matches on the constant;
   - or leave it unchanged with the true reach stated (one very wide file source, through a patch-set edit), as an explicit open point for the driver.

   It must not be reported as unreachable.

### Non-blocking notes

- Task 1.1 compares "schema and run also by type and nullability", but a run's rows carry no types. Say how the run side gets them: for example `SchemaInferenceEngine.columnType` over the run's cell values, or expected literals. Do not re-infer with the code under test. Literals are the safer choice.
- The new texts say "lower the source's row cap". A `gcs` or `s3` config edit is a `400` ("create a new source"), so an owner can only do that by creating a new source. The `MultiObjectMessages` texts already say the same, so this is consistent.
- The Risks section says the large-read permit lets only one of these reads go at a time. The permit is released after the parse, so inference and folding run outside it. The rows pool is what limits them. Correct the sentence, and measure D3's figures with that in mind.
- Existing `ObjectPreviewColumnsSpec` assertions expect `FlattenSameHashMessage` and `NestedNamesTooLongMessage` (lines 130, 138, 145). Name them in task 3.4 as deliberate changes, so the edit is not read as a fixture weakened to pass.
