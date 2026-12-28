## Context

One-file reads on main cc598434d. Every row below is one stat plus one whole-file read (at most 15 MiB) and one whole-file parse
(at most 50,000 rows, 300,000 top-level cells, 750,000 JSON values); the columns only differ in how many parsed rows are kept.

| Path | Rows used, one file | Rows used, prefix / pattern / newest |
| --- | --- | --- |
| schema at create, infer, refresh | first 100 | the row cap |
| preview | first 100 (10 shown) | the row cap (10 shown) |
| run | the row cap, default 1,000, at most 25,000 | the row cap |

The row cap is chosen when the source is created. The rows past 100 are parsed today and thrown away.

## Decisions

### D1: One-file inference and preview use the run's window

`ObjectStorageDriverCore.inferSchema` and `preview` read `SourceReadLimits.storedRowCap(plan.rowCap)` rows for one file, as they
already do for the other modes, and `InferRows` goes away. Inference reads `cap + 1` rows and infers over the first `cap`, so
whether the cap cut the file is known, not guessed. The rows-pool claim is `objectClaimBytes(cap + 1)`, the claim a run makes.

All of columns, struct-or-map classification, type and nullability then come from the same rows as a run's, for any file: past the
cap a run does not read either. This is the fix the ticket's first option describes, and the same one the other modes have.

Rejected: reading every row of the file (up to 50,000). It would list columns a run never produces, which is the fault reversed.
Rejected: keeping 100 rows with a notice. The rows are already downloaded and parsed, so the notice would excuse a saving that is small.

### D2: The bound and what the user sees at it

The bound is the source's row cap (default 1,000, ceiling 25,000), under the unchanged file limits. When the file holds more
rows, the inferred schema carries a `readNotice`, composed next to the existing ones in `MultiObjectMessages.readNotice`:

> The file holds more rows than the 1000-row run cap. Pipeline runs over this source will read only the first 1000 rows, and a
> column that starts later is not listed.

`CreateSourceEnvelope` already turns `readNotice` into `rowCapNotice` on create, which the GCS and S3 forms show as a warning
toast that stays; `/infer` returns it as `readNotice`. No wire or frontend change, so no browser test. Refresh and preview
have no field for an advisory and get none: their columns are a run's columns either way.

### D3: Cost

No request, byte or parse is added. What is added is classifying and folding more parsed rows, and holding them during that.
It is measured (`measurements.md`) before and after, on one CPU with a 1,536 MB heap, for a small file (200 rows), a default-cap
file (1,000 rows, 12 and 300 columns) and files at the limits with a 25,000-row cap (15 MiB; 300,000 cells; about 750,000 values as
mostly distinct nested columns). The acceptable result, fixed before measuring:

- at the default row cap, the added time of one inference or preview is under 1 s for the largest file;
- at the 25,000 cap and the file limits, one inference or preview (after the parse) is under 5 s;
- the peak heap at any shape is not above 1.10 x the larger of (a) a run's read of the same file and (b) today's worst inference, which one row
  holding 750,000 nested values already reaches.

If a result misses this, the executor stops and reports; it does not invent another bound.

