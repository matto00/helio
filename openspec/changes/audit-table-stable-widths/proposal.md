## Why

Since HEL-2047 every sort of the Settings audit history re-fetches page 1, and the table lays out with
`table-layout: auto`, so its column widths follow whatever text the new page holds: the columns jump on each sort.
At 390 px a long resource id also wraps against the edge of the table's scroll area. Both were present before
HEL-2030.

## What Changes

- The audit table's column widths are set by the stylesheet, not by the page's contents: a fixed table layout with
  explicit per-column widths and a minimum table width, so a sort, a direction toggle or a page change never moves a
  column edge.
- Below that minimum width (390 px phones) the table scrolls horizontally inside its existing bounded scroll box
  instead of squeezing columns.
- A resource id (and the actor's API token id) renders on its own line in the mono micro style and never wraps: an id
  wider than its column is truncated with an ellipsis, and the full value stays reachable by screen reader (full text
  in the DOM), by pointer (`title`) and by keyboard (focusing the id reveals it in full).
- A Playwright guard measures the column widths across every sort key and direction and the 390 px id line, and is
  shown failing on the old CSS.

## Capabilities

### New Capabilities

### Modified Capabilities

- `audit-events-ui`: adds a requirement that the table's column widths are independent of page contents and that a
  long id never wraps, with its full value reachable when truncated.

## Impact

- Frontend only: `frontend/src/features/audit/ui/AuditEventTable.tsx`, `AuditEventTable.css`, their jest test, and
  one new e2e spec under `e2e/` (no shard-weight row yet; HEL-2087 regenerates the weights).
- No API, schema, backend or migration change.

## Non-goals

- No change to sorting, paging or the server API (HEL-2047 owns those).
- No change to the other list tables (Sources, Pipelines, Connectors) or the shared `SortableTable` contract beyond
  what this table needs.
- No resizable columns and no JS width measurement.
