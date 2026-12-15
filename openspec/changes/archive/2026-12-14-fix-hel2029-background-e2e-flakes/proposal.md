## Why

Three tests in the HEL-2029 dashboard-background e2e family fail on CI most days and pass on rerun: two share-view
screenshot tests hang until the 3-minute test timeout, and the 500-row pinned-table scroll test trips its 50 ms
single-long-task budget (53, 53 and 93 ms). Each costs a rerun and trains reviewers to ignore red in this family.

## What Changes

- Root-cause the 3-minute share-view hang from the uploaded CI traces and a probe that captures the hung page's
  state, then fix the cause (product code if the share viewer itself stalls, test code if the stall is a test or
  harness artefact). A raised timeout alone is not a fix.
- Bound every share-view screenshot in `hel2029-backgrounds-color-kind.spec.ts` and
  `hel2029-backgrounds-editor-share.spec.ts` so a future stall fails within seconds, naming the step, instead of
  consuming the whole test budget.
- Replace the scroll test's single-sample `max long task <= 50 ms` check with a measurement decided by CI-runner data
  against a plain-background baseline: a real paint cost is fixed and keeps a budget that fails first; runner noise
  gets a robust check (repeated passes and/or a plain-baseline calibration) that still fails on a deliberate slowdown,
  shown by mutation.
- Record the CI measurements and the root-cause evidence in the change (`measurements.md`).

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

(none expected: the change is test reliability. If the probe proves the share viewer itself stalls, the product fix
adds a `dashboard-backgrounds` delta in this change and this section is updated before the final gate.)

## Impact

- `e2e/hel2029-backgrounds-color-kind.spec.ts`, `e2e/hel2029-backgrounds-editor-share.spec.ts`,
  `e2e/support/hel2029-backgrounds.ts` (shared helpers), possibly a new small spec file if a test is split.
- Possibly `frontend/src` share-viewer or dashboard-canvas code, only if the root cause is a product defect.
- No workflow, schema, backend or shard-weight changes.
