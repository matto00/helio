# e2e-slow-lane Specification

## Purpose
Keeps the e2e sweeps that PR CI skips behind `HELIO_E2E_SLOW=1` running in CI on a schedule, so a regression in them
is caught after merge instead of only by a developer's local pre-merge run.

## Requirements

### Requirement: The slow lane fails when the gated tests did not run
The slow lane SHALL fail if any test in its selection was skipped or if it ran zero tests, so that a broken or renamed
`HELIO_E2E_SLOW` gate cannot produce a green run that exercised nothing.

#### Scenario: Gate not honoured
- **WHEN** the MAXIMAL sweeps are skipped (for example the environment variable did not reach the test process)
- **THEN** the slow-lane job fails and names the skipped tests

#### Scenario: All gated tests ran and passed
- **WHEN** every selected test ran and passed
- **THEN** the job succeeds

### Requirement: Wide browser checks run every night
A CI workflow SHALL run, on a nightly schedule on the default branch, the `HELIO_E2E_SLOW`-gated phone sweeps and the
second-theme and extra-size copies that pull requests do not run, and the whole normal browser suite with the
production-build tests, against a real backend, database and dev server. It SHALL
be startable by hand. It SHALL NOT run on an ordinary pull request or on a push, and it SHALL NOT cancel another run. A
red result of any of these SHALL make the night red.

#### Scenario: Nightly run
- **WHEN** the nightly schedule fires and `main` has a commit without a nightly result
- **THEN** the workflow runs the sweeps, the wide copies and the whole normal browser suite on that commit

#### Scenario: A normal browser test fails at night
- **WHEN** a test of the normal browser suite fails in the nightly run
- **THEN** the nightly result is red and the ticket names the test

#### Scenario: Manual run
- **WHEN** a maintainer starts the workflow by hand on `main`
- **THEN** it runs the same tests on the newest commit, even if that commit already has a result

#### Scenario: Ordinary pull requests do not run it
- **WHEN** a pull request changes none of the files the workflow is filtered on
- **THEN** the workflow does not run, and the pull request's browser jobs run no wide copy

### Requirement: A night without a change is skipped and never counts as green
A scheduled run SHALL run no browser test when the current commit already has a nightly result or another nightly run that is still going,
whatever the time between the two. A skipped night SHALL NOT produce a result for any commit. When the earlier results cannot
be read, the tests SHALL run.

#### Scenario: Main has not changed
- **WHEN** the schedule fires and the current commit already has a green or red nightly result
- **THEN** no browser test runs, the log says why, and the commit keeps the result it had

#### Scenario: A new commit after a green night
- **WHEN** `main` moved after a green night and no run has tested the new commit
- **THEN** the new commit has no green nightly result

#### Scenario: Earlier results unreadable
- **WHEN** the records of earlier runs cannot be read
- **THEN** the tests run
