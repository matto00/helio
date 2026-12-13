## Why

HEL-2075 gave the Settings audit table's focusable id (a resource id or an API token id) a hover state: a reserved
transparent bottom border that turns `--app-border-strong` on hover. The id span is `display: block`, so the span,
and therefore its bottom border, is as wide as the whole cell. For a UUID that fits its column, the hairline runs
past the end of the text (the ticket estimates about 38 px). The underline should mark the value, not the column.

HEL-2075's DESIGN.md truncated-value note does not mention the hover underline, and its archived task 3.5 still
describes a background wash that task 3.6 replaced.

## What Changes

- The id span sizes to its text: `width: fit-content; max-width: 100%` (kept `display: block`, so it stays on its own
  line). A short id's hover underline ends where the text ends; an id wider than its column is still capped at the
  cell width, so the ellipsis is unchanged, and on focus the id still un-clips and wraps inside its cell.
- The HEL-2075 Playwright guard gains an assertion that the id's box (and so its underline) is no wider than its
  visible text, shown failing on the current CSS first.
- DESIGN.md's truncated-value note describes the hover underline (a reserved transparent bottom border that turns
  `--app-border-strong`, as wide as the visible text).
- The archived HEL-2075 change's task 3.5 gets a note that its background wash was dropped and task 3.6 replaced it.

## Capabilities

### New Capabilities

### Modified Capabilities

- `audit-events-ui`: the "Audit table layout does not depend on page contents" requirement additionally states that
  the id's hover underline spans only the visible text.

## Impact

- `frontend/src/features/audit/ui/AuditEventTable.css` (one rule).
- `e2e/hel2075-audit-table-stable-widths.spec.ts` (an underline-width helper asserted at 1280 and 390 px, and the
  390 px UUID headroom probe re-based from the id span's width onto its cell's content width; the file stays under
  ~400 lines).
- `DESIGN.md` (one paragraph).
- `openspec/changes/archive/2026-12-11-audit-table-stable-widths/tasks.md` (a note on task 3.5).
- No backend, schema or API change.
