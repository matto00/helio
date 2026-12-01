## Why

`e2e/hel1587-public-viewer-layout.spec.ts` fails intermittently on PRs with no product change: its two-column
position checks read cell boxes that have not reached their final geometry. Each flake costs a CI rerun and lanes have
had to whitelist it, which also hides a real regression on those lines.

## What Changes

- Probe and record the cause of the varying x (expected: cell boxes read while react-grid-layout's item transitions,
  or its layout sync one effect flush after `--panel-grid-processed-width`, are still in flight).
- Make the md (line 259 area) and lg (line 303 area) geometry checks read only SETTLED geometry, through an e2e
  support helper (reusing `e2e/support/settleTransitions.ts` / `gridProcessedWidth.ts` patterns), without widening any
  tolerance.
- Keep every existing assertion's meaning: same-top, markdown strictly right of the output, form under the output,
  image under the markdown.

## Capabilities

### New Capabilities

### Modified Capabilities

None: test-only change, `skip_specs: true`. The product's public-viewer behaviour is unchanged.

## Non-goals

- No change to `PublicPanelGrid`, RGL configuration or motion tokens (if the probe shows a product defect, that is
  escalated as a product call, not fixed here).
- No change to other flaky specs on the lanes' list.

## Impact

- `e2e/hel1587-public-viewer-layout.spec.ts`, possibly one new or extended file under `e2e/support/`.
- CI: removes `hel1587-public-viewer-layout:211/:259` from the lanes' known-flake list.
