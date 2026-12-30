## Why

`actions/checkout` hung three times in two days while it fetched the code, until the job reached its time limit. The
action already tries a failed fetch three times, but git has no time limit by default, so a silent server never counts
as a failure.

## What Changes

- `ci.yml` and `e2e-slow.yml` set git's own low-speed limit for the whole workflow: a transfer below 1,000 bytes per
  second for 20 seconds is ended, and `actions/checkout` then tries again.
- A guard fails CI when a job in either file could check out without that limit, with a short self-test that runs the
  runner's own git against a local server that never answers.
- No permission, credential, action, job limit or checkout input changes.

## Capabilities

### New Capabilities
- `ci-checkout-stall`: a hung checkout in the CI and nightly workflows is stopped early and tried again.

### Modified Capabilities

None.

## Impact

`.github/workflows/ci.yml`, `.github/workflows/e2e-slow.yml`, `package.json` (one script), new files under `scripts/`.
No product code.

## Non-goals

- Other workflow files (deploy, release, Dependabot, cache janitor).
- A hang while still connecting, which curl ends after its fixed 300 seconds.
- A second try for the second download of the nightly `tickets` job.
