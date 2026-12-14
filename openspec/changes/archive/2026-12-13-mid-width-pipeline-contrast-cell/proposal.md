## Why

The HEL-866 state-surface contrast guard measures pipeline detail at 1440 px (three-column layout), at 1000 px (the
compact spine, HEL-2110) and at 768/390 px (phone shell). Between the compact band's upper edge (1065 px) and the
three-column switch (about 1250 px) the page renders a layout no cell measures: regular (non-compact) spine rows
together with the "Output" disclosure toggle (`data-live-layout="disclosure"`). An invisible hover that only appears
in that combination (for example a regular spine row's controls next to the disclosure, or the disclosure section's
own controls at that width) would ship unseen. The 1100 px entry measures only /home and /connectors.

## What Changes

- Re-measure, on current main, the desktop band where pipeline detail renders regular spine rows in the disclosure
  layout, and pick one width inside it with margin from both edges.
- Add a guard cell for pipeline detail at that width, in both themes, loading through `gotoAndAwaitAppBoot`. The cell
  asserts it actually rendered the intended layout (regular spine rows, `data-live-layout="disclosure"`) and that the
  Output disclosure toggle was a measured candidate, so a layout drift fails loudly instead of passing vacuously.
- After the as-loaded pass, the cell opens the Output disclosure and measures the open state as a second complete
  pass (the "Resize output pane" handle and the opened Output body render only then, and no cell measures them today).
- Prove it red with the `.live-output__toggle` hover rule removed (uncommitted), green on the branch (= main plus the
  guard only, unless the cell surfaces a pre-existing invisible state, which is then fixed here if small and in scope).
- Measure and report the cell's runtime and its e2e shard-leg effect.

## Capabilities

### New Capabilities

### Modified Capabilities
- `state-surface-contrast-guard`: adds a requirement for the mid-width (disclosure, regular spine) pipeline-detail
  cell, and modifies "The guard measures the redesign's narrow layouts" so its width matrix names that width.

## Impact

- e2e: `e2e/support/state-surface-contrast-guard-narrow.ts` (width matrix entry and layout/target assertions), a small
  helper (beside `state-surface-contrast-guard-compact-spine.ts`), and either an existing part spec file or one new part
  file (decided in design.md D3).
- frontend: none expected. Only if the cell surfaces a pre-existing invisible state in pipeline detail at that width.
- CI: two more e2e tests (one per theme).
