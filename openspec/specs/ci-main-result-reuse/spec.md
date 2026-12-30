# ci-main-result-reuse Specification

## Purpose
Lets a push to `main` skip the test jobs only when GitHub's own records prove that a complete, green pull-request run
tested exactly the same code, and runs everything in every other case.

## Requirements

### Requirement: A push to main reuses a PR result only on complete proof
On a push to `main`, CI SHALL skip the test jobs only when GitHub's own records prove that a complete, successful
pull-request run of `.github/workflows/ci.yml` tested exactly the pushed git tree. The proof SHALL require all of: a
non-forced push, first run attempt; exactly one merged pull request from this repository into `main` whose merge commit is
the pushed commit; that pull request being the only one opened from its branch, never retargeted and not part of a stack; the previous tip of
`main` being an ancestor of the PR head; the pushed tree equalling the tree of the run's head commit; no changed path under
`.github/`, `scripts/` or root `package.json`; the pushed tree holding no unarchived OpenSpec change; and the newest such
run being completed and successful. When that run left out the frontend or the backend suite, the proof SHALL also require
that the CI run of `main`'s previous tip is completed and successful. In every other case,
including an error, a timeout, a missing or possibly truncated record, CI SHALL run the frontend and backend
test jobs. A push to `main` SHALL NOT run browser test jobs; the nightly run and the `rc/` pull request do.

#### Scenario: identical tree
- **WHEN** a PR whose branch contained main's tip is merged, its run is complete and green, and the trees are equal
- **THEN** the test jobs are skipped on main

#### Scenario: two merges close together
- **WHEN** a second PR is merged whose branch does not contain the first merge
- **THEN** its push to main runs the frontend and backend test jobs

#### Scenario: direct push
- **WHEN** a commit reaches main without a merged pull request
- **THEN** the frontend and backend test jobs run

#### Scenario: CI files changed
- **WHEN** the merged change touches `.github/`, `scripts/` or root `package.json`
- **THEN** the frontend and backend test jobs run

#### Scenario: unarchived OpenSpec change on main
- **WHEN** the pushed tree holds a directory under `openspec/changes/` other than `archive`, from this merge or an earlier one
- **THEN** the frontend and backend test jobs run, so the archival check still sees main

#### Scenario: a partial run on a green main
- **WHEN** a merged `frontend` pull request left out the backend suite and the CI run of `main`'s previous tip is green
- **THEN** the test jobs are skipped on main

#### Scenario: a partial run on a red main
- **WHEN** a merged pull request left out a suite and the CI run of `main`'s previous tip is red, unfinished or missing
- **THEN** the frontend and backend test jobs run on main

#### Scenario: a merge after a pull request without browser tests
- **WHEN** a pull request that ran no browser test is merged
- **THEN** its push to main starts no browser test job

#### Scenario: records unavailable
- **WHEN** the GitHub API fails, times out or omits a needed field
- **THEN** the decision job succeeds, states the reason, and the frontend and backend test jobs run

#### Scenario: main run repeated
- **WHEN** someone re-runs all jobs of a main run
- **THEN** the frontend and backend test jobs run

### Requirement: Only a run in which every job passed counts
The reused run's latest-attempt jobs SHALL be the jobs and matrix legs that the pushed `ci.yml` defines. Every job that the
selection asks for, recomputed on `main` from the pull request's branch name and the merged file list, SHALL be concluded
`success`; every frontend, backend, hygiene or docs job it leaves out, and the jobs that exist for main pushes alone, SHALL be
`skipped`. Browser test jobs MAY be either.

#### Scenario: a job was skipped or is missing
- **WHEN** the PR run is green but one selected job or leg is skipped, absent or unexpected
- **THEN** the frontend and backend test jobs run on main

#### Scenario: a failed leg passed on a rerun
- **WHEN** the run's latest attempt shows every job and leg as successful
- **THEN** the run counts

### Requirement: The proof cannot be written by a pull request
The decision SHALL use only workflow run, job, pull request, issue event, commit and compare records from GitHub's API. It
SHALL NOT use artifacts, caches, logs, commit statuses, check runs or text produced by a PR run, and SHALL need no token
right beyond `contents: read`.

#### Scenario: stacked pull request
- **WHEN** the merged pull request belongs to a GitHub stack
- **THEN** every test job runs on main

#### Scenario: green run against another base
- **WHEN** another pull request from the same branch exists, or the pull request's base branch was changed
- **THEN** every test job runs on main

### Requirement: Jobs that do more than test still run on main
On every push to main, with or without reuse, the security scan, the hygiene checks, the backend compile job with its cache
saves, and one job that saves the e2e `node_modules` and apt archive caches SHALL run.

#### Scenario: lockfile change under reuse
- **WHEN** a push to main reuses a result and no e2e `node_modules` cache entry exists for its lockfiles
- **THEN** the run saves that entry

### Requirement: ci-complete reports the reuse
`ci-complete` SHALL run on every push to main. On reuse it SHALL succeed only if every test job was skipped and every other
job the push runs succeeded, and SHALL name the pull request and link its run. Without reuse it SHALL fail when any frontend or backend
test job did not succeed, a skipped one included.

#### Scenario: reused result
- **WHEN** a push to main reuses a result and the kept jobs succeed
- **THEN** `ci-complete` is green on the pushed commit and links the PR run

#### Scenario: reuse claimed where it cannot apply
- **WHEN** the decision says reuse on an event other than a push to main, or without a pull request number and run id
- **THEN** `ci-complete` is red

#### Scenario: skipped without reuse
- **WHEN** a frontend or backend test job is skipped and no result was reused
- **THEN** `ci-complete` is red

### Requirement: Reuse can be switched off without a merge
Reuse SHALL be off whenever the repository variable `HELIO_CI_REUSE` is set to anything other than `on`.

#### Scenario: switched off
- **WHEN** the variable is `off`
- **THEN** every push to main runs the frontend and backend test jobs
