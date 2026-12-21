## Why

`header_row` shaping (HEL-504) expands a header number and pads every row to the header's width with no limit, so a reply of a few kilobytes from a server the user controls can exhaust the backend's heap. The same review found the JSON parser's error, which quotes the reply, going to the log, and an unbounded field store in the Convert format step.

## What Changes

- Header-row shaping checks the column count, each name's length (a number's plain length is computed, not expanded) columns × rows and header text × rows before it builds a row, builds only the rows the source's row cap allows, and no longer does work quadratic in the column count.
- The new refusals are read-limit refusals: curated text, `422` on source-reading routes, `fetchError` on create.
- A 200 reply that is not JSON is logged as category, exception class and body length. The startup legacy-config migration's equal log call is treated the same way.
- A `rowCap` or `maxResponseBytes` number with a huge exponent is refused without being expanded to a big integer.
- The Convert format step counts, but does not store, fields past the header's width, and stores no rows after the first uneven one. Its messages do not change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-read-limits`: header-row shaping is bounded; numeric limits are parsed without expansion.
- `google-sheets-source`: the header-row requirement names its bounds.
- `rest-api-connector`: a non-JSON reply's body never reaches the log.
- `pipeline-convertformat-op`: an uneven CSV row is refused without storing its extra fields.

## Impact

Backend only: `domain/connectors` (`RestRowShape`, `RestRootSelector`, `RestApiConnectorDriver`, `RestRequestIssuer`, README), `domain/engine/SourceReadLimits`, `services/sources` (`SourceRefreshPreviewOps`, `RestSourceConnectorMigration`), `domain/steps/ConvertFormatStep`, and one schema description. No migration, no wire-shape change. Also `domain/connectors/BigQueryTypes.row`: `ListMap` to `VectorMap`, the same quadratic column cost (the query's author picks the column count), same row output.

## Non-goals

Sheets UI (HEL-514); empty-cell and mixed-type semantics (HEL-518); reworking plain REST row reads.
