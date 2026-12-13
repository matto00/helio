## Standing Constraints

- [C1] audit_events is append-only for every role (V91 trigger): never DELETE/UPDATE/TRUNCATE audit rows or work around the trigger; e2e-inserted audit rows are left as orphans

## 1. Red evidence (before any implementation)

- [x] 1.1 Reproduce both defects in the running app (lane DB, own dev port): record page-1 header widths for the default sort and every sort key in each direction, and a 390 px screenshot (light and dark) of a long resource id wrapping; save under .concertino/runs/HEL-2075/evidence/
- [x] 1.2 Write the e2e guard e2e/hel2075-audit-table-stable-widths.spec.ts (design D5), run it against the unchanged CSS, and commit the red run as a .txt; verify it fails on both the width (numbers recorded) and the 390 px line-top-count assertions; never delete the inserted audit row (append-only table)

### Frontend

## 2. Fixed layout and column widths

- [x] 2.1 Add per-column modifier classes to HEADER_COLUMNS in AuditEventTable.tsx and set `table-layout: fixed`, per-column percentage widths summing to 100% and `width: max(100%, <N>rem)` (not `min-width`) in AuditEventTable.css (design D1, D2); verify in the running app that widths no longer change across sorts
- [x] 2.2 Render the resource type and the resource id on separate lines, the id in a nowrap/ellipsis mono micro span with `title`; give the actor token id the same treatment (design D3); verify at 390 px in the running app
- [x] 2.3 Make each id span keyboard-focusable and un-truncated on `:focus`, focus ring on `:focus-visible` (design D4); verify `npm run lint` passes with no disable comment
- [x] 2.4 Add the one-line "truncated value" pattern note to DESIGN.md's list-table section (design D4); verify `npm run format:check` passes

### Tests

## 3. Tests and proof

- [x] 3.1 Update AuditEventTable.test.tsx for the new structure (id span text is the full id, `title`, `tabIndex`); verify the targeted jest file passes
- [x] 3.2 Run the e2e guard green on the new CSS, then mutate (revert `table-layout: fixed`; drop `white-space: nowrap` on the id) and show each mutation turns it red; save the runs as .txt evidence
- [x] 3.3 Capture light and dark screenshots at desktop and 390 px of the final table, including a focused truncated id; save under .concertino/runs/HEL-2075/evidence/
- [x] 3.4 Run frontend lint, typecheck, format:check, the audit jest files and hel2047-audit-server-sort.spec.ts; verify all pass and no touched file exceeds ~400 lines
- [x] 3.5 Give the focusable id span a hover state (`--app-surface-raised` wash plus `--app-text` colour) so the HEL-866 state-surface contrast guard passes on /settings in both themes, with no exemption; red run in evidence/red-run-hel866-id-hover.txt, green in evidence/cycle3-green-and-mutation-runs.txt
  - Note (HEL-2100): the `--app-surface-raised` background wash this task describes was dropped; it was invisible against the hovered row (1.00:1). Task 3.6 replaced it with a reserved transparent bottom border that turns `--app-border-strong`.
- [x] 3.6 Replace the id's invisible hover wash (the hovered row already washes the same token, 1.00:1) with a reserved transparent bottom border that turns `--app-border-strong` on hover; the guard asserts the change against the hovered row; red run in evidence/red-run-cycle4-invisible-id-hover.txt, green in evidence/cycle4-green-and-mutation-runs.txt
