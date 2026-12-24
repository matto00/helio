## Context

`fixtures.sh teardown` runs `exists`, then `delete`, then `exists` for each recorded item, newest first, and repeats
passes while anything still comes away. `exists` must exit 0 and print exactly `present` or `absent`; anything else is an
error and keeps the item. The commands get `CONCERTINO_FIXTURE_KIND`, `CONCERTINO_FIXTURE_ID` and
`CONCERTINO_TICKET_ID`, run in the ticket's worktree (or the main checkout once it is gone), and must not need servers.

Measured on a throwaway cluster migrated with main's V1..V169 (`pg_constraint`, `confrelid = users`): 41 inbound foreign
keys: 11 NO ACTION, 27 CASCADE, 3 SET NULL. The ticket's 24 is out of date. The shared dev database is still at V155.

Production's database is also named `helio`, on Cloud SQL, reached with a role that is not a superuser.

## Goals / Non-Goals

Goals: never a false `absent`; never delete a row the run did not record; never print a connection value.
Non-goals: see the proposal.

## Decisions

**D1. The id names the database: `<database>/<uuid>`.** A lane uses a private database that the run drops at Delivery,
while a sub-agent may have used the shared one, and at teardown nothing says which. The backend's own setting does not
help: the copied `backend/.env` names the shared database, so looking there for a lane row would answer a false
`absent`. So the recorded id says it, for example `helio_hel2254/0b8e...`. A bare uuid is refused with a message that
shows the form. Allowed names: `helio`, and `helio_hel<N>` where `HEL-<N>` is `CONCERTINO_TICKET_ID`. Another lane's
database, a suffixed name and anything else is refused, so a mistyped name is an error and not `absent`.
The server is always the one on localhost:5432. A run that starts its own cluster on another port deletes that cluster
itself and must not record its rows: the id cannot say so, and such a row would be looked up on 5432 and read `absent`.
Rejected: searching every candidate database for a bare uuid; a row in an unusually named database would read as absent.

