# ci-suite-selection Specification

## Purpose
Decides which CI jobs a branch runs from its name and its changed files, so that a pull request runs the tests it needs
and `ci-complete` still turns red for every job that should have run and did not succeed.

## Requirements

### Requirement: The branch name picks the suites

CI SHALL read the kind of a pull request from its head branch name: `[feature|task|bug]/<suite>/<description>/HEL-N` with
the suite `frontend`, `backend` or `full-test`; the same form without a suite, meaning frontend and backend;
`docs/<description>/HEL-N`; and `rc/<x.y.z>/HEL-N`. Any other name, Dependabot and stack branches included, SHALL run
frontend and backend. A `feature`, `task` or `bug` name with an unknown suite or a missing part, and a malformed `docs/` or
`rc/` name, SHALL fail with the list of valid forms. Security and hygiene jobs SHALL run for every kind except that `docs/`
runs its own checks in place of hygiene.

#### Scenario: frontend only

- **WHEN** a `frontend` pull request changes only frontend files
- **THEN** no backend job and no browser test job runs

#### Scenario: backend only

- **WHEN** a `backend` pull request changes only backend files that no frontend test reads
- **THEN** no frontend test job and no browser test job runs

#### Scenario: full-test

- **WHEN** a `full-test` pull request gives a reason
- **THEN** every test job runs, the whole normal browser suite included

#### Scenario: unknown suite

- **WHEN** the branch is `task/frontned/some-description/HEL-1`
- **THEN** CI is red and the message lists the valid suites

#### Scenario: old-style and tool branches

- **WHEN** the branch is `bug/some-description/HEL-1`, `dependabot/npm_and_yarn/x` or `stack/STACK-3/a1/HEL-1`
- **THEN** the frontend and backend suites run and the whole browser suite does not

### Requirement: Changed files add suites and never remove one

CI SHALL run, besides the suites the name picks, every suite whose tests read a changed file. Both names of a renamed file and
every deleted file SHALL count, and a list of changed files that may be incomplete SHALL NOT be trusted. `.github/`, `scripts/`,
`schemas/`, `shared-test-fixtures/`, root configuration and any path not known to the map SHALL count as frontend and
backend. A check SHALL fail when a tracked top-level entry is not in the map, or when a test names an existing file or directory of
another tree that does not map to that test's suite.

#### Scenario: wrong infix

- **WHEN** a `frontend` pull request also changes a backend source file
- **THEN** the backend jobs run too

#### Scenario: documentation on a code branch

- **WHEN** a `backend` pull request also changes files under `openspec/`
- **THEN** no suite is added

#### Scenario: a file moved out of the backend

- **WHEN** a pull request moves a file from `backend/` to `frontend/` or `docs/`
- **THEN** the backend jobs run, and on a `docs/` branch CI is red

#### Scenario: a file another suite's test reads

- **WHEN** a `backend` pull request changes a backend file that a jest test reads
- **THEN** the frontend jobs run too

### Requirement: Docs branches change documentation only

A `docs/` pull request SHALL run only the security scans, a check that every changed file is documentation, Prettier, the
OpenSpec checks and the other repository checks that read documentation files. Documentation is root `*.md`, `docs/` and `openspec/`, without the files
a test reads. Any other changed file SHALL fail the pull request and be named.

#### Scenario: another file changed

- **WHEN** a `docs/` pull request changes `frontend/src/README.md` or `.claude/skills/x/SKILL.md`
- **THEN** CI is red and the message names the file

### Requirement: ci-complete accepts exactly the jobs that were left out

`ci-complete` SHALL be green only when the selection succeeded with complete and consistent answers, every selected job
succeeded, and every other test job was skipped.

#### Scenario: only deselected jobs skipped

- **WHEN** every selected job succeeded and only deselected jobs were skipped
- **THEN** `ci-complete` is green

#### Scenario: a selected job did not succeed

- **WHEN** a selected job was skipped, failed or was cancelled
- **THEN** `ci-complete` is red and names the job

#### Scenario: a broken selection

- **WHEN** the selection job failed, was skipped, gave no answer, or gave an answer its branch kind does not allow
- **THEN** `ci-complete` is red

### Requirement: full-test needs a reason

A `full-test` pull request SHALL fail unless its body has a line `Full-test reason: <text>` with a real text.

#### Scenario: no reason

- **WHEN** the line is missing, empty, a placeholder or "to be safe"
- **THEN** CI is red and says which line to add

### Requirement: A pull request can run a part of the browser suite

Every browser test file SHALL belong to exactly one area, and a file without one SHALL fail CI. A pull request that adds or
changes a browser test SHALL run that file and the other files of its area. A change to a browser test helper SHALL run the
files that use it, and a change to what the browser test configuration loads SHALL run all of them. A `browser:<area>` label SHALL add that area. The part SHALL run in as few groups as its weighted time needs.
A part that was asked for and matches no test SHALL fail.

#### Scenario: an edited browser test

- **WHEN** a `frontend` pull request edits one browser test file
- **THEN** that file and its area run, in fewer groups than the whole suite

#### Scenario: a label

- **WHEN** a pull request carries `browser:pipelines` before its CI run starts
- **THEN** the files of that area run

#### Scenario: a label added after the run started

- **WHEN** a `browser:<area>` label is added while a run is going or after it ended
- **THEN** nothing starts by itself, and the next push or a re-run of all jobs runs that area

#### Scenario: nothing matches

- **WHEN** the label names an unknown area, or the asked part has no runnable test
- **THEN** CI is red

#### Scenario: an unused browser test support file

- **WHEN** a changed file under `e2e/` is used by no test and is not on the list of files that add nothing
- **THEN** CI is red and names the file

#### Scenario: a new test file without an area

- **WHEN** a pull request adds a browser test file that the area list does not hold
- **THEN** CI is red and names the file
