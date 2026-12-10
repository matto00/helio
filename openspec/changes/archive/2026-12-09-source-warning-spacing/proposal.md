## Why

On the source detail panel the REST paging warning and the SQL TLS warning sit flush (0 px) against the open
settings form's Save/Cancel row, while every other block is separated by a 12 px token gap. Inside the SQL settings
form, the TLS warning's own `margin-bottom` stacks on the form's 16 px column gap, leaving ~28 px below it against
~8 px above it. Both read as layout bugs (HEL-1864 final-gate skeptic finding).

## What Changes

- The panel-level slot after `EditSourceSettings` gets a design-token gap (`--space-3`) between the Save/Cancel row
  and whichever warning follows; the paging warning and the TLS warning get the same gap.
- The TLS warning stops carrying an outer margin that leaks into flex/gap layouts; the spacing above and below it
  inside the SQL settings form becomes even, using tokens only.
- The add-source modal's SQL tab (`forms/SqlTab.tsx`, the third `SqlTlsWarning` consumer) has uneven
  8/20 px spacing around the warning; removing the warning's outer margin makes it an even 8/8 px there, matching that
  field's own `--space-2` rhythm (deliberate and measured; no other SQL-tab gap changes).
- Optionally (only if small and behaviour-preserving) the duplicated warning-surface declarations shared by
  `.sql-tls-warning` and `.source-detail-panel__paging-warning` move to one shared class.
- Jest/Playwright red-first assertions on computed boxes, plus before/after measurements and screenshots in both
  themes, desktop and phone widths, committed as evidence.

## Non-goals

- No change to warning copy, icons, roles, colours, or when either warning is shown.
- No change to `SourceListTable.tsx` (HEL-2012 owns it) or to any backend code.
- No spacing change to the panel when the settings form is closed beyond what is measured and stated in design.md.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None — a pure CSS spacing fix with no requirement change (`skip_specs: true`).

## Impact

Frontend only: `frontend/src/features/sources/ui/SqlTlsWarning.css`, `SourceDetailPanel.css`,
`EditSourceSettings.css` (and possibly `SqlTlsWarning.tsx`/`SourceDetailPanel.tsx` class names), plus a new
Playwright spec in the repo-root `e2e/`. No API, schema, or dependency change.
