## Why

The HEL-1863 revoked-panel e2e test packs three audiences, two themes, a phone hit-region probe and four
screenshots into one 30 s test. It takes about 26.5 s on a green CI leg and timed out 5 times on 2026-12-06/07,
each time the leg's only failure. A test that close to its budget is a flake source for every PR.

## What Changes

- Measure where the test's time goes, per step, on CI evidence and locally under CPU contention.
- Restructure `e2e/hel1863-revoked-creator-output-panel.spec.ts` so each resulting test runs well inside its
  budget: split per audience (owner, viewer, share-link holder), sharing one seeded fixture, and remove
  avoidable waits. Every existing assertion and screenshot is kept.
- A per-test timeout change only if measured step times justify it.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only restructuring; product behaviour is unchanged (`skip_specs: true`).

## Impact

- `e2e/hel1863-revoked-creator-output-panel.spec.ts` (and, if needed, a small `e2e/support/` helper).
- No frontend, backend, schema or config change, unless the measurement shows a product-caused slow step,
  which stops the lane and is reported instead.

## Non-goals

- Raising the global Playwright timeout or the e2e leg sharding.
- Changing the revoked-panel product behaviour (HEL-1863).
- Editing the lanes' known-flake list (the driver owns it; AC4 is closed on merge).
