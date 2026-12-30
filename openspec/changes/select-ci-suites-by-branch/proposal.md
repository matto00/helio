## Why

Every PR runs every suite: 32 CI jobs and 299 runner minutes (median of 24 green PR runs, 2026-12-28 to 12-30), 222 of
them browser tests. The owner wants the branch name to pick the suites and browser tests to run at night and before a
release.

## What Changes

- A new `select` job reads the branch name and the changed files and picks the suites. Changed files can add a suite,
  never remove one. `ci-complete` accepts exactly the jobs the selection left out.
- `docs/` branches run the security scans, a docs-only check, Prettier and the OpenSpec checks.
- A PR that adds or edits browser tests runs those files plus their area. A `browser:<area>` label asks for an area.
  `e2e/areas.tsv` puts every browser test file in one area.
- **BREAKING (merge rule)**: a normal PR no longer runs the whole browser suite, and no push to `main` runs it.
- The nightly workflow also runs the whole normal browser suite.
- `rc/<version>/<ticket>` branches run everything, the nightly copies included. `cut-release.sh` needs that run for the
  exact files it tags. This replaces the nightly check there.
- `/release` starts from a release ticket, with a checklist.
- `full-test` PRs must give a reason. `CONTRIBUTING.md` holds the rule, `CLAUDE.md` a short table.

## Capabilities

### New Capabilities

- `ci-suite-selection`: which CI jobs a branch runs, and what `ci-complete` accepts
- `release-candidate-gate`: a release needs a merged `rc/` PR that passed every test

### Modified Capabilities

- `ci-main-result-reuse`: a partial PR run can be reused on `main`
- `release-nightly-gate`: removed, replaced by `release-candidate-gate`
- `e2e-slow-lane`: the nightly run includes the whole normal browser suite
- `e2e-ci-sharding`: a part of the suite can be sharded; headroom is measured on nightly runs
- `ci-production-image-build`, `ci-frontend-jest-sharding`, `migration-version-guard`, `e2e-seed-database-guard`: which PRs
  run these jobs
- `e2e-node-modules-cache`, `e2e-browser-deps-install`: `main-caches` is the one job that saves

## Impact

`.github/workflows/ci.yml` and `e2e-slow.yml`, `scripts/ci-select*`, `scripts/ci-main-reuse*`, `scripts/nightly*`,
`scripts/release/*`, `scripts/e2e-shard*`, `e2e/areas.tsv`, docs, the PR template.

## Non-goals

No release, no change to a browser test, no time limits (HEL-2307), no Concertino change (CON-364 did it).
