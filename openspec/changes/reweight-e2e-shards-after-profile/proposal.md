## Why

HEL-2131 regenerated `e2e/shard-weights.tsv` on 2026-12-14. Since then main gained 53 spec files that have no row and
are planned at the 49 s median although they really take about 3050 s together (for example
`hel2043-patch-proposal-card` 226 s), and the weighted specs grew about 13%. The plan looks balanced (2 s spread) but
is not: the slowest e2e leg now reaches the 25-minute job limit, and a leg over it blocks every merge. The after-profile
the e2e-ci-sharding spec asks for after HEL-2131's change was never recorded either.

## What Changes

- Record the after-profile of HEL-2131's weights: per-leg job and test-step times over first-attempt-green main runs,
  the measured imbalance and a per-CPU-model table, next to HEL-2131's before-profile.
- Regenerate `e2e/shard-weights.tsv` with `node scripts/e2e-shard.mjs weights --list <list.json> <runDir>...` from the
  44 first-attempt-green main `ci.yml` runs from 1a3c8c17a to 211392b7a. No hand edits.
- Record how much of the leg spread is the weights and how much is the runner's CPU, and, with numbers, what else would
  be needed to keep the slowest leg under 20 minutes. That part is a report, not a change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None: no requirement text changes (`skip_specs: true`). The change is subject to `e2e-ci-sharding`.

## Impact

- `e2e/shard-weights.tsv` (data only) and evidence files in the change directory.
- The CI e2e leg assignment changes. No product, test, script or workflow change.

## Non-goals

- Changing the leg count, the job time limit, `ci.yml`, `scripts/e2e-shard*`, or any spec file (skip, split or edit).
- Weighting specs that exist only on unmerged branches.
