## Why

Steps that group, index or de-duplicate rows by a cell value keep the values in Scala hashed collections. Values chosen
to share one hash code (easy for strings, and possible for numbers) make each of those collections quadratic: HEL-2212
measured 2.2 s for 16,000 such strings in one `groupBy`, against 14 ms. A source's cell values are chosen by whoever
controls the source, and nothing bounds this work in time (HEL-2212 design D9).

## What Changes

- One shared grouping helper that keys rows by a cell value (or a tuple of values) in time close to linear whatever
  the values' hash codes, with the same equality as today and the same output order as today's `groupBy`.
- `aggregate` (groups and `count_distinct`), `groupby`, `pivot` (both levels), `join`, `lookup`, `dedupe` (both
  `keep` modes), `window` (partitions), `fillnull` (mode) and `assert` (`unique`) use it.
- No refusal of any cell value. Output on ordinary data stays byte-identical, row order included.
- `pivot` turns values into column NAMES of an output row. Whether to refuse more than 8 such names sharing one hash
  code (HEL-2212's rule for names) is put to the owner with measured numbers; it is not decided by this change.

## Capabilities

### New Capabilities

- `pipeline-value-keyed-steps`: time and output guarantees of steps that group, index or de-duplicate by cell values.

### Modified Capabilities

(none)

## Non-goals

- Changing the row type (`Map[String, Any]`) or any other structure keyed by column names (HEL-2212 D1).
- Value-keyed collections outside the pipeline steps (charts, insights, summaries): enumerated and reported only.
- A refusal limit on values, unless the owner rules for one.

## Impact

Backend only: `backend/src/main/scala/com/helio/domain/steps/` (nine steps and one new helper) and tests. No API,
schema, migration or frontend change. Not in any file the parked HEL-2215 worktree changes.
