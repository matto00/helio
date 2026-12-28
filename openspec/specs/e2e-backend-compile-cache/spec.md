# e2e-backend-compile-cache Specification

## Purpose
Lets each browser test group in CI start from the compiled backend that `main` saved, when that saves time, without ever running old code.

## Requirements

### Requirement: Browser test groups start from main's compiled backend
A CI job that runs browser tests against its own backend SHALL, before it starts the backend, restore the newest backend
compile cache that a push to `main` saved, when the change under test is small. It SHALL NOT save that cache.

#### Scenario: small change
- **WHEN** a group's change touches at most 15 files under `backend/src/main` and no build definition
- **THEN** the group restores the compile cache and compiles only the source files that differ

#### Scenario: wide change
- **WHEN** a group's change touches more than 15 files under `backend/src/main`, or a backend build definition
- **THEN** the group does not restore the cache, logs the reason, and compiles everything

#### Scenario: the change cannot be read
- **WHEN** the checkout holds no parent commit to compare with
- **THEN** the group does not restore the cache, logs the reason, and compiles everything

### Requirement: A browser test group never runs old code
A restored compile cache SHALL only save work: the backend that a group starts SHALL be compiled from the sources the group
checked out.

#### Scenario: cache from other sources
- **WHEN** the restored cache was made from sources that differ from the checkout
- **THEN** every changed source is compiled, and no class of a source that no longer exists is kept

#### Scenario: incomplete cache
- **WHEN** the restore stopped part-way, reported no matched entry although files arrived, or left links that point nowhere
- **THEN** they are deleted, the log carries a warning that says so, and the group compiles everything

### Requirement: The log shows what a group compiled
Every browser test group's log SHALL state whether the compile cache was used and why, and how many main source files the
group compiled.

#### Scenario: passing group
- **WHEN** the backend becomes healthy
- **THEN** the job log holds the number of main source files compiled
