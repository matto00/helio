## MODIFIED Requirements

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
