# Measurements

## Selftest

- Red with no implementation: 65 tests, 65 fail (`red-run.txt`).
- Three cases added after the first mutations (ordering, no order, concurrent insert).
- Revised D2, red against the first parser: 95 tests, 35 fail (`red-run-d2.txt`).
- Wrong kind or database (task 3.8a), red first: 109 tests, 13 fail (`red-run-absent.txt`).
- Green: 111 tests, 111 pass, 0 skipped (`green-run.txt`).
- A failing concurrency case used to leave its second psql session open, so the run never exited. The harness now
  kills held sessions when the cluster stops. Checked while a missing import still broke the module: the run ended
  with exit 1 instead of hanging.

## Mutations (task 3.12)

Each was applied with Edit, run, and reverted with Edit; `git diff` against the staged tree was empty afterwards.
m01 to m06 were run again on the revised parser (their counts below are from that run). m07 to m31 were run before the
D2 change, which touched none of the code they mutate.

| #   | Mutation                                  | Red cases                                                    |
| --- | ----------------------------------------- | ------------------------------------------------------------ |
| m01 | setting: any host                         | 10 setting cases (remote, look-alikes, several, user part)   |
| m02 | setting: any port                         | another port                                                 |
| m03 | setting: any parameter                    | 22 cases (unaccepted names, repeats, bad values)             |
| m04 | setting: any database name                | another database, look-alike database                        |
| m05 | setting: user part allowed                | a user part                                                  |
| m06 | empty process env falls back to the file  | empty setting; backend/.env precedence                       |
| m07 | id: any lane database                     | bad kind/id/database                                         |
| m08 | id: any row id                            | bad kind/id/database                                         |
| m09 | kind: inherited property names accepted   | bad kind/id/database                                         |
| m10 | no superuser check                        | not a superuser                                              |
| m11 | no loopback check                         | forwarded port                                               |
| m12 | no cloudsqladmin check                    | cloudsqladmin database                                       |
| m13 | no system user guard                      | system user                                                  |
| m14 | no owner account guard                    | owner account (message only: the domain guard also refuses)  |
| m15 | no domain guard                           | 4 foreign addresses                                          |
| m16 | `<>` instead of `IS DISTINCT FROM`        | panel with no owner                                          |
| m17 | no other-owner check                      | 4 refusal cases and the mutual interlock                     |
| m18 | no other-record check                     | another user's pipeline on this source                       |
| m19 | no table list                             | pipeline feeding a panel; source feeding a pipeline          |
| m20 | no pipeline_roots exemption               | 3 pipeline deletes                                           |
| m21 | ownerless root allowed                    | dashboard with no owner                                      |
| m22 | cascade walk one level deep               | alert rule on output; pipeline feeding a panel               |
| m23 | one delete pass                           | first run survived (65/65); red after the two ordering cases |
| m24 | trigger errors not retried                | 2 user deletes                                               |
| m25 | missing `helio` reads absent              | helio database missing                                       |
| m26 | psql without `-X`                         | PG variables and psqlrc                                      |
| m27 | inherited PG variables kept               | PG variables and psqlrc                                      |
| m28 | psql's messages passed on                 | unreachable / rejected login                                 |
| m29 | READ COMMITTED instead of REPEATABLE READ | panel committed while the delete runs                        |
| m30 | delete session without the server guard   | 4 server cases                                               |
| m31 | no cloudsqlsuperuser check                | cloudsqlsuperuser role                                       |
| m32 | repeated parameter allowed                | user, password, sslmode twice                                |
| m33 | any parameter name shown                  | 5 cases with unlisted names                                  |
| m34 | `DB_USER` wins over the URL               | URL user precedence                                          |
| m35 | `DB_PASSWORD` wins over the URL           | URL password precedence, empty password, 2 broken escapes, NUL |
| m36 | `+` not read as a space                   | 2 encoded-password logins                                    |
| m37 | password not percent-decoded              | 2 logins, 2 broken escapes, NUL                              |
| m38 | raw `#` accepted                          | raw `#` in the password                                      |
| m39 | percent-encoded user / sslmode accepted   | encoded user, encoded sslmode                                |
| m40 | empty `password=` may read `~/.pgpass`    | empty password and pgpass                                    |
| m41 | empty `password=` falls back              | URL password precedence, empty password and pgpass           |
| m42 | lookup skips users                        | 3 user lookup cases                                          |
| m43 | lookup skips dashboards                   | 3 dashboard lookup cases                                     |
| m44 | lookup skips pipelines                    | 3 pipeline lookup cases                                      |
| m45 | lookup skips data sources                 | 3 data-source lookup cases                                   |
| m46 | no lookup at all                          | 13 cases                                                     |
| m47 | no lookup when the lane database is gone  | 4 "in helio, lane there or gone" cases                       |
| m48 | lookup reads only `helio`                 | 9 cases                                                      |
| m49 | lookup reads only the lane database       | 8 cases                                                      |
| m50 | unreadable other database ignored         | another database that cannot be read                         |
| m51 | missing other database not skipped        | 19 cases                                                     |
| m52 | any psql answer taken as a count          | answer other than a count of one row                         |
| m53 | no deleted-row check (`v_new <> 1`)       | a delete the database swallows                               |

m07 was run again after its line changed (red: bad kind/id/database). m52 and m53 were survivors in the evaluation
and now have a case each.

Not mutated, or surviving:

- The server guard in `exists`'s row and lookup sessions alone (the admin session before them runs the same guard).
- `lock_timeout`.
- Survived in the evaluation, both secondary safeguards with no case: `PGHOSTADDR` left unset (`PGHOST` is the same
  loopback literal), and no `FOR UPDATE` on the user row.

## Task 4.1: concertino c31bb70's fixtures.sh against helio_hel2254

`DATABASE_URL` was not in the process environment in either run, so the script read `backend/.env`.

- First run, 2026-12-23, first parser: **refused** (`has a parameter other than user`), 0 removed. D2 was reopened.
- Second run, 2026-12-24, revised D2: **accepted**. 4 rows recorded; `teardown` ended
  `RESULT fixtures=pass created=4 removed=4 absent=0 remaining=0`, and the neighbour dashboard stayed. After
  `dropdb`, `exists` printed `absent` for the kept row, and a teardown with it recorded ended `pass` (`absent=5`).

- Third run, 2026-12-24, with the wrong-kind-or-database lookup (which reads the shared `helio` and writes nothing):
  **accepted**, `removed=4`, `absent` after `dropdb`, both teardowns `pass`.

The database was dropped. The export held a synthetic `.concertino.env` with only the two commands.

## Task 4.2: the current render with the new key

- `concertino validate` from c31bb70 (exported to scratch): `devData.delete` and `devData.exists` accepted, all
  checks pass. Control: the same config without `exists` fails with `devData needs delete and exists together`.
- The installed CLI's checkout (`aba2255`) also passes, but it does not contain c31bb70 and ignores `devData`.
- `setup-worktree.sh` was not run (it would write a `run.start` event for a real ticket). Neither it, the helpers it
  calls, nor `.husky/pre-commit` reads `concertino.config.json`: setup reads the rendered `.concertino.env` and render
  manifest; the only mentions of the config in its helpers are one comment and one error message.
- The commit hooks ran on this change's commits.
