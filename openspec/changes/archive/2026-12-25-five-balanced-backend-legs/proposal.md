## Why

A backend CI leg is stopped at 840 s, and that has blocked merges repeatedly with no failing test. The legs carry about
2,350 s of forked test work per pair of forks today, 173 suites have no measured weight, and two open pull requests add
about 300 s more.

## What Changes

- The `backend` CI job runs five legs instead of four (owner decision 2026-12-25, relayed by the driver). The 840 s
  deadline and two forks at once per leg stay.
- `backend/project/test-suite-weights.tsv` is regenerated from five recent green main runs and covers every suite on main.
- The CI guard that ties the hang-diagnostics selftest to the last leg also checks that `max-parallel` equals the leg
  count, so a later leg-count change cannot silently run legs one after another.
- `MISTAKES.md` and the workflow comments state five legs.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `backend-ci-test-execution`: the leg count must agree across the workflow, enforced by a check.

## Impact

`.github/workflows/ci.yml` (the `backend` job, and one comment in the e2e job), `backend/project/test-suite-weights.tsv`, the backend leg guard and
its selftest, `MISTAKES.md`, one docstring. One more parallel job per CI run. No product code and no test changes.
