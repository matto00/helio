# Mutations (task 3.5)

Each row: the production change made by hand, the specs run, the failing test(s) (raw outputs in `mutation-runs/<name>.txt`, named in the first column), and a revert (`git checkout` of the file, then the baseline). Baseline with no mutation: `m0-baseline.txt`, `Tests: succeeded 23, failed 0`.

| Output file | Mutation | Result | Caught by |
| --- | --- | --- | --- |
| m01-limit9 | `MaxSameHashNames` 8 to 9 | 19 failed | the boundary guards and every nine-name refusal in `SameHashFlatteningSpec`, `SqlRowReaderSameHashSpec`, `CsvDatasetSameHashSpec`, `SourceReadLimitsSameHashSpec` |
| m02-limit7 | `MaxSameHashNames` 8 to 7 | 10 failed | the eight-names guards in the same specs |
| m03-check-dropped | flattener check disabled | 8 failed | `SameHashFlatteningSpec` refusals and "same message for every route" |
| m04-keys-not-full-names | nested names hashed as bare keys | 2 failed | "clash only as full dotted names", the spread-over-rows/nested case |
| m05-nested-not-counted | only top-level names counted | 6 failed | nested, spread, last-level, same-message tests |
| m06-last-level-not-counted | leaves at the last level not counted | 1 failed | "refuse nine clashing names at the last level the flattener reads" |
| m07-parents-counted | parents counted as names | 1 failed | "accept nine clashing parents ... (guard)" |
| m08-per-row | counted per row, not per batch | 6 failed | "clash over the rows although no row has more than 8", classification old-vs-new |
| m09-repeats-counted | a name counted once per row | 3 failed | "exactly 8 names in every row (guard)", `ClassifyWorkSpec` "touch a number of fields in step with the fields", `SameHashUnchangedSpec` "classify as rows x names did, on rows with disjoint names and on map-like batches" |
| m10-map-keys-counted | keys of a map path counted | 1 failed | "accept clashing keys that are data under a map path (guard)" |
| m12-row-search-restored | per-name search over rows restored in classification | 1 failed | `ClassifyWorkSpec` "touch a number of fields in step with the fields" |
| m18-empty-prefix-rule | hash of a nested name built with the wrong empty-prefix rule (tests hash 0, not emptiness) | 1 failed | "equal the hash code of the name built from its parts" |
| m13-trimmed-not-checked | trimmed CSV header not checked | 1 failed | "only when trimmed" |
| m14-sql-dropped | SQL label check disabled | 3 failed | `SqlRowReaderSameHashSpec` |
| m15-dataset-dropped | dataset column check disabled | 1 failed | `CsvDatasetSameHashSpec` "columns clash" |
| m16-violation-no-header | `CsvLimits.violation` no longer checks the header | 8 failed | upload, URL create, URL refresh, stored-file preview/refresh, engine CSV, inference |
| m17-objectrows-dropped | `CsvObjectRows` check disabled | 1 failed | "refuse the same header" |
| m19-engine-csv-size-text | engine CSV load keeps the size text | 1 failed | "read-limit exception naming the source when the header clashes" |
| m20-scala-hashmap-in-limit | `mutable.HashMap` back in `tooManySameHash` | 1 failed | `SameBucketWorkSpec` "names whose hash codes share a bucket" |
| m21-distinct-restored | `distinct` back in `DistinctNames.of` (covers `resolveWithKey`, dataset column order, `RowColumnOrder.columns`) | 2 failed | `SameBucketWorkSpec` right rows / columns of same-bucket names |
| m22-order-search-restored | per-name search back in `ColumnPositions.order` | 1 failed | insight pack of 32,000 columns |
| m23-convert-header-set | Scala set back in the ConvertFormat duplicate-header check | 1 failed | csv->json same-hash CPU test |
| m24-convert-keyset | key-set check back to a Scala set comparison | 1 failed | json->csv same-hash CPU test |
| m25-summarize-search | per-name search over rows added to `summarize` | 1 failed | "look at each field of each row a fixed number of times" |

Second round (each run separately, specs in the failing column's classes plus the neighbours; every one reverted):

| Output file | Mutation | Result | Caught by |
| --- | --- | --- | --- |
| m26-draftpreview-mutable-map | `DraftPreviewSchema` back to a Scala `mutable.LinkedHashMap` | 1 failed | `SameBucketWorkSpec` "take about the time of ordinary names for rows of same-bucket names" |
| m27-resolvewithkey-distinct | `distinct` back at its own call site in `JoinColumnNaming.resolveWithKey` | 1 failed | `SameBucketWorkSpec` "right rows of same-bucket names" |
| m28-dataset-column-order-linkedhashset | `newDatasetSourceAction`'s column order back to `mutable.LinkedHashSet` | 1 failed | `NewDatasetColumnOrderSpec` "work out the columns of rows of same-bucket names" |
| m29-url-create-size-text | URL create answers the size text, not the header text | 2 failed | `DataSourceServiceCsvSameHashSpec` "URL import with the header message", `CsvSameHashRoutesSpec` "413 for a URL create" |
| m30-url-refresh-size-text | URL refresh answers the size text | 2 failed | `DataSourceServiceCsvSameHashSpec` "URL-backed refresh", `CsvSameHashRoutesSpec` "413 for a URL-backed refresh" |
| m31-convert-dup-header-weakened | duplicate-header failure removed | 3 failed | `ConvertFormatStepSpec` duplicate header, `ConvertFormatSameHashUnchangedSpec` x2 |
| m32-convert-keys-membership-dropped | inconsistent-keys check keeps only the size comparison | 3 failed | `ConvertFormatStepSpec`, `ConvertFormatSameHashUnchangedSpec` (same number of keys, one different) |
| m33-convert-keys-size-dropped | inconsistent-keys check keeps only the membership test | 1 failed | `ConvertFormatSameHashUnchangedSpec` (the first object's keys are a subset of a larger object) |
| m34-name-logged | a header name written to the log on a clashing CSV | 5 failed | the log assertion in each `CsvSameHashRoutesSpec` refusal test |
| m35-flatten-name-logged | a field name written to the log on a flattening refusal | 1 failed | `SameHashPreviewRoutesSpec` "hold no field name" |
| m36-orderrow-per-row-positions | `RowColumnOrder.order` builds the schema's positions per row again (the old per-row schema set) | 1 failed | `SameBucketWorkSpec` "cost a row its own fields, not the schema's names, when ordering a page of narrow rows under a wide schema" |
| m38-classifier-mutable-set | `ColumnClassifier.classify`'s header set back to a Scala `mutable.Set` (evaluation 1, request 1) | 1 failed | `SameBucketWorkSpec` "ColumnClassifier.classify ... a header of same-bucket names" (the same test is the red run on the cycle-1 code: `red-run-cycle2-classifier.txt`, chosen names 1,016 ms of CPU against 8 ms) |
| m37-insight-extras-unsorted | `ColumnPositions.order` leaves the extra keys unsorted (evaluation 1, request 2) | 2 failed | `SameHashUnchangedSpec` "order every head row's cells, and so number its citations, as the replaced rule did", and the `RowColumnOrder` old-vs-new test |

Every mutation named in task 3.5 has now been run. "`Vector.contains` restored in the insight pack" is m22 (the insight pack orders through `ColumnPositions`).
