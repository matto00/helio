## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at cc598434ddae4476f099b5a32777c0873aac0084 (artifacts uncommitted). By reading the code; nothing was compiled or run.

### What I verified (with evidence)

- `prior-reports.sh`: READY count=1; `skeptic-design-1.md` read in full.
- The fault is in the code: `ObjectStorageDriverCore.scala:68` `InferRows = 100`, used by one-file `inferSchema` (142-143) and `preview` (165-166); `fetchInUnit` (182) reads `maxRows + 1`. The other modes use `storedRowCap(plan.rowCap)` (146, 171).
- D1 adds no request or parse: `ObjectStorageRead.read` stats, reads and parses the whole object, and `readRows` cuts afterwards (103-105).
- D2: `CreateSourceEnvelope.scala:147` prefers `schema.readNotice`; `SourceRefreshPreviewOps.toInferredSchema:153` passes it to `/infer`; both forms call `rowCapNoticeToast`.
- D4 reach: `detectColumns` has exactly three `Left`s (`JsonFlattener.scala:189, 198, 199`). The gcs and s3 run paths have their own `flattenedRows` calls (`EngineSourceLoadOps.scala:162, 176`), so a wording for those two only is possible.
- D4, `TooWideMessage`: `PatchSetSourceStates.read` holds the `source` where the charge is refused (60-75), and undo goes through the same method (`priorBeside`). `connectorFailure` classifies by `isLimitError`, so the status holds once the text is registered. `PatchSetPipelineResolvers:174` matches a pipeline root's `fetchError`, not this refusal.
- D4, "one file's list alone is at most about 222 MB there": `heldBytes(750000, 16777216)` is 222.0 million bytes, against a pool of 369.1 million. `StoredSchemaStep.sizes` counts a source once per step (`distinctBy(_._1)`), so a self-join does not double it.
- CSV: `CsvRowParser.scala:22` makes an empty cell null, so the late-empty-cell nullability case of task 4.2 can be red. `SchemaInferenceEngine.join` gives string for timestamp with string and float for integer with float, matching the spec scenarios.
- Spec deltas: a scripted diff of each MODIFIED requirement against its main spec shows only the intended changes; no existing scenario is lost. `openspec validate --strict`: valid.
- `PatchSetWideSourceSpec` is 260 lines and already reaches a too-wide refusal with seeded lists, so task 3.5 is feasible.

### Stated selection criterion

"All of columns, struct-or-map classification, type and nullability then come from the same rows as a run's, for any file: past the cap a run does not read either."

### Prior change requests

- skeptic-design-1.md #1, first argument: "`openspec/specs/pipeline-run-truncation-reporting/spec.md:170` says a kind that observes no count SHALL "emit no advisory rather than a guess, with one exception: a `gcs` or `s3` source with `objectMatch`". D2 makes a one-file source (no `objectMatch`, no count) emit one." — RESOLVED (the MODIFIED delta says "with or without `objectMatch`" and adds the scenario "A one-file source longer than its row cap advises").
- skeptic-design-1.md #1, second argument: "`openspec/specs/multi-object-storage-read/spec.md:97-99` says infer "of such a config" (prefix or pattern) returns `readNotice`, "and SHALL omit it otherwise and for every other source kind". A one-file config now returns it." — RESOLVED (the MODIFIED delta covers a one-object config and keeps the omission for other kinds).
- skeptic-design-1.md #1, request: "Add MODIFIED deltas for both requirements, and list both capabilities in the proposal." — RESOLVED (both deltas exist; proposal "Modified Capabilities" lists all three).
- skeptic-design-1.md #2, CSV: "CSV types can differ. `CsvObjectRows` gives `JsString`, and `SchemaInferenceEngine.inferJsonType` types a date-like string as timestamp. Dates in rows 1-100 and text in row 120 give timestamp from the sample and string from the run's rows." — RESOLVED (task 4.2 tests it; D6 says so).
- skeptic-design-1.md #2, Parquet types: "Parquet types can differ. A DOUBLE column with whole values for 100 rows and `1.5` later is integer, then float (`n.remainder(1) == 0` counts as integer). An optional INT column that is null for 100 rows is string, then integer." — RESOLVED (task 4.2 tests null then number, or whole then fractional).
- skeptic-design-1.md #2, Parquet columns: "Parquet columns can differ. `ParquetRowJson.writeMap` writes a MAP column as a JSON object, so it goes through the same struct-or-map classification as JSON, and late keys are late columns." — RESOLVED (task 4.2 tests a MAP column, or records it with the code that shows it).
- skeptic-design-1.md #2, request: "Drop the parenthetical. Add a CSV or Parquet type scenario to the spec delta, whose only type scenario is numbers then text." — RESOLVED (the parenthetical is gone; scenario "A CSV or Parquet column whose type changes after row 100" added).
- skeptic-design-1.md #3: "D4's claim about `SchemaReadLimits.TooWideMessage` is false: "No single file source can reach it (at most 222 MB by that estimate)"." and "Correct the claim, then do one of these: give this text wording that fits a source of any kind, or a file wording where the source kind is known [...] or leave it unchanged with the true reach stated [...]. It must not be reported as unreachable." — RESOLVED (D4 states the patch-set reach and gives it a file wording in `PatchSetSourceStates.read`; task 3.5 tests it with REST unchanged; the sites that judge several lists together are stated as an open point for the driver, and their single-file reach was checked above).

The four non-blocking notes of round 1 are also addressed: literals for types (D6, 1.1), the permit sentence (Risks), and the three existing assertions named (3.4). The fourth, on "lower the source's row cap", needed no change.

### Criterion drift

Unchanged: D1 holds the sentence recorded in round 1, word for word.

### Verdict: CONFIRM

The design is sound, its claims match the code, and each task has an acceptance signal.

### Non-blocking notes

- Two main requirements in `nested-json-flattening` ("The text of nested column names is bounded..." and "Column names that share one hash code...") say inference, preview and runs give "the same fixed message". With two wordings that is still true for one source on every path, which is the evident meaning, but a half-sentence in the ADDED requirement ("the same text on every path of one source; the wording differs by source kind") would stop a later reader from seeing a conflict.
- The patch-set wording "The source's fields would take more than 352 MB..." can also appear when a narrower file source is the second wide edit in one set, because `SchemaUnit.charge` refuses for what the unit already holds. The current text has the same inaccuracy. If it fits, add "or edit fewer sources at once".
- D1 does not say how preview uses the extra row its claim covers. Preview must classify over exactly the first `cap` rows; if it reads `cap + 1`, drop the last before `ObjectPreviewRows`. Otherwise the file with the new column at row `cap + 1` makes preview disagree with the schema. The row-cap-120 scenario of the spec should put its new column in row 121 to catch this.
- Task 3.5: `seed` in `PatchSetWideSourceSpec` writes `source_type = 'csv'`; the `gcs` or `s3` row needs a config the reader accepts. The status to assert is `422`.
