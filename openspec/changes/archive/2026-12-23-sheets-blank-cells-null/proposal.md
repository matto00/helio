## Why

Google Sheets sends a blank cell inside a row as `""`. The `header_row` shape keeps it, and the shared inference types
`""` as a non-null string, so a numeric column with one blank cell becomes a non-nullable string column and its rows
carry `""`. The rest of HEL-518 (ragged rows, mixed types, refresh, tab, empty range) already behaves correctly but is
not pinned by tests.

## What Changes

- In a `header_row` row, a cell that is exactly the empty string `""` becomes `null` (like a missing trailing cell).
  Whitespace-only and every other value are unchanged. Header cells are unchanged (a blank header is still refused).
- New tests: blank interior cells (red first), ragged/trailing padding, mixed-type parity with the REST path through
  the shared inference, Sheets refresh replacing `inferred_schema` in place, a failed refresh leaving it intact, empty
  range on refresh, tab required.

## Capabilities

### New Capabilities

### Modified Capabilities

- `google-sheets-source`: the header-row shape reads a blank (`""`) row cell as `null`; refresh semantics for a Sheets
  source are stated and scenario-covered.

## Impact

- `backend/src/main/scala/com/helio/domain/connectors/RestRowShape.scala` (one mapping in row shaping).
- New/extended backend specs under `backend/src/test/scala/com/helio/{domain/connectors,services/sources}/`.
- `backend/src/main/scala/com/helio/domain/connectors/README.md` worked example line 5.
- No migration, no API shape change, no frontend change.

## Non-goals

- Defaulting an omitted tab (the tab stays required, HEL-504 D8).
- Any change to `GoogleSheetsSourceConfig`, the request builder or write paths (HEL-2227).
- Incremental sync (HEL-428).
