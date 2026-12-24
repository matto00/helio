# HEL-2254: Set concertino's devData commands so run teardown can remove dev database rows

## Description

Concertino #170 (CON-157, c31bb70) makes each delivery run record the dev database rows it creates and delete them at
teardown. Helio's concertino.config.json has no devData block, so after the next concertino sync, teardown fails for any
run that recorded a created row, and cleanup.sh --phase4 then keeps that run's worktree. Do this before the next
concertino sync into helio. The sync also carries #186 (CON-234).

## Acceptance criteria

- concertino.config.json has devData with `delete` and `exists` (required together), backed by a tracked script. The
  contract is in concertino's docs/config-reference.md, section devData.
- The script takes the kind and id only from CONCERTINO_FIXTURE_KIND and CONCERTINO_FIXTURE_ID, passes the id as a query
  parameter, and deletes one exact row. No name patterns.
- It refuses any database that is not a local dev one, and never prints a connection string or reads an env file to show
  a value.
- It covers the kinds runs really create, starting with users. CON-157 measured 24 inbound foreign keys on users, 11 of
  them NO ACTION: check that against the current schema. A delete must not cascade onto rows another run or a person owns.
- `probe` is either set, listing only rows the ticket created, or left out with the reason recorded.
- Tests prove one row is deleted, a neighbour is kept, and a refused target is refused.

## Out of scope

Rows left by past runs. origin_kind: followup, origin_ticket: CON-157.
