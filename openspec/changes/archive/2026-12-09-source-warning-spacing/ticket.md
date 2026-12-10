# HEL-2010: Source detail: spacing of the paging and TLS warnings under the settings form

## Description

On the source detail panel, the REST paging warning and the SQL TLS warning (HEL-1864) both sit directly against
the open settings form's Save/Cancel row, with a 0 px gap; other blocks have a 12 px gap. Inside the SQL settings
form, the TLS warning's own bottom margin adds to the column gap, leaving about 28 px below it against about 8 px
above it.

## Acceptance criteria

- [ ] Both warnings keep a design-token gap (e.g. `--space-3`) from the Save/Cancel row when the settings form is
  open, and the two warnings stay consistent with each other.
- [ ] The spacing above and below the TLS warning inside the SQL settings form is even.
- [ ] Checked in the running app in both themes against DESIGN.md.
- [ ] (Fold-in, owner 2026-12-08) The e2e spec also pins the gap between the pending-save confirm row
  (`ConfirmInline`, which replaces Save/Cancel while a save awaits confirmation) and the warning below it at the same
  12 px.

origin_kind: followup
origin_ticket: HEL-1864

## Agent notes

- `.source-detail-panel__paging-warning` and `.sql-tls-warning` share the same slot in `SourceDetailPanel.tsx`.
- `SqlTlsWarning.css` duplicates the paging-warning surface declarations, so a shared warning-surface class could
  remove that duplication.
- The measurements come from the HEL-1864 final-gate skeptic report, in the archived change dir.
