## Why

The CI `frontend` job (timeout 20 min) took 14.4-19.6 min on the last eleven passing runs and was cancelled at 20 min
twice on main (runs 48723777012 and 48741413898). Measured per step (design.md, Measurements): `npm test` is
336-491 s and `check:no-credential-leak:selftest` is 333-427 s; together they are 79-81% of the job. Every timeout
costs a rerun on main and on every lane PR.

## What Changes

- Move `npm test` (root + frontend jest) out of the `frontend` job into a new `frontend-jest` job, a 3-leg matrix.
  Each leg runs the same `npm test` with a CI-only `HELIO_JEST_SHARD=<i>/<n>` variable; a thin wrapper behind the
  `test` script passes `--shard=<i>/<n>` to both jest invocations only when that variable is set.
- With the variable unset, `npm test` runs exactly the commands it runs today (same arguments, same order, same local
  HEL-1442 caps).
- New `check:jest-shards` (real `--listTests` per shard, both suites: every suite in exactly one shard) and its
  failable selftest, both run in the `frontend` job.
- `frontend-jest` joins `ci-complete.needs`; the jest-timing sampler/artifact (HEL-1601) moves to each leg, one
  artifact per leg.
- The `frontend` job keeps every other step unchanged; its timeout comment is updated with the new measurement.

## Capabilities

### New Capabilities
- `ci-frontend-jest-sharding`: jest runs as parallel CI shards with an exact-once partition proof and unchanged
  local behaviour.

### Modified Capabilities
- `ci-jest-timing-capture`: load sampling and the artifact upload move from the `frontend` job to each
  `frontend-jest` leg.

## Impact

`.github/workflows/ci.yml` (`frontend`, new `frontend-jest`, `ci-complete.needs`), root `package.json` (`test` and
two new scripts), new `scripts/run-jest-suites.cjs` (+ root jest test), CLAUDE.md line 22, `scripts/check-jest-shards.mjs` and its selftest,
CONTRIBUTING.md (jest-timing reading procedure, per-leg artifact names).

## Non-goals

- No change to the e2e job, `e2e/shard-weights.tsv` (HEL-2074) or `.husky/pre-commit`.
- No change to any test, jest worker count, retry or timeout; no weighted jest sharding.
- Not speeding up `check:no-credential-leak:selftest` (stays in `frontend`; candidate follow-up).
