# ci-checkout-stall Specification

## Purpose
Keeps a git checkout that hangs in the CI and nightly workflows from using up its whole job: it is stopped early and tried
again, and no job can be added without that limit.

## Requirements

### Requirement: A stalled checkout is stopped early and tried again
Every job of `.github/workflows/ci.yml` and `.github/workflows/e2e-slow.yml` SHALL run git with a low-speed limit of
1,000 bytes per second over 20 seconds, set once for the whole workflow, so that `actions/checkout` ends a stalled fetch
and uses its own retries. The setting SHALL NOT change any permission, credential handling or checkout input.

#### Scenario: The server stops answering once
- **WHEN** the server accepts the fetch of a checkout and then stays silent
- **THEN** git ends that attempt after about 20 seconds, the action tries again, and the job goes on

#### Scenario: The server never answers
- **WHEN** every attempt stalls or is refused
- **THEN** the checkout step fails within three attempts, and the log names git's reason

#### Scenario: Healthy checkout
- **WHEN** the server answers normally
- **THEN** the setting adds no time to the checkout

### Requirement: No job can check out without the limit
CI SHALL fail when a job in either workflow file could check out without the limit: the workflow setting is missing or
out of range, a job or step sets it again, a checkout uses SSH, or a job calls a reusable workflow, which does not
receive the setting. The self-test SHALL also run the runner's own git with the workflow's setting against a local
server that never answers, and SHALL judge what git reports, not how long it took.

#### Scenario: The setting is removed or overridden
- **WHEN** a change removes the setting from either file, or sets it in a job or a step
- **THEN** the guard fails and names the file and the job

#### Scenario: The setting has no effect on the runner's git
- **WHEN** the runner's git does not end a transfer to a silent server
- **THEN** the self-test fails
