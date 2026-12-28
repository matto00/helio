# dev-data-teardown Specification

## Purpose
How a delivery run's recorded dev database rows are looked up and deleted one at a time at teardown, and what is refused.

## Requirements

### Requirement: Teardown commands for one recorded dev row
`concertino.config.json` SHALL define `devData.delete` and `devData.exists`, backed by a tracked script that takes the
kind and id only from `CONCERTINO_FIXTURE_KIND` and `CONCERTINO_FIXTURE_ID` and passes the id to Postgres as a bound
parameter. The kinds SHALL be a fixed list, each mapped to a fixed table. An id SHALL have the form `<database>/<uuid>`.

#### Scenario: One row is deleted and its neighbour stays
- **WHEN** `delete` runs for a recorded row that has a similar neighbour
- **THEN** that row and the rows only it owns are gone, the neighbour and its rows are unchanged, and `exists` prints
  `absent`

#### Scenario: Unknown kind or malformed id
- **WHEN** the kind is not in the list, or the id has no database, a database not allowed for this ticket, or no valid
  uuid
- **THEN** the command exits non-zero and prints nothing on stdout

### Requirement: Only the local dev server is a target
The script SHALL refuse unless the backend's database setting names exactly one literal loopback host on the pinned port
with no parameter other than `user`, `password` and `sslmode`, and the server itself reports a superuser session, a loopback server address and no Cloud
SQL marker. It MUST NOT print any part of the connection setting, except the
name of a refused or repeated parameter when that name is in the script's fixed list; any other is "unknown".

#### Scenario: A setting that is not local
- **WHEN** the setting is unset, unparseable, remote, a look-alike, multi-host, a socket path or carries another
  parameter
- **THEN** the command refuses before it connects, and names the reason without the value

#### Scenario: A tunnel on loopback
- **WHEN** the setting is loopback but the session is not a superuser, or the server address is not loopback
- **THEN** the command refuses and changes nothing

### Requirement: exists never answers a false absent
`exists` SHALL print `absent` only after a query on the verified server found no such row, or found that this ticket's
own lane database no longer exists. The server is always the one on localhost:5432; rows in a cluster a run starts itself
SHALL NOT be recorded. Every other outcome that is not `present` SHALL be an error.

#### Scenario: The lane database was dropped
- **WHEN** the id names this ticket's lane database and the server has no database of that name
- **THEN** `exists` prints `absent`

#### Scenario: Recorded under the wrong kind or database
- **WHEN** the named row does not exist, but the id is found under another kind, or in the other database this ticket may
  name
- **THEN** `exists` exits non-zero, prints nothing on stdout, and names the kind and database it was found in

#### Scenario: The server cannot be asked
- **WHEN** the server is unreachable, rejects the login, or has no such table
- **THEN** `exists` exits non-zero and prints nothing on stdout

### Requirement: A delete never cascades onto rows owned by someone else
Before deleting, the script SHALL compute the rows the delete would remove through the live foreign keys, and SHALL refuse,
changing nothing, when any of them belongs to another user, or when a kind other than `user` would reach a table outside its fixed list. It SHALL refuse
the system user, the owner account and users outside the throwaway email domains.

#### Scenario: Another user's row hangs from the target
- **WHEN** the target's delete would cascade onto a row owned by another user
- **THEN** the command refuses, names the table, and the database is unchanged

#### Scenario: A run's linked rows come away in passes
- **WHEN** a run recorded a dataset source, a pipeline on it and a dashboard with a form panel and an output panel of that
  pipeline, and each is deleted newest first with refused ones retried
- **THEN** all of them are deleted

#### Scenario: A person's account
- **WHEN** the recorded user is the system user, the owner account or has an email outside the throwaway domains
- **THEN** the command refuses and changes nothing

### Requirement: A deleted pipeline's saved rows go with it

When `scripts/dev-data.cjs delete` removes a pipeline, directly or with its user, it SHALL delete that pipeline's
`node_snapshots` rows in the same transaction. A refused delete SHALL leave them unchanged.

#### Scenario: The saved rows of a deleted pipeline are removed

- **WHEN** a recorded pipeline, or a recorded user who owns one, is deleted
- **THEN** no `node_snapshots` row with that pipeline id remains
- **AND** the saved rows of every other pipeline are unchanged

### Requirement: A command that can't start psql ends at once
When `psql` can't be started, the script SHALL report it and exit without waiting for the query time limit. The time limit
SHALL still stop a query that runs too long.

#### Scenario: psql is not installed
- **WHEN** a command runs on a machine without `psql`
- **THEN** it exits non-zero within a few seconds

#### Scenario: A query never ends
- **WHEN** psql runs longer than the time limit
- **THEN** it is killed and the command exits non-zero
