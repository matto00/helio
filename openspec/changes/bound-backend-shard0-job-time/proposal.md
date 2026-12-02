## Why

`backend (0)` was cancelled by its 900 s job timeout four times on 2026-12-01 (attempt 1 of main run 46708494300 and of
PR runs 46668978642, 46709530217, 46719330950) after a green "Compile and test". Measurement (13 main and 6 PR runs,
counted as distinct job executions, carried-over attempt records removed) shows
the cause is fixed overhead, not test imbalance: `scripts/ci-prune-sbt-cas.sh` takes 107-183 s on every PR leg
(the "PR canary" pre-step) and 128-182 s on shard 0 of every main push that saves, and shard 0 alone also runs the
43-47 s sbt hang-diagnostics selftest. Worst measured shard 0 totals are 904-922 s against a 900 s bound.

## What Changes

- Make `scripts/ci-prune-sbt-cas.sh` fast without changing what it keeps or drops: measure its phases first, then fix
  the dominant one. Same keep/drop lists on the same input, proven by its selftest plus an old-vs-new equivalence run.
- Move the "Selftest sbt hang diagnostics" step off shard 0 (which alone carries the main-only prune and saves) onto
  the last backend leg, so the selftest still runs on every CI run.
- Raise the backend job's `timeout-minutes` from 15 to 16 (expected outcome, design D3): with the selftest on any leg,
  the worst measured pre-steps plus the worst measured test step (653 s) plus post-steps projects to ~766 s, so 15 min
  cannot leave 150 s. D1+D2 are what keep the raise to one minute. Restate the job's budget comment from measurements.
- Check shard packing against measured per-shard JUnit totals; regenerate weights only if the spread is measured.
- Commit the before-measurements (cancelled runs, per-shard step timings) as .txt before any workflow change; the PR
  records per-shard durations before and after.

## Capabilities

### New Capabilities

### Modified Capabilities
- `backend-ci-test-execution`: adds a requirement that each backend leg's measured worst case leaves stated headroom
  under its job timeout, with fixed per-leg overhead (prune, selftests, saves) counted in that budget.

## Impact

`.github/workflows/ci.yml` (backend job), `scripts/ci-prune-sbt-cas.sh` and its selftest, possibly
`backend/project/test-suite-weights.tsv`. No product code, no migration, no change to which tests run.

## Non-goals

- Changing the leg count (owner cap of 4 backend legs, shared account concurrency with e2e's 8).
- Changing the ci-sbt 660 s in-step deadline or the 13 min step bound.
- Skipping or bounding the main-only cache save, or running the PR canary prune on fewer legs (both weaken a guarantee).
