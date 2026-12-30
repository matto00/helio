# Changed files

The change folder itself (`openspec/changes/select-ci-suites-by-branch/`) is left out.

## Workflows, npm scripts and the pull request template

- `.github/actions/e2e-setup/action.yml`
- `.github/workflows/ci.yml`
- `.github/workflows/e2e-slow.yml`
- `.github/PULL_REQUEST_TEMPLATE.md`
- `package.json`

## Suite selection (new), its selftest, and the browser areas

- `scripts/ci-select.mjs`
- `scripts/ci-select.selftest.mjs`
- `scripts/ci-select/areas.mjs`
- `scripts/ci-select/branch.mjs`
- `scripts/ci-select/graph.mjs`
- `scripts/ci-select/inputs.mjs`
- `scripts/ci-select/paths.mjs`
- `scripts/ci-select/plan.mjs`
- `scripts/ci-select-selftest/areas-cases.mjs`
- `scripts/ci-select-selftest/branch-cases.mjs`
- `scripts/ci-select-selftest/cli-cases.mjs`
- `scripts/ci-select-selftest/cost-cases.mjs`
- `scripts/ci-select-selftest/dev-test-cases.mjs`
- `scripts/ci-select-selftest/drift-cases.mjs`
- `scripts/ci-select-selftest/drift.mjs`
- `scripts/ci-select-selftest/fixture.mjs`
- `scripts/ci-select-selftest/paths-cases.mjs`
- `scripts/ci-select-selftest/plan-cases.mjs`
- `scripts/ci-select-selftest/reader-cases.mjs`
- `e2e/areas.tsv`

## `ci-complete`, reuse on `main`, and the workflow structure checks

- `scripts/ci-main-reuse/decide.mjs`
- `scripts/ci-main-reuse/facts.mjs`
- `scripts/ci-main-reuse/verdict.mjs`
- `scripts/ci-main-reuse/workflow.mjs`
- `scripts/ci-main-reuse-selftest/decide-cases.mjs`
- `scripts/ci-main-reuse-selftest/fixture.mjs`
- `scripts/ci-main-reuse-selftest/rule-cases.mjs`
- `scripts/ci-main-reuse-selftest/structure-cases.mjs`
- `scripts/ci-main-reuse-selftest/structure.mjs`
- `scripts/ci-main-reuse-selftest/verdict-cases.mjs`
- `scripts/ci-main-reuse-selftest/wiring.mjs`
- `scripts/check-ci-backend-selftest-leg.mjs`
- `scripts/check-ci-backend-selftest-leg.selftest.mjs`
- `scripts/check-ci-sbt-no-pattern-kill.mjs`
- `scripts/check-precommit-ci-parity.mjs`

## Running a part of the browser suite

- `scripts/e2e-shard.mjs`
- `scripts/e2e-shard.selftest.mjs`
- `scripts/e2e-shard-selftest/part-cases.mjs`
- `scripts/e2e-shard/commands.mjs`
- `scripts/e2e-shard/partition.mjs`

## Night run

- `scripts/nightly/flaky.mjs`
- `scripts/nightly/gather.mjs`
- `scripts/nightly/results.mjs`
- `scripts/nightly-selftest/flaky-cases.mjs`
- `scripts/nightly-selftest/gather-cases.mjs`
- `scripts/nightly-selftest/mutate.mjs`
- `scripts/nightly-selftest/mutations-2.mjs`
- `scripts/nightly-selftest/mutations.mjs`
- `scripts/nightly-selftest/release-cases.mjs`
- `scripts/nightly-selftest/reporter-cases.mjs`
- `scripts/nightly-selftest/structure-cases.mjs`
- `scripts/nightly-selftest/subject.mjs`

## Release (`require-nightly.mjs` is deleted) and the cost tool

- `scripts/release/cut-release.sh`
- `scripts/release/require-nightly.mjs`
- `scripts/release/require-rc.mjs`
- `scripts/ci-pr-cost.mjs`

## Rules and documents

- `.claude/commands/release.md`
- `CLAUDE.md`
- `CONTRIBUTING.md`
- `MISTAKES.md`
- `openspec/config.yaml`
- `docs/README.md`
- `docs/backend-image.md`
- `docs/ci-main-reuse.md`
- `docs/ci-suites.md`
- `docs/dependency-management.md`
- `docs/dev-data-teardown.md`
- `docs/nightly-browser-checks.md`
- `docs/releases/README.md`
- `e2e/README.md`