**D2. The server comes from the backend's setting and is pinned.** `DATABASE_URL` is resolved as the backend resolves
it: the process environment wins (even when empty), else `backend/.env` under the working directory. It is used only to
prove which server the runs use. Accepted: an optional `jdbc:` prefix, `postgresql://`, exactly one host that is
literally `localhost`, `127.0.0.1` or `[::1]`, port absent or 5432, a database name of the form `helio` or
`helio_hel<digits>` with an optional `_suffix`, and any of the query parameters `user`, `password` and `sslmode`, each at
most once. Refused: unset, empty or
unparseable, any other or several hosts, a userinfo part, any other parameter (`host`, `hostaddr`, `service`, `options`,
`socketFactory` and so on), a socket path, percent-encoding anywhere but in the password's value. The parse is one anchored regular expression over the raw string, not
`new URL`, so nothing is normalised first. A
refused or repeated parameter is named only if its name is in a fixed list of known libpq and JDBC names (with `PGHOST`,
`PGPORT` and `PGDBNAME`), else it is called "unknown"; a value is never shown.
Value grammar: `password` is anything but `&` and `#`, percent-decoded with `+` as a space, as the driver does (malformed
encoding is refused with fixed text); `user` and `sslmode` are plain words. Names are case-sensitive; one with no `=` is
refused.
The three accepted parameters can't move the connection: `sslmode` is read and ignored, and the other two are only
credentials. (The first version accepted `user` alone and refused this
machine's real setting; found by task 4.1.)
The connection is then built from fixed values: `PGHOST`/`PGHOSTADDR` as a loopback literal, `PGPORT=5432`,
`PGSSLMODE=disable`, `PGCONNECT_TIMEOUT`, and `PGUSER`/`PGPASSWORD` from the URL's `user` and `password`
parameters, else from `DB_USER`/`DB_PASSWORD` (same resolution, empty counts as none), each on its own. The URL wins
because the backend's driver lets it win. Every inherited `PG*` variable is dropped, and `psql` runs with `-X`.
Nothing about the connection goes on a command line, except the allowlisted database name through `PGDATABASE`, also in
the environment.

**D3. The server must prove it is a local dev server.** A tunnel or `cloud-sql-proxy` also listens on loopback, and its
database is also named `helio`. Every session therefore checks, on the server, before anything else:
- `current_user` is a superuser. Cloud SQL never gives a customer role SUPERUSER, and every documented helio dev setup
  uses one. It also means row-level security cannot hide a row and turn it into a false `absent`;
- `inet_server_addr()` is loopback, so the connection was not forwarded to another address;
- no `cloudsqladmin` database or `cloudsqlsuperuser` role exists.
A dockerised Postgres on a mapped port fails the second check. That is accepted: a refusal, never a wrong answer.
A row check in the same session as the delete repeats these, so there is no gap between the check and the write.

**D4. What `exists` answers.** It connects to the `postgres` database first, runs D3, and looks the name up in
`pg_database` with a bound parameter.
- Lane database not there: `absent`. The server is the pinned one and the name is exactly this ticket's, so its rows are
  gone with it. This is the normal end of a lane.
- `helio` not there: an error. Lanes never drop it.
- Database there: connect, D3 again, count the one row by id. No such table, or any failure: an error.
Before it prints `absent` it also looks the id up under the four kinds in both databases this ticket may name (`helio`
and, if it exists, the lane's own). A hit means the item was recorded under the wrong kind or database, and is an error
that names the kind and the database it was found in, not `absent`. Uuids are random, so a hit is the same row, or a copy
in a lane database cloned from the shared one; both need a person. (Added after the evaluation: without it, a row
recorded as `helio_hel<N>/...` that really is in `helio` passes teardown and stays.)
`absent` is printed only after a query returned zero; no error path prints it. Errors go to stderr, exit status 2 for a
refusal and 1 for a failure, with empty stdout.

**D5. Ids are bound parameters.** `psql` (16 or later, as the dev and CI machines have) reads the id with `\getenv` and
passes it with `\bind`. The delete block cannot take parameters, so its value goes in through
`set_config(..., $1, true)` with `\bind` and is read with `current_setting`. The id is validated as a lowercase uuid
first. Table and column names come from a fixed map in the script or from
the catalog (quoted), always qualified with `public`. No new dependency.

**D6. Deleting a `user`.** One REPEATABLE READ transaction with a lock timeout:
1. Lock the row. Refuse the system user, the owner account, and any email outside the throwaway domains `example.test`
   and `example.com`. The constants come from `e2e/support/userCleanupCore.cjs`. 13,620 of 13,683 users in the dev
   database are in those domains; the rest includes people's accounts.
2. Compute, from the live catalog, every row the delete would reach: rows whose owner column (a non-SET NULL foreign key
   to `users`) is this user, then all CASCADE children, repeated until nothing is added.
3. Refuse, with the table names and counts, if a reached row
   - has an owner column naming another user (another user's panel on this user's dashboard), or
   - has no owner column and hangs, by a foreign key that is not SET NULL, from a row that is not reached (another
     user's pipeline that reads this user's source). One pair is exempt: `pipeline_roots.data_source_id`, because such a
     row belongs to its pipeline; the same row reached from the source side is still refused, by its `pipeline_id`.
   A SET NULL key never refuses: all seven are provenance or link annotations (`submit_*`, `triggered_by_*`,
   `access_credential_id`, `payload_id`), no row goes, and the product does the same.
4. Delete this user's rows from each table with an owner column, in passes, because the order is constrained by NO ACTION
   and RESTRICT keys and by the zero-root trigger; stop when a pass has no error, or fail when a pass makes no progress.
   Only foreign-key, RESTRICT and trigger-raised errors are retried; a serialization failure, lock timeout or
   cancellation ends the attempt. Then delete the user and require exactly one row.
Any refusal rolls everything back. Rows that become reachable after the snapshot make Postgres raise a serialization
error, which is a failure and is retried by concertino's next pass.
The catalog walk needs no upkeep when a migration adds a table, which a hand-written table list would. Two test users
of one run whose rows interlock in one direction (B has a panel on A's dashboard) both go: A is refused until B is gone.
If each owns a row hanging from the other, both are refused for good. That is loud and rare, and it is accepted: the
refusal names the tables, the operator removes one of the rows in the app and runs teardown again.

**D7. Deleting a `dashboard`, `pipeline` or `data-source`.** These exist for rows a run makes under the shared dev
account. The same walk starts at the one row. Every reached row with an owner column must have the root's owner, and
the reached tables must be in the kind's fixed list:
- `dashboard`: `panels`, `user_dashboard_zoom`, `share_tokens`, `dashboard_folder_assignments`;
- `pipeline`: `pipeline_roots`, `pipeline_steps`, `pipeline_runs`, `pipeline_run_assertions`, `pipeline_schedules`,
  `pipeline_auto_run_debounce`, `binary_refs`, `node_payload_history`, `outputs`, `output_snapshot_history`,
  `output_insights`, `resource_folder_assignments`, `alert_rules`, `alert_events` (a rule cannot outlive its output);
- `data-source`: `dataset_rows`, `resource_folder_assignments`.
So a pipeline whose output still feeds a panel, or a source that still feeds a pipeline, is refused until the panel's
dashboard or that pipeline is gone. Concertino deletes newest first and retries, so a run that recorded a dataset source,
a pipeline on it, and a dashboard with a form panel and an output panel ends clean: dashboard, pipeline, source. Other kinds are refused by name with advice: create it under a throwaway user and record that user.

**D8. No `probe`.** No table says which ticket made a row, and guessing by time or name is what the ticket forbids. A row
nobody recorded stays unreported. The reason is recorded in `docs/dev-data-teardown.md` (JSON has no comments).

**D9. Output.** `psql`'s stderr is never passed on, because it names the host and role. Only lines the script's own SQL
raised, marked `dev-data:`, are repeated; everything else becomes fixed text such as "psql could not connect" or "the
query failed". Refusals of a setting name the reason, never the value.

**D10. Tests.** `scripts/dev-data.selftest.mjs` makes a temporary cluster with `initdb` on a free loopback port, applies
the repo's migrations in version order with `psql`, seeds rows, runs the real CLI entry and deletes the cluster. It
never connects to 5432, so it can't reach the shared database. The port is a function argument of `main`, which only the
selftest passes; there is no flag or variable for it. If `initdb` or `psql` is missing it fails; it never skips. It runs
as its own step in CI's `frontend` job (which every PR runs), not in the commit hook. The CI Ubuntu images ship Postgres
under `/usr/lib/postgresql/<n>/bin`.
Beside the selftest, the real `fixtures.sh` from concertino c31bb70, exported to scratch, is run once end to end
against this lane's own database, and the result is kept as evidence.

**D11. Files.** `scripts/dev-data.cjs` (entry), `scripts/dev-data/` (setting parser, psql runner, SQL), the selftest
split the same way if it nears 400 lines. The cluster gets its own socket directory or none, since Debian's default is
not writable on the runner.

## Risks / Trade-offs

- An agent that records a bare uuid gets a teardown error. That is loud, and `release` plus a new record fixes it.
  Preferred over a silent wrong answer.
- A grant on a deleted dashboard (`resource_permissions.resource_id` has no foreign key) stays, as with the existing e2e
  cleanup. Files are not removed here; the V128/V132 delete triggers queue them for a running backend. Documented.
- A lane branched before this merge has no script, and teardown runs in its worktree: it fails loudly. The sync should
  happen when no such lane is open; the driver is told.
- An ssh tunnel to another machine's superuser Postgres that has a `helio` database would pass D3. Helio has no such
  server, and the exact id would still have to exist there.
- Two runs under the shared dev account can't be told apart by owner. Exact ids and D7's table lists bound the effect.
