# release-nightly-gate Specification

## Purpose
Keeps a release from shipping a commit the wide browser checks have not passed on, while an urgent fix can still go out.

## Requirements

### Requirement: The release script needs a green nightly result for the exact commit
`cut-release.sh` SHALL refuse to push or tag a commit unless the newest nightly result for exactly that commit is green. The
refusal SHALL name the commit, say why, give the command that starts a run, and say about how long it takes. A run that tested
nothing SHALL NOT count. If the results cannot be read, it SHALL refuse. A commit whose own nightly workflow has no result job
yet SHALL NOT be refused.

#### Scenario: No green result
- **WHEN** the commit has no nightly result, or its newest result is red
- **THEN** the script stops before pushing anything, with a message that names the commit and how to start a run

#### Scenario: Green result
- **WHEN** the newest nightly result for the commit is green
- **THEN** the script goes on and prints the link to that run

#### Scenario: Skipped night
- **WHEN** the only nightly run for the commit was skipped
- **THEN** the script refuses

#### Scenario: Dry run
- **WHEN** the script runs with `DRY_RUN=1`
- **THEN** it prints the plan and the nightly answer, changes nothing, and exits non-zero if the release would be refused

### Requirement: One override for an urgent fix
The script SHALL accept one override that needs a written reason. It SHALL print the reason, the commit, and which check was
skipped.

#### Scenario: Override
- **WHEN** the owner sets the override with a reason and the commit has no green result
- **THEN** the script says what was skipped and goes on

#### Scenario: Override without a reason
- **WHEN** the override is set but is empty or only white space
- **THEN** the script refuses
