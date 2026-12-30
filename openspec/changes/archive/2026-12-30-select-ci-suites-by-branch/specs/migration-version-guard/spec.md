## MODIFIED Requirements

### Requirement: The check is part of the required ci-complete status

The check and its selftest SHALL run as steps of a CI job listed in `ci-complete`'s `needs` that runs on every pull request able to change a migration and on
every push to main, so a pull request whose
merge ref holds a duplicate version cannot report a green `ci-complete`, and a push to main that holds one turns
main's `ci-complete` red.

#### Scenario: Duplicate on a PR merge ref

- **WHEN** a pull request's merge ref (base plus head at the time CI was triggered) holds two migrations with one version
- **THEN** the job that runs the check fails and `ci-complete` fails
