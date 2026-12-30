# release-candidate-gate Specification

## Purpose
Keeps a release from shipping files that have not passed every test through a merged `rc/` pull request, while an urgent
fix can still go out with a written reason.

## Requirements

### Requirement: An rc pull request runs every test

A pull request from `rc/<x.y.z>/<ticket>` SHALL run every CI job, the whole browser suite and the nightly copies included, so
that it covers every test behind the nightly result. It SHALL fail unless it adds or changes the release notes file of that version.

#### Scenario: release notes missing

- **WHEN** an `rc/0.11.0/HEL-N` pull request does not touch `docs/releases/v0.11.0.md`
- **THEN** CI is red and names the file

### Requirement: The release script needs a merged rc pull request for the exact files

`cut-release.sh` SHALL refuse unless the commit to tag is the merge commit of a pull request into `main` from this
repository's `rc/` branch of exactly the version to cut, and that pull request's newest CI run passed every job on a tree
identical to the commit's. When GitHub's records cannot be read it SHALL refuse. The refusal SHALL say why and how to get there.

#### Scenario: green rc

- **WHEN** `main`'s tip is the merge of a green `rc/` pull request for the next version
- **THEN** the script goes on and links the run

#### Scenario: something merged in between

- **WHEN** `main` moved after the `rc/` pull request was merged, or between its last run and its merge
- **THEN** the script refuses before pushing anything and says to open a new `rc/` pull request

#### Scenario: partial or other run

- **WHEN** the newest run is red or unfinished, a job of it was skipped that `rc` asks for, or the branch is for another version
- **THEN** the script refuses

#### Scenario: dry run

- **WHEN** the script runs with `DRY_RUN=1`
- **THEN** it prints the plan and the answer, changes nothing, and exits non-zero if the release would be refused

### Requirement: One override for an urgent release

The script SHALL accept one override with a written reason, and SHALL print the commit, what was missing and the reason.

#### Scenario: override with a reason

- **WHEN** `SKIP_RC_CHECK` holds a reason and the commit has no green `rc/` run
- **THEN** the script says what was skipped and goes on

#### Scenario: override without a reason

- **WHEN** `SKIP_RC_CHECK` is set but empty or white space
- **THEN** the script refuses

### Requirement: A release starts from a ticket

The `/release` command SHALL take a release ticket and follow a checked-in checklist: open the `rc/` pull request, get every
test green, merge it, get the owner's go-ahead, cut the version and check production.

#### Scenario: starting a release

- **WHEN** someone starts `/release` without a release ticket
- **THEN** it asks for one and points at the ticket template
