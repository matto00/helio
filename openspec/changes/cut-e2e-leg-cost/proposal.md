## Why

On EPYC 7763 runners e2e leg 1 still runs over the 20-minute line (1271 s, 1203 s, 1245 s in HEL-2087's PR runs), and
per-leg load has grown since (1312 to 1385 weighted s, 18 new spec files defaulted to the median weight). Four
`waitForTimeout(62_000)` calls exist in three specs; in CI about 155 s of them only sit out the per-user `/api` rate
window (hel1578's two waits, and the part of hel1392's wait beyond its 30 s dwell; the third spec is opt-in and never
runs in CI).

## What Changes

- Measure first: per-leg and per-file times by CPU class from the 12-leg main runs since 9d832e1b7, before choosing.
- Add a test-only backend hook that resets the CALLER's own general `/api` rate-limit bucket. It exists only when the
  backend is started by `scripts/e2e-backend.sh` (env flag) and never on Cloud Run (refused when `K_SERVICE` is set);
  tests prove it is absent (404) in a prod-configured backend.
- Replace the rate-window waits with that reset: both waits in `hel1578-home-changed-dot`, and in
  `hel1392-remount-request-burst` only the part beyond its >30 s on-screen dwell (the dwell stays). Each test keeps its
  assertions and request budgets. The opt-in `hel1575-switch-measurement` is out of scope (0 s in CI).
- Regenerate `e2e/shard-weights.tsv` from recent all-green 12-leg main runs; split a heavy spec file only if the
  measurement shows it is the tail of its leg (behaviour-preserving).
- Measure on PR pushes (no measurement reruns); escalate leg count and the 15 s balance line to the owner with numbers
  if they are not met.

## Capabilities

### New Capabilities
- `e2e-rate-limit-reset-hook`: a test-only reset of the caller's general `/api` rate-limit bucket, unreachable in
  production.

### Modified Capabilities
- `e2e-ci-sharding` (owner rulings of 2026-12-12, escalation HEL-2093-1797137765382-578c42): the 15 s balance line
  becomes "the planned weighted-load spread is at most 15 s" plus a per-CPU-class leg-time report (the measured imbalance
  is reported, not bounded); the e2e matrix is 14 legs (the headroom requirement's leg-count sentence names 14); the
  20-minute line and the 25-minute timeout stay.

## Non-goals

- Raising the 25-minute job timeout, or changing the leg count without an owner ruling.
- Changing the production rate limit, its defaults, or any other limiter (source-fetch, draft-preview, insight, auth
  lockout).
- Dropping, shortening or weakening any e2e assertion, viewport or theme case.

## Impact

Backend: rate-limit routes and config (new test-hook route, env-gated). `scripts/e2e-backend.sh` (sets the flag). Two
e2e spec files plus one shared e2e helper. `e2e/shard-weights.tsv`. A repo check that no deploy file sets the flag.
