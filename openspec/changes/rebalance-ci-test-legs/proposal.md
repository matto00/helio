## Why

An e2e leg that passes 25 minutes, or a backend group that passes 840 s, fails CI with every test green. Suites added
since the last tables have no measured weight, so both planners pack them too lightly (hel2274 was planned at 52 s).

## What Changes

- The backend weights are regenerated from 11 finished main runs, so new suites have a measured weight.
- The e2e weights are regenerated from 57 finished main runs, so every discovered spec has a measured row.
- A suite or spec with no row is weighed at the 75th percentile of the known rows instead of the median.
- The e2e leg count is read from the workflow's matrix instead of being repeated in the script and in prose.
- The record of the runs that used the previous e2e weights is extended.
- The e2e matrix goes from 14 to 17 legs (owner decision of 2026-12-25, confirmed 2026-12-27).
- The backend matrix goes from five to six legs (owner decision of 2026-12-27).

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `e2e-ci-sharding`: the default weight is defined as cautious; the leg count is 17, with one source.
- `backend-ci-test-execution`: a suite with no weight row gets a cautious default; the leg count is six.

## Impact

`.github/workflows/ci.yml` (strategy and comments only), both weight tables, `scripts/e2e-shard*`,
`backend/project/TestShards.scala`, and the documents that name the leg count. No workflow permission changes.

## Non-goals

- Product code, test bodies, the 25-minute and 840 s limits.
- Running CI for measurement. The profile of five main runs after the change comes after the merge.
- Using fewer runners per pull request: separate tickets.