**Outcome and ruling.** The first line was missed: 300,000 text cells (1,000 rows x 300 columns) took 2.2 to 2.6 s of inference against 0.27 to
0.35 s. A probe showed the cause: `inferJsonType` tries every text cell against four date formats, even once its column is known to be text. Driver
ruling (`skip-known-text`, self-approved, not the owner's): see D7. A file whose 300,000 cells are all dates gains nothing from it and stays
about 1.0 to 1.1 s slower than today's 100-row sample at the default cap; that is accepted.

The column list of an object source is not charged to the rows pool today in any mode (only a REST inference is). That stays: the most
columns one file can produce is set by its 750,000 values and does not change, and a charge would be a new refusal.

### D4: Refusal texts of file sources

Three refusals of `JsonFlattener.detectColumns` name the root selector: same-hash names, too-long nested names, too many
columns. Columns come from values, so one file cannot reach the third (750,000 values, and each row is a value itself); a prefix
read of many files can, since its check runs before the cell limit.

A new small object in `domain/engine` holds the file wording of these (and of the fourth below) and one function from the shared text to it; any
other text passes through. `ObjectRowUnion`'s private `unionLimit` is replaced by it.

| Refusal | File wording |
| --- | --- |
| same hash | `SourceReadLimits.HeaderSameHashMessage` ("...; rename some columns"), as a union says today |
| nested names too long | "The nested field names in the source's data are too long to flatten (a parent's name is repeated for every field under it); use shorter names or less nesting, or lower the source's row cap" |
| too many columns | "The source's data has more than 750000 different fields to make columns from; use data with fewer fields, or lower the source's row cap" |

It is applied where the error leaves object-storage code or its rows are flattened: one-file inference and preview, the union, and the run's
`flattenedRows` for `gcs` and `s3` only, plus the patch-set edit below. The new texts are recognised by `SourceReadLimits.isLimitError`, so a run names the source and
shows the text and the routes answer `422`. `SourceReadLimits.scala` is 398 lines and must not pass 400. REST, webhook, SQL, BigQuery
and Snowflake texts do not change.

A fourth text, `SchemaReadLimits.TooWideMessage`, is not about reading a file but about listing stored columns inside the 352 MB rows pool. One
file source can reach it: a patch-set edit of the source (rename, delete) charges the stored list and its JSON copy together
(`PatchSetSourceStates.charge`, `stateBothBytes`), and a file of one row with 700,000 nested fields comes to 394 MB. There the source is known, so
`PatchSetSourceStates.read` gives a `gcs` or `s3` source the file wording: "The source's fields would take more than 352 MB to list as
columns; use data with fewer fields, or edit fewer sources at once". It is registered with `isLimitError`, so the status does not change.

The other places that give `TooWideMessage` (`SchemaUnit`, `StoredSchemaLists`, `PatchSetForwardLists`) judge all the lists of one request
together and do not know a kind, and `PatchSetPipelineResolvers` matches the constant. The constant's text (one line, no logic) becomes right for any kind:
"The source's fields would take more than 352 MB to list as columns; use a source with fewer fields (a REST or webhook source can set a
root selector), or list fewer sources at once". A REST user keeps the advice (driver ruling, condition 4).

### D5: Existing sources

A saved source keeps its stored schema until it is refreshed. Its preview, which reads the file, shows the added columns at once, and
runs already produce them. Both flags are off, so only a flag override can have created one. No migration.

### D6: Tests

`ObjectPreviewColumnsSpec` (both vendors, through the real service, a fake bucket and an embedded Postgres) is extended: it already compares
preview, stored schema and run. It gains the late-row cases, and expected types and nullability as
literals (a run's rows carry no types, and re-inferring them with the code under test would prove nothing). Three of its assertions expect the
root-selector texts today; D4 changes them on purpose. For CSV and Parquet the column names of a flat file cannot differ, but types can (a CSV date then text; a
Parquet null then number, or whole then fractional), and a Parquet MAP column goes through the same struct-or-map decision as JSON. Heap and time are a measurement gated by
an environment variable, as `ObjectUnionHeapSpec` is, not a CI test. No live bucket is available; the README and the PR say so.

### D7: Stop checking a column once it is text

Only the fold in `SchemaInferenceEngine.fieldsAndUntyped` changes (the one a connector's rows go through, and the one probed); `inferShallowFromJsObjects`
(pipeline outputs) and `columnType` (the check between objects) stay as they are. In that fold, a column whose type so far is `StringType` skips `inferJsonType`: joining `StringType` with any type gives
`StringType`, so the result cannot change. Presence is still counted, so nullability does not change. Only these few lines change; if more is
needed the executor stops. Every source kind that infers from JSON values uses this, so the claim is proved and not argued: a test
compares the engine with a reference fold written in the test (the unskipped rule) over generated columns, and one planted fault turns it red.
The times are measured again for text, dates and numbers.

## Risks

- A preview or refresh of a one-file source claims 8 KiB x (cap + 1) of the 352 MB rows pool instead of 0.8 MB: 8 MB at the default cap, 192 MB
  at the ceiling, so two such previews at the ceiling wait for each other (or are refused busy after the request's wait). A run and every other
  mode already do this. The large-read permit covers only the read and parse; inference runs after it, bounded by the rows pool, so the
  heap figures are taken with the parsed rows still held.
- A file refused by a nested-name limit past row 100 now has its schema refused at create, where before only the run failed. That is the intent.
