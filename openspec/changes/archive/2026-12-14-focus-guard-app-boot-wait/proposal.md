## Why

HEL-2111 moved the contrast guard off a fixed 5 s `html[data-theme]` window (which was really spent on app boot) onto
`gotoAndAwaitAppBoot` (`e2e/support/appBootWait.ts`). `e2e/focus-presence-guard.spec.ts` still navigates with a plain
`page.goto(route)` and then asserts `data-theme` with the default 5 s window (lines 275-276 on main dabd60aa3), so it
keeps the same boot-time flake. Nothing stops a new guard spec from reintroducing the pattern.

## What Changes

- focus-presence-guard loads its pages through `gotoAndAwaitAppBoot` (all three navigations in the per-view test body: the
  first `/dashboards` load after the cookie handoff, the `/dashboards` load before the theme write, and the route load
  the `data-theme` assertion follows).
- A new static check `scripts/check-e2e-guard-boot-wait.mjs` (+ `.selftest.mjs`): in every e2e guard file, a wait on
  `data-theme` must follow a `gotoAndAwaitAppBoot(...)` navigation, not a bare `goto`/`reload`; fails naming file and
  line. Wired into `.husky/pre-commit` and the `frontend` job of `.github/workflows/ci.yml` next to the other e2e static
  checks, and into `package.json` scripts.
- Red-first evidence: the check run against the unmodified tree fails naming `focus-presence-guard.spec.ts:276`;
  selftest mutations (old pattern restored, explicit-timeout variant, reload variant) are red; the helper is not
  flagged.
- Runtime of focus-presence-guard measured before and after; the contrast guard spec files re-run green.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

(none: test-only change, `skip_specs: true`, as HEL-2111 and HEL-1988.)

## Impact

- `e2e/focus-presence-guard.spec.ts` (must stay at or under ~400 lines; 397 on main).
- New `scripts/check-e2e-guard-boot-wait.mjs`, `scripts/check-e2e-guard-boot-wait.selftest.mjs`.
- `package.json` (two scripts), `.husky/pre-commit`, `.github/workflows/ci.yml` (two run steps).
- Committed `.txt` evidence in this change dir. No product code, API, schema or migration change.

## Non-goals

- Changing what focus-presence-guard measures, its routes, readiness markers or the 200 ms settle.
- Moving every e2e spec (non-guard) onto the boot helper; HEL-1988 audited those.
- Raising any Playwright timeout.
