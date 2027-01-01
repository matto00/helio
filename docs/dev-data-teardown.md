# Dev data teardown

A delivery run records the dev database rows it creates, and concertino removes them at teardown through
`devData.delete` and `devData.exists` in `concertino.config.json`. Both run `scripts/dev-data.cjs`.

## Recording a row

```bash
scripts/concertino/fixtures.sh record HEL-26 created user helio_hel26/0b8e1c2a-1111-4222-8333-444455556666
```

The id is `<database>/<uuid>`, because a run may write to its own lane database and to the shared one, and at
teardown nothing else says which. The database is `helio`, or `helio_hel<N>` for ticket `HEL-<N>`. A bare uuid,
another ticket's database or any other name is an error. A wrongly recorded item is dropped with
`fixtures.sh release` and recorded again.

**A wrong kind or database is an error, not `absent`.** Before `exists` answers `absent` it looks the id up under all
four kinds in `helio` and in the lane database. A hit fails with `found as: <kind> in <database>`: `release` the item
and record it as that. A lane database cloned from `helio` holds the same ids, so a row deleted from one and still in
the other ends the same way and needs a person.

**An id always means the Postgres server on localhost:5432.** If you start a cluster of your own on another port,
do not record its rows: they would be looked up on 5432 and read as `absent`. Delete that cluster yourself.

## Kinds

| Kind          | What goes with the row                                                                                                                                                                         |
| ------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `user`        | everything the user owns                                                                                                                                                                       |
| `dashboard`   | its panels, zoom levels, share tokens and folder assignment                                                                                                                                    |
| `pipeline`    | its roots, steps, runs, schedule, outputs and their history and insights, alert rules, alert events and their inbox entries                                                                    |
| `data-source` | its dataset rows, stored rows (webhook deliveries or an incremental SQL source's pulled rows), row state, remembered delivery ids, ingest token and signing-secret link, and folder assignment |

A signed webhook source's secret is a `connector_credentials` row named `webhook:<sourceId>` (HEL-2271), which the source's
row points at and not the other way round. A `data-source` delete here leaves that encrypted row behind until its user is
deleted; delete the source through the app (or delete its user) to remove it at once.

A deleted pipeline's saved rows (`node_snapshots`) go with it too, whether the pipeline or its user is recorded. That
table has no foreign key, so the delete names it. The delete reads the database as it was when it began: rows that a
run commits while the delete waits for the pipeline stay behind. Stop the backend that runs the pipeline first.

Any other row: create it under a throwaway user and record that user.

A `user` must have an address at `example.test` or `example.com`. The system user and the owner account are always
refused. `dashboard`, `pipeline` and `data-source` are for rows made under the shared dev account.

## When a delete is refused

A delete never removes rows that someone else owns. It is refused, changing nothing, when it would reach a row of
another owner (their panel on this dashboard), a row belonging to another record (their pipeline reading this
source), or, for the three non-user kinds, a table outside the list above (a pipeline whose output still feeds a
panel, a source that still feeds a pipeline). The message names the tables and counts.

Teardown goes newest first and repeats while anything still comes away, so linked rows that the run recorded clear
each other.

Two recorded users who each own a row hanging from the other (A has a panel on B's dashboard and B has one on A's)
are refused for good. Remove one of those rows in the app and run `fixtures.sh teardown <TICKET>` again.

Two things a delete does change beyond the rows it removes:

- A link that is cleared rather than cascaded (`SET NULL`) is cleared in rows that stay, for example the submitting
  user or panel on a row in another person's dataset, or who triggered a pipeline run.
- A dataset's rows go with the dataset, including rows other users submitted into it.

## Which database it will touch

The server comes from the backend's `DATABASE_URL` (the process environment, else `backend/.env`), which must be
`postgresql://` (optionally `jdbc:`) with one literal host (`localhost`, `127.0.0.1` or `[::1]`), port absent or
5432, a `helio` or `helio_hel<N>[_suffix]` database and no parameter but `user`, `password` and `sslmode`, each at
most once. A `user` or `password` in the URL wins over `DB_USER` / `DB_PASSWORD`, each on its own; `sslmode` is read
and ignored. A password is percent-decoded as the backend's driver does (`+` is a space, a `#` must be written `%23`).
The server must then show a superuser session, a loopback server address and no Cloud SQL marker. A Postgres in Docker
on a mapped port is refused by the address check.

No message carries any part of the setting's value. The one thing shown is the name of a refused or repeated parameter,
and only when it is a known libpq or JDBC name; any other reads `unknown`.

`exists` prints `present` or `absent` and nothing else. `absent` means queries on that server found no such row (or
this ticket's lane database no longer exists) and found the id under no other kind or database. Everything else is an
error, including another database that is there and cannot be read.

## What is left behind

- A share grant on a deleted dashboard or pipeline (`resource_permissions.resource_id` has no foreign key).
- Stored files: the delete triggers queue them, and a running backend removes them. A dropped lane database takes
  its queue with it.
- Audit events, which are append-only.
- Anything nobody recorded.

There is **no `probe`**: no table says which ticket made a row, and guessing by time or name could list a person's
rows. An unrecorded row stays unreported.

## Testing

`npm run selftest:dev-data` creates a throwaway cluster on a free port, applies the migrations and runs the real
commands against it. It needs `initdb` and `psql` 16 or later, and a non-loopback IPv4 address (for the tunnel
case). It never connects to 5432. CI runs it in the `hygiene` job.
