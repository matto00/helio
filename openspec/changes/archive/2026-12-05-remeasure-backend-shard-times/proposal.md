## Why

HEL-1926 rebalanced the backend CI shards and removed fixed per-leg work, but its headroom against ci-sbt's 660 s
in-step deadline rested on one PR run. A first pass over 44 completed main CI runs after 0bccee9cf (orchestrator
planning read, `extract-backend-timings.py`, distinct executions; raw output in the main checkout's
`.concertino/scratch/HEL-1936/main-timings-raw.txt`) gives a worst "Compile and test" step of 622 s (run 47475184120,
backend (1)), 611 s on another leg of the same run, and 592 s on the newest run. That is 38 s, about 6 %, under the
deadline. Real headroom is not established, so the known-flake entry stays and the deadline/balance must change.

The worst runs are slow on every leg at once (47475184120: 611/622/540/449 s), so runner speed, not only shard
imbalance, drives the tail. Balance alone cannot buy headroom against that; the deadline must also move, inside the
existing step and job bounds.

## What Changes

- Record the measurement (all distinct backend executions of the main runs after 0bccee9cf, per-shard min / median /
  p90 / max of the test step, rerun attempts counted separately, plus the main-only shard-0 prune and save timings) as
  committed evidence and in the PR body.
- Raise ci-sbt's in-step deadline for the backend "Compile and test" step from 660 s to 720 s, with the arithmetic
  showing it stays inside the unchanged 13 min (780 s) step bound and 16 min (960 s) job bound. Update the comments that
  state 660 s.
- Regenerate `backend/project/test-suite-weights.tsv` from current main CI JUnit artifacts with the documented
  procedure, so every discovered suite has a measured weight and no row names a removed suite.
- Carry the measured per-class setup term forward reproducibly (`backend/project/test-suite-setup.tsv` plus a
  `--setup` flag on the generator), so regeneration does not discard it.
- Handle HEL-1926's three reviewer notes: fix the `$EPOCHREALTIME` comma-locale lap arithmetic in
  `scripts/ci-prune-sbt-cas.sh` (it silently reports wrong lap values when a lap crosses a second boundary; it never
  fails) with a deterministic red-first selftest case; add a CI-only parity check that the hang-diagnostics selftest
  leg equals the last backend matrix leg.
- The known-flake entry is NOT removed (no headroom); it is not recorded in the live repo tree, so there is nothing to
  delete here. The PR states the verdict for the driver.

## Capabilities

### New Capabilities

### Modified Capabilities
- `backend-ci-test-execution`: adds a requirement that the backend in-step deadline keeps a stated, measured headroom
  over the worst measured test step.

## Impact

`.github/workflows/ci.yml` (deadline value and comments only, no line-count growth), `backend/project/test-suite-weights.tsv`,
`scripts/ci-prune-sbt-cas.sh` and its selftest, possibly a new small check script plus selftest and its npm wiring,
evidence `.txt` files under this change. No app code, no migration, no test code changes.
