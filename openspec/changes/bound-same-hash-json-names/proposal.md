## Why

Rows are hashed maps keyed by field name, and the names come from whoever answers the request. Two kinds of reply make reading them take time that grows with the square of their size:

- Names that share one hash code: 16,000 names (656 KB) take about 3.3 s to infer and 1.6 s to build one row.
- Rows that each have their own names, with nothing special about them: 4,000 rows of 20 names (986 KB) take 16 s in `detectMapPaths`, which looks up every name of the batch in every row. The ticket does not mention this one; it was found while measuring.

Both are in production and reachable by any signed-in user.

## What Changes

- `JsonFlattener.detectMapPaths` refuses a batch in which more than 8 different column names share one hash code, counted over every row and every nesting level, before any hashed map is built from them. The refusal is the existing read-limit `Left`.
- `detectMapPaths` groups a level's rows by name in one pass, so its time grows with the number of names, not rows × names.
- `SourceReadLimits.tooManySameHash` no longer keeps its own hash codes in a Scala mutable map, whose chains a sender can also make long.
- The three other paths that build a row map from names the caller chose get the same check before the first row: a SQL result's column labels, a CSV header (also when the file is added, inferred, refreshed or previewed), and a dataset's columns.
- Ordering a page of stored rows by the Output's columns, typing a draft preview's columns, naming a join's columns and creating a dataset from a run's rows no longer put the names of every row in a Scala mutable set, which names chosen to share a bucket make slow.
- The run summary kept with every Output's history, and the insight pack's row ordering, stop searching all rows or all columns once per name.
- `ConvertFormatStep` compares names without a Scala hashed set, so both directions take time in step with the cell.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `nested-json-flattening`: a bound on names sharing a hash code, and classification in time proportional to the batch.
- `source-read-limits`: the same bound for SQL, CSV and dataset columns.
- `pipeline-convertformat-op`: conversion time proportional to the cell.

## Impact

Backend only. No route shape, schema, migration or frontend change.

## Non-goals

- Memory held by many wide replies at once (HEL-2215) and BigQuery page totals (HEL-2211).
- Helio's own API request bodies, step configs and schemas that turn chosen names into hashed maps, and cell VALUES chosen to clash in `groupby`, `pivot`, `join`, `dedupe` and `lookup`. Measured and reported as separate findings (design D8).
