## Standing Constraints

- [C1] Never read, search or print a secrets file (`.env`, `.env.<name>`, `scripts/concertino/.concertino.env`, `.claude/settings.local.json`) and never dump an environment.
- [C2] The red run is recorded, saved verbatim as `.txt`, and committed before the implementation.
- [C3] No second flattening: only `JsonFlattener` and `ObjectRowUnion.flatten`.
- [C4] No frontend, migration, flag or API shape change. If one turns out to be needed, escalate.

## 1. Red

- [x] 1.1 Add `ObjectPreviewColumnsSpec` (services/sources, over `ObjectSourceServiceFixture`, one class per vendor): for one nested JSON file, compare the preview's columns with the stored schema's and with a pipeline engine run's, through the real service and the fake bucket
- [x] 1.2 The same comparison for prefix, pattern and newest-file sources (expected green; a guard, shown to fail by a mutation)
- [x] 1.3 Cases for one file: a map over the 100-row window that looks like a struct in the first 10; a column that starts in row 11; a nested NDJSON file; an array value; at most 10 rows shown
- [x] 1.4 Limit cases for one file: nine same-hash nested names and too-long nested names are refused by the preview as a `422` with the schema's text, naming the source and quoting no name; a file over the JSON value limit is refused before flattening
- [x] 1.5 Run the spec, save the runner's output verbatim as `red-run.txt` in the change directory, and commit it with the spec

## 2. Fix

- [x] 2.1 `ObjectPreviewRows`: classify over the window, flatten the shown rows, add the missing columns as null to the first shown row (D2, D3)
- [x] 2.2 `ObjectStorageDriverCore.preview` for one file: read the inference window inside its own rows unit and use 2.1 (D1)
- [x] 2.3 The spec is green; three mutations (classify over the shown rows only, skip the null columns, skip the flattening) each turn a named test red, and a fourth (`ObjectRowUnion.flatten` returns the row unflattened) turns the 1.2 guards red; `truncated` still means the file holds more rows than shown; record them in `mutations.md`

## 3. Check the other kinds

- [x] 3.1 Table in `preview-columns.md` for REST, webhook, GCS and S3 in every mode (and SQL, BigQuery for completeness): preview, schema and run columns, each row backed by a test or a named existing spec
- [x] 3.2 Update the connectors README where it describes object-storage previews

## 4. Verify

- [x] 4.1 Run the object-storage, flattening and source-service specs; compile with no new warnings; no file over about 400 lines
