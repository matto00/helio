## Why

`e2e/hel2010-source-warning-spacing.spec.ts:145` ("source detail panel: warnings keep a 12px gap from the open form, form closed unchanged") runs both themes and both sources inside one test. On CI it takes 18-32 s against the 30 s default budget (desktop 30.8 s and phone 27.1 s in main run 50858558617), so it fails main's e2e (14) leg intermittently. The failure is the budget, not the product: every measurement is logged before the timeout hits the cleanup DELETE.

## What Changes

- Split the :145 test per theme: one test per (viewport, theme), each doing one theme's REST and SQL passes, so each test does about half the work of today's.
- Set the theme before the first navigation (an init script) instead of a throwaway `/sources` visit per theme, dropping one page load per theme.
- Keep every assertion and every `M|...` measurement line, including the same-theme REST-vs-SQL actions-gap comparison.
- No `test.slow()`. If the split's PR CI timings leave no clear headroom (design.md D4), that is raised to the driver, and `test.slow()` is added only after that escalation is answered.
- Test-only. No product code, no schema, no migration.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. No spec-level behavior changes; `.openspec.yaml` sets `skip_specs: true`.

## Impact

- `e2e/hel2010-source-warning-spacing.spec.ts` only (353 lines today; stays under about 400).
- The e2e shard that carries this file runs two more (shorter) tests; per-test users and sources, so no shared-user request budget is added.
