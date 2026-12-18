## Why

`e2e/hel2078-overview-widths.spec.ts:162` ("each table keeps its base geometry") fails on most e2e runs at 375 and
390 px: the pipelines table measures 699 px where the spec expects exactly 700. It is the most frequent e2e failure in
the release-cut window (HEL-2143), and every rerun spends a CI leg.

## What Changes

- Name the cause of the varying pipelines-table width with runner-written red evidence and direct
  `getBoundingClientRect` measurements (not `offsetWidth`, which rounds).
- Fix that cause where it lives. Leading hypothesis (to be proven or refuted first): the pipelines table has no fixed
  minimum width; its width is the intrinsic width of its `white-space: nowrap` columns, and two of those cells
  ("Last Run At", "Updated") render wall-clock relative text ("just now", "N seconds ago"), so the width depends on
  how many seconds passed between seeding and measuring.
- Correct the spec's comment, which claims 700 px is a "base min-width".
- If, and only if, the measured fraction is inherent, compare with a stated tolerance and show a mutation that still
  fails it.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. No user-visible behaviour is meant to change; this is a test-determinism fix (`skip_specs: true`). If the probe
places the cause in product CSS and the fix changes visible geometry, the plan is revised and a spec delta added
before that code is written.

## Impact

- `e2e/hel2078-overview-widths.spec.ts` (the no-folder geometry test).
- Possibly `frontend/src/features/pipelines/ui/*.css` if the cause is in product CSS.
- No backend, schema or migration change.

## Non-goals

- Other flaky tests (see the C11 list), including other hel2078 tests.
- Changing the pipelines table's column set, text or relative-time wording.
