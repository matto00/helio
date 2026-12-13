## Why

The HEL-866 state-surface contrast guard measures pipeline detail at 1440 px (wide spine) and at 768/390 px (phone
shell), but never at a desktop width where the steps column is narrow enough to render its compact two-line rows
(`@container spine-column (max-width: 226px)`). The compact row menu trigger's hover was invisible there (1.00:1) and
only a hand check found it (HEL-2099). Nothing stops the same class of regression from returning.

## What Changes

- Add a narrow guard width for pipeline detail at a desktop viewport width measured (across 769-1440 px, including the three-column switch) to render the compact spine layout
  (the ticket's "about 1000 px"; the exact value is chosen inside the measured range with margin on both sides), in
  both themes.
- The new cell asserts that it actually rendered the compact layout and that an unselected spine row's menu trigger
  was measured, so a layout change that moves the cell out of the compact range fails loudly instead of passing
  vacuously.
- Fix the pipeline-detail Output disclosure toggle's hover (`.live-output__toggle`,
  `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.css`), which has no hover rule at all and renders
  only below the three-column width, so no cell measured it before; the new cell fails on it on today's main. Also any
  app stylesheet whose hover the new cell fails (same rule as HEL-2099), each listed in the report, plus a DESIGN.md
  note where it documents per-control hover rungs.
- A red run with HEL-2099's spine-trigger hover hunk reverted (failing on that trigger only), a red run of the toggle
  before its fix, and a green run of the branch as merged, both themes, recorded as evidence. Because the cell fails on
  today's main (the toggle), the ticket's "green on main" is met as "green on the branch as merged" (scenario "The
  unmutated application passes the compact-spine cell").

## Capabilities

### New Capabilities

### Modified Capabilities
- `state-surface-contrast-guard`: adds a requirement for the compact-spine pipeline-detail cell, and modifies "The guard measures the redesign's narrow layouts" so its width matrix names the compact-spine width.

## Impact

- e2e: `e2e/support/state-surface-contrast-guard-narrow.ts` (width matrix, readiness/coverage assertions), a small
  compact-spine helper and one guard part spec file.
- frontend: `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.css` (the toggle hover) and possibly
  `DESIGN.md`; no component or behaviour change. Because the PR touches `frontend/**`, the final gate includes a
  DESIGN.md visual judgment of the toggle in both themes (collapsed and open, against the 1440 column eyebrow).
- CI: two more e2e tests (one per theme). A new spec file is weighted at the median in `e2e/shard-weights.tsv` until
  the next regeneration.
