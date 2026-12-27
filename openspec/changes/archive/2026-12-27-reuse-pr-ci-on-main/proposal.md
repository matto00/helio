## Why

Every merge runs the full CI twice on the same code, about 360 runner minutes each time. When main's tree is the tree the
PR already tested, the test jobs repeat an answer (one check that also reads git refs is handled), and the run delays every other lane (20 parallel jobs per account).

## What Changes

- A new `reuse` job runs first on a push to main. It asks GitHub's API whether a green, complete PR run tested exactly
  this tree. It answers "reuse" only when every rule holds; any doubt, error or missing record means a full run.
- On "reuse", the test jobs are skipped: `frontend`, `frontend-jest`, `backend`, `e2e`, `e2e-prod-build`,
  `docker-image`. Still running: `security` (its answer changes with time, not only with code), `backend-compile` (writes
  the sbt and compile caches) and a small new `main-caches` job (writes the two e2e caches that `e2e` leg 1 writes today).
- `ci-complete` checks that the set of skipped and finished jobs is exactly what the decision allows, and on reuse prints
  the PR and a link to its run. Outside reuse a skipped test job now makes it red.
- **Timing data, a changed reading of the ticket:** the ticket asks that jobs uploading timing data still run on main. They
  cannot without running the tests. Under reuse the linked PR run's artifacts (same names, same 14 days) take that role;
  main's own run has none. The PR description says so.
- An off switch: the repository variable `HELIO_CI_REUSE` set to `off`.
- On PRs, one non-blocking step prints what the decision would be for main's current tip, so the API access is exercised.

## Capabilities

### New Capabilities
- `ci-main-result-reuse`: when a push to main may reuse a PR run's result, what still runs, and how it is reported.

### Modified Capabilities
- `ci-production-image-build`: the image build may be skipped on main under result reuse.
- `e2e-node-modules-cache`, `e2e-browser-deps-install`: under reuse, `main-caches` is the one job that saves.

## Non-goals

- No change to which tests exist or to PR runs. No `permissions:` change. No migration.
- No protection against a reviewed-and-merged change that weakens CI itself; that power exists today.

## Impact

`.github/workflows/ci.yml`, `.github/actions/e2e-setup/action.yml`, new scripts under `scripts/`, docs.
