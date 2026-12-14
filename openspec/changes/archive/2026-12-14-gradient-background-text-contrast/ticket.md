# HEL-2120: Gradient dashboard backgrounds: fix text that fails contrast

## Description

While delivering HEL-2103, the lane measured text on dashboards with strong gradient backgrounds and found several
places below the 4.5:1 text contrast minimum (light / dark where both were measured):

- Phone refresh line: 1.02 / 1.00
- Phone chip row: 4.36 / 1.08
- Empty state: 3.43 (light)
- Cross-filter text: 3.43 (light)
- Cross-filter Clear: 1.31 / 4.78
- A dashboard with only a grid colour set (no `data-dashboard-canvas`): banner 2.37 / 2.26

## Acceptance criteria

- Each surface above meets 4.5:1 on the strongest gradient presets, in both themes, measured in the running app before
  and after.
- The approach follows DESIGN.md (tokens, no one-off colours) and matches how HEL-2103 handled the banner.
- An e2e contrast check covers these surfaces and is proved red by a mutation.
- Move `TINT_ALLOWANCE` into `e2e/support/hel2029-backgrounds.ts` so the specs share one value.

## Driver notes (claims to verify)

- HEL-2103's figures were measured on the authored black-to-white gradient with a rough 6-row strip probe
  (`openspec/changes/archive/2026-12-13-gradient-error-banner-plate/measurements.md`), not on the presets; re-measure.
- HEL-2104/2105/2108 also touched backgrounds today; numbers may have moved.
- HEL-2119 (another lane) may touch the contrast-guard e2e support files; merge main before the final gate.
