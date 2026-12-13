## Standing Constraints

## 1. Measure and red

- [x] 1.1 Create/confirm the lane DB `helio_hel2103`, `cd frontend && nice -n 19 npm ci`, start servers with
      `DATABASE_URL` exported in the same command as `start-servers.sh`.
- [x] 1.2 Measure the banner contrast in the running app on current code: every `DASHBOARD_GRADIENT_PRESETS` entry,
      the authored black-to-white gradient, both textures, a dark and a saturated window colour, an image, the default,
      and one grid-colour-only dashboard; both themes; 1280 and 390 px. Panel list forced to fail by route
      interception. Sample the min/5th-percentile/max-luminance pixels of the top padding band (design.md D2).
      Record figures, and where the gradient pixel was sampled, in `measurements.md` in the change dir.
- [x] 1.3 Also measure (evidence only) the cross-filter indicator, empty state, refresh line and chip row on the worst
      gradient; record any failure, and the grid-colour-only banner figure, as follow-up candidates.
- [x] 1.4 Write `e2e/hel2103-gradient-error-banner.spec.ts` (design.md D2), run it on current code, confirm the
      worst-gradient cell is red and the default cell green, record the request count per user, and commit the red
      output as `.txt` before any CSS change.

## 2. Fix

- [x] 2.1 Replace the image-only rule in `frontend/src/app/App.dashboardCanvas.css` with the widened, fill-layer-free
      rule (design.md D1) and update its comment.
- [x] 2.2 Update DESIGN.md's dashboard-background carve-out (design.md D3).

## 3. Verify

- [x] 3.1 The new spec is green; both mutations (design.md D2) recorded.
- [x] 3.2 `e2e/hel2083-image-tinted-rows.spec.ts` and the hel2029 background specs stay green.
- [x] 3.3 Re-measure in the running app (1.2 matrix) and record the after figures in `measurements.md`.
- [x] 3.4 Lint, typecheck, format, jest (3 workers) pass; no file grown past ~400 lines.
