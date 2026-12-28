## Standing Constraints

- [C1] Never read, search or print a secrets file (any `.env`, `.env.<name>`, `scripts/concertino/.concertino.env`, `.claude/settings.local.json`; only `*.example` is exempt) and never dump an environment. A refused call parks the step; it is not retried in another shape.
- [C2] Red before green: the failing run is saved whole by a redirect to a `.txt` in `.concertino/scratch/HEL-2284/` of the main checkout, copied into this change as evidence with Write, and committed before the fix. Every guard test is shown failing on a deliberate fault.
- [C3] Heavy checks run once per code version through `/home/matt/Development/helio/.concertino/scratch/driver/gate-run.sh`; call `check` first and reuse a REUSE result.
- [C4] At most 2 test workers, `nice -n 19`, one sbt at a time started with exactly `nice -n 19 sbt -J-Xmx6g`, `HELIO_TEST_JVM_XMX=2g`, Bash timeout 600000. Stop only processes you started, by exact PID.
- [C5] Local only: no push, no PR, no CI run, no flag change, no migration, no edit to SourceConfigs, DataSourceWriteOps, DataSourceService or SourceConfigEditService.
- [C6] No existing limit is raised or removed, and no extra remote request is made. No file is created or grown past 400 lines.

## 1. Reproduce (red)

- [x] 1.1 Extend `ObjectPreviewColumnsSpec` (both vendors): compare create schema, refreshed schema, preview and run by column name, and the schema's types and nullability with expected literals, for a file of 150 rows with (a) a nested column first in row 120, JSON array and NDJSON, (b) a nested object that is a struct over 100 rows and a map over 150, and the reverse, (c) numbers then text in one column, (d) a field missing only after row 100 (nullability).
- [x] 1.2 Run it on unchanged code, save the raw red output, and commit it. If (a) or (b) passes, stop and report.
- [x] 1.3 Record for each path how many rows it reads today, from a test or a probe and not only from the code.

## 2. Measure

- [x] 2.1 A measurement spec in the style of `ObjectUnionHeapSpec` (gated by an environment variable, never in CI): time and peak heap of inference and preview over a one-file read, for the shapes in design D3, with one CPU (`-XX:ActiveProcessorCount=1`, pinned) and a 1,536 MB heap. Run it before the fix (window 100) and after.
- [x] 2.2 Write `measurements.md`: command, machine, table before and after, and each acceptance line of D3 with pass or fail. A miss stops the work: report it.

## 3. Fix

- [x] 3.1 `ObjectStorageDriverCore`: one-file `inferSchema` and `preview` use the stored row cap (D1); `InferRows` is gone; a stored cap out of range is its `Left`, as in the other modes. Preview classifies over exactly the first `cap` rows (if it reads one more, it drops it first); in the cap-120 test the new column starts in row 121, so an off-by-one shows.
- [x] 3.2 `MultiObjectMessages.readNotice` (or a sibling beside it) gives the one-file notice of D2; it is set only when the file holds more rows than the cap. Tests: cut at the cap (create `rowCapNotice`, infer `readNotice`), and exactly the cap (none).
- [x] 3.3 The file wording of the three refusals (D4), applied in one-file inference and preview, the union, and the `gcs` and `s3` run; recognised by `isLimitError`. `SourceReadLimits.scala` stays at 400 lines or fewer.
- [x] 3.4 Tests of 3.3: same-hash names spread past row 100 and long nested names, on create (`fetchError`), infer, preview and run, one file and prefix; no text mentions the root selector; REST still does (name the existing test, or add one unit check). The three existing assertions in `ObjectPreviewColumnsSpec` that expect `FlattenSameHashMessage` / `NestedNamesTooLongMessage` change on purpose; say so in `changed-files.md`. Unit test of the third text and of `isLimitError` for every new text.
- [x] 3.5 `PatchSetSourceStates.read` gives a `gcs` or `s3` source the file wording of `TooWideMessage` (D4). Test it by extending `PatchSetWideSourceSpec` (it seeds wide stored lists): a wide `gcs` or `s3` source edited in a patch set gets the new text with today's status (`422`), a REST source keeps the old one. The wording also says "or edit fewer sources at once", since a second wide edit in one set reaches it too. The spec`s `seed` writes a `csv` row; the new case needs a valid `gcs` or `s3` config.
- [x] 3.6 A test that infer and preview of one file make the same requests as before (one stat, one content read), for both vendors; name the existing test if one shows it.

## 4. The other modes and formats

- [x] 4.1 Guards for prefix, pattern and newest with a column first in row 120: schema, preview and run agree. Show the guard red by a deliberate fault (a window of 100 in the union read).
- [x] 4.2 CSV and Parquet, one file, each red before the fix: a CSV column of dates for 100 rows and text in row 120 (timestamp from the sample, string from the run's rows) and a cell empty only after row 100; a Parquet column that is null for 100 rows then a number, or whole then fractional; and a Parquet MAP column whose keys or shape change after row 100. Reuse the Parquet fixtures of the format specs. If a MAP fixture cannot be built cheaply, record it as the same fault, with the code that shows it.
- [x] 4.3 `format-table.md` in this change: JSON, NDJSON, CSV, Parquet by one file, prefix, pattern, newest; each cell same fault, no fault or not applicable, and the test.

## 5. Existing sources and texts

- [x] 5.1 A test for a source whose stored schema lacks the late column: preview and run have it, the stored schema gets it at refresh.
- [x] 5.2 Update the connectors README ("Preview columns"), the drivers' doc comments that say "first 100 rows", and the `gcs`/`s3` lines of `.claude/skills/helio-api-contract/SKILL.md` (one-file `rowCapNotice` / `readNotice`, rows read by infer and preview). Check `schemas/` and `helio-mcp` descriptions of the two notice fields and adjust the text where it says prefix or glob only.

## 5a. After the driver's ruling (`skip-known-text`)

- [x] 5a.1 D7 in `SchemaInferenceEngine.fieldsAndUntyped`, those few lines only; the other two folds are not touched. If it grows, stop.
- [x] 5a.2 A comparison test: generated columns (seeded, at least: text then dates, dates then text, nulls and blanks, numbers then text, booleans, mixed date formats, arrays, a column mixing arrays and dates, in both orders, nested values) through the engine and through a reference fold in the test that never skips; same names, types and nullability. Red on one planted fault (for example skipping once `TimestampType`), raw output saved, fault removed.
- [x] 5a.3 Run the inference specs of every kind that uses the engine (list them with `git grep`).
- [x] 5a.4 Measure text, dates and numbers again with the same command, and update `measurements.md` with the outcome and the accepted date case. Text and numbers must now meet D3's first line (under 1 s added at the default cap); all-date files are the one accepted miss; any other miss stops the work. The "Work stopped" headline goes; the old figures stay as history.
- [x] 5a.5 The one-line text of `SchemaReadLimits.TooWideMessage` (D4). Correct any document that quotes the old text.

## 6. Gates

- [x] 6.1 The changed specs, then every spec that names the touched classes or messages, then one full backend suite through `gate-run.sh`; `scalafix`/quality checks and the hooks as the commit runs them.
- [x] 6.2 `changed-files.md` with every file and the count of full suites run, and why.
