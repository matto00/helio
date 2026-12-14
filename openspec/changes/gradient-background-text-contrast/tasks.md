## Standing Constraints

## 1. Measure and red

- [x] 1.1 Lane DB `helio_hel2120` exists; `cd frontend && nice -n 19 npm ci`; start servers with `DATABASE_URL`
      exported in the same command as `start-servers.sh`.
- [x] 1.2 Confirm in the running app that all five surfaces are descendants of `.panel-list` (design.md D2) and that the
      cross-filter activation path from `hel2083-image-tinted-rows.spec.ts` works on a gradient (D5); record both in
      `measurements.md`.
- [x] 1.3 Measure on current code, in the running app, every surface (empty state, phone refresh line, phone chip row,
      cross-filter text and Clear) on every gradient preset and the authored black-to-white gradient, both textures, a
      dark and a saturated window colour, and the default; plus the grid-colour-only banner (and the other panel-list
      surfaces on it); both themes. Record in `measurements.md`; name the two strongest presets per theme.
- [x] 1.4 Move `TINT_ALLOWANCE` to `e2e/support/hel2029-backgrounds.ts` and update its importers (D4).
- [x] 1.5 Write `e2e/support/hel2120-text-contrast.ts`, `e2e/hel2120-text-contrast-desktop.spec.ts` and
      `e2e/hel2120-text-contrast-phone.spec.ts` (D5: boards, regions, assertions; split into the four files named in design.md
      D5 in cycle 2); run both files on current code;
      confirm the black-to-white cells and the grid-colour-only banner are red and the default cells green; record the
      per-user request count and each file's runtime; commit the red output as `.txt` in the change dir before any CSS
      change.

## 2. Fix

- [x] 2.1 Widen the four image-only rules and drop the fill layer (D1) in `frontend/src/app/App.dashboardCanvas.css`;
      update comments.
- [x] 2.2 Add the grid-colour-only `.panel-list` selectors to each rule, with the refresh-line padding override listing
      both selectors after the plate body (D2); verify computed styles and the refresh line's height in the running app.
- [x] 2.3 Update DESIGN.md's carve-out (D3).

## 3. Verify

- [x] 3.1 Both new spec files are green; the four mutations (D5) recorded in `measurements.md`.
- [x] 3.2 `e2e/hel2083-image-plates.spec.ts`, `e2e/hel2083-image-readability.spec.ts`,
      `e2e/hel2083-image-tinted-rows.spec.ts`, `e2e/hel2103-gradient-error-banner.spec.ts` and the
      `hel2029-backgrounds*` specs stay green.
- [x] 3.3 Re-measure the 1.3 matrix after the fix and record the after figures; compare the running app in both
      themes for cohesion (screenshots described in `measurements.md`).
- [x] 3.4 Lint, typecheck, format, jest (3 workers) pass; no file this change creates or grows past ~400 lines.
