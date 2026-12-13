## 1. Measure and prove red

- [x] 1.1 In the running app (lane DB, start-servers.sh), measure the id span's width minus its text width for a UUID resource id that fits its column at 1280 px (and note it at 390 px), in light and dark; save the numbers and screenshots under the main checkout's `.concertino/scratch/HEL-2100/`, and the numbers in this change's `evidence/before-measurement.txt` (numbers taken from the spec helper's console log; no before-fix screenshots were saved to scratch)
- [x] 1.2 In `e2e/hel2075-audit-table-stable-widths.spec.ts`, per design Decision 3: add the underline-width helper to both the 1280 px and the 390 px tests (non-empty 36-character UUID set, each within 1 px of its text width; the `LONG_ID` span found by value, `scrollWidth > clientWidth` and within 1 px of its cell's content width), and re-base the 390 px `uuidSlack` headroom probe onto the cell's content width (same `>= 32`). Run the full spec file on the current CSS: the new UUID assertion fails at both viewports, the re-based headroom probe passes. Commit the red run as `evidence/red-run-underline-width.txt` before touching the CSS

## 2. Fix

- [x] 2.1 Add `width: fit-content; max-width: 100%` to `.audit-event-table__id` in `frontend/src/features/audit/ui/AuditEventTable.css`, with a comment naming HEL-2100 and why (the underline marks the value, not the column)
- [x] 2.2 Re-run the full spec file green (including the re-based headroom probe); run the mutation (remove `max-width: 100%`: the NEW "a long id is capped at its cell and keeps its ellipsis" assertion must fail, quoted by its message) and restore; save `evidence/green-and-mutation-runs.txt`
- [x] 2.3 Re-measure in the running app at 390 and 1280 px in both themes: overshoot gone, ellipsis on a long id, full value on focus; numbers in `evidence/after-measurement.txt` (from the spec helper's console log; the executor saved no screenshots to scratch, the evaluator's `eval-*.png` there are the retained visual evidence)
- [x] 2.4 Run the HEL-866 state-surface contrast guard specs that mention /settings (`e2e/state-surface-contrast-guard-routes-dense.spec.ts`, `e2e/state-surface-contrast-guard-overlays-chrome.spec.ts`; confirm by grep which actually visit /settings and the audit table) and `frontend/src/features/audit/ui/AuditEventTable.test.tsx`, green. If a 36-character UUID shows a spurious ellipsis from subpixel rounding, fix the CSS; never loosen the existing "no 36-character id is truncated" check

## 3. Documentation

- [x] 3.1 Update DESIGN.md's truncated-value note (the HEL-2075 paragraph) to describe the hover underline: a transparent bottom border reserved at rest that turns `--app-border-strong` on hover, sized to the visible text (`width: fit-content; max-width: 100%`), because the hovered row already washes the background
- [x] 3.2 Add a note under task 3.5 in `openspec/changes/archive/2026-12-11-audit-table-stable-widths/tasks.md` saying its background wash was dropped and task 3.6 replaced it; confirm the OpenSpec hygiene pre-commit check accepts it (do not bypass; escalate if refused)

## 4. Gates

- [x] 4.1 lint, typecheck, format:check and the pre-commit hook pass; no file created or grown past ~400 lines
