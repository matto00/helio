## Why

One odd value makes a whole source unusable. A PostgreSQL `NaN` or infinity in a float or numeric column makes the
preview, schema detection and every run fail with "SQL execution failed". A `null` item in a REST reply crashes the
source's page when Preview is pressed. Both were reproduced (`evidence/planning-probe-*.txt`).

## What Changes

- A NaN, `Infinity` or `-Infinity` in a SQL float or numeric column is read as null: an empty cell, like a missing value.
  The same goes for a numeric too large for a double (such as `1e400`), which failed the same way.
- The source page shows a REST reply's other rows when one item is `null`; the null item is a row of empty cells.
- A run is unchanged: it already reads a `null` item as a row with no value, so preview and run count the same rows.

## Capabilities

### New Capabilities

### Modified Capabilities

- `sql-database-connector`: how a value that is not a finite number is read.
- `rest-api-connector`: what a null item in a reply is, on the source page and in a run.

## Impact

- Backend: `SqlRowReader.scala` (one expression), connectors `README.md`.
- Frontend: `dataSourceService.ts` (`fetchRestPreview`).
- No API, schema-file, migration, setting or text change. The preview API still answers the item as `null`.

## Non-goals

- Exact long decimals: they are read as doubles everywhere today; changing it changes shown values (own ticket).
- REST items that are plain numbers or strings: unchanged.
- The always empty column `value` that a run gives a `null` item beside objects: unchanged (design D2).
- NaN or infinity computed inside a pipeline: already written as null.
