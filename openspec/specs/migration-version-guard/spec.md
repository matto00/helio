# migration-version-guard Specification

## Purpose
Keep a tree from holding two Flyway versioned migration files with the same version, which stops the backend from
starting, and make the check required through `ci-complete`. Scope: the migration files of the SQL directory; not
class-based migrations.

## Requirements

### Requirement: Duplicate Flyway migration versions fail the check

`scripts/check-migration-versions.mjs` SHALL exit non-zero when two or more versioned migration files
(`V<version>__<description>.sql`, where the `.sql` suffix is matched case-insensitively, the `V` is case-sensitive and
the description is optional, as in Flyway's default configuration) under `backend/src/main/resources/db/migration/`
have versions Flyway treats as equal. Version components separated by `.` or `_` SHALL be compared as integers with
trailing zero components ignored, so `V153`, `V0153` and `V153_0` are the same version, and `V155__a.sql`,
`V155__b.SQL`, `V155__.sql` and `V155.sql` clash. Baseline migrations (`B<version>[__<description>].sql`) are a
separate version space: two of them with equal versions SHALL fail the check, while a `V` and a `B` with the same
version SHALL pass. Repeatable (`R__<description>.sql`) migrations are not supported: Flyway refuses two of them with
the same description and this check does not compare descriptions, so an `R__` file SHALL fail the check and the
message SHALL say repeatable migrations are not supported. Any other file under the migration directory (a script such
as `V155__x.sh`, an extensionless `V155__x`, an undo `U` name, `README.md`, a lower-case `v` name) SHALL fail the check as unrecognised, naming the file, because Flyway 10.20.1
resolves versioned script migrations and baselines besides `V...sql` and this check cannot compare what it does not
parse. The requirement is scoped to the files under that directory: class-based migrations (Java or Scala classes in
package `db.migration`) are not inspected, and the check makes no claim to catch every form Flyway resolves. A tree
with no such clash and no unrecognised file SHALL exit zero.

#### Scenario: Unrecognised file fails closed

- **WHEN** the migration directory holds `V155__a.sql` and `V155__b.sh`
- **THEN** the check exits non-zero and names `V155__b.sh` as unrecognised

#### Scenario: A repeatable migration fails

- **WHEN** the migration directory holds `V1__init.sql` and `R__views.sql`
- **THEN** the check exits non-zero, names `R__views.sql` as unrecognised and says repeatable (`R__`) migrations are
  not supported

#### Scenario: Baseline and versioned migrations do not clash

- **WHEN** the tree holds `V155__a.sql` and `B155__b.sql`
- **THEN** the check exits zero

#### Scenario: Reproduction of the V153 case

- **WHEN** the tree holds migrations through `V152__login_attempts.sql` plus both
  `V153__oauth_states_binding_and_pkce.sql` and `V153__cap_api_token_expiry.sql`
- **THEN** the check exits non-zero

#### Scenario: Flyway-equal spellings clash

- **WHEN** the tree holds `V153__a.sql` and `V0153__b.sql`
- **THEN** the check exits non-zero

#### Scenario: Clean tree passes

- **WHEN** every versioned migration has a distinct version
- **THEN** the check exits zero

### Requirement: The failure message names the clash and the next free version

On failure the check SHALL print, for each clashing version, every file that has it, and SHALL print the next free
version, defined as one more than the highest leading version component in the tree (`V154` for the V153 case).

#### Scenario: Message content

- **WHEN** the check fails on the V153 reproduction
- **THEN** the output names `V153__oauth_states_binding_and_pkce.sql`, `V153__cap_api_token_expiry.sql` and `V154`

### Requirement: The check can scan a committed tree

The check SHALL accept `--ref <git-ref>` and then read the file list of that commit's migration directory from git
(no checkout), applying the same rules. An unknown ref SHALL fail with a message naming it, never pass.

#### Scenario: Ref with a duplicate

- **WHEN** the check runs with `--ref` naming a commit whose migration directory holds a duplicate version
- **THEN** it exits non-zero with the same message format

#### Scenario: Unknown ref

- **WHEN** the check runs with `--ref` naming a ref that does not exist
- **THEN** it exits non-zero naming the ref

### Requirement: The check is part of the required ci-complete status

The check and its selftest SHALL run as steps of a CI job listed in `ci-complete`'s `needs` that runs on every pull request able to change a migration and on
every push to main, so a pull request whose
merge ref holds a duplicate version cannot report a green `ci-complete`, and a push to main that holds one turns
main's `ci-complete` red.

#### Scenario: Duplicate on a PR merge ref

- **WHEN** a pull request's merge ref (base plus head at the time CI was triggered) holds two migrations with one version
- **THEN** the job that runs the check fails and `ci-complete` fails
