## 1. Red first

- [x] 1.1 Write the selftest harness (throwaway cluster, migrations, seeds) and the cases in 3.x; run it with no
  implementation, commit the raw red output as `red-run.txt` in this change directory

## 2. Implementation

- [x] 2.1 `scripts/dev-data/`: setting parser (D2), id and database rules (D1), psql runner and output rules (D5, D9)
- [x] 2.2 `exists` (D3, D4)
- [x] 2.3 `delete` for `user` (D6)
- [x] 2.4 `delete` for `dashboard`, `pipeline`, `data-source` (D7)
- [x] 2.5 `devData` in `concertino.config.json`: `delete`, `exists`, `timeoutSec` 120, no `probe` (D8)
- [x] 2.6 `package.json` script and a step in the CI `frontend` job (D10)
- [x] 2.7 `docs/dev-data-teardown.md` and one or two lines in `CLAUDE.md`. The doc covers: the id form, the
  localhost:5432 rule, the kinds, throwaway users, the mutual interlock and its way out, what is left behind, why there
  is no `probe`

## 3. Tests (all in the selftest unless said otherwise)

- [x] 3.1 For each kind: the recorded row goes, an identical neighbour and its children stay, `exists` flips
- [x] 3.2 A user with rows in every owned table, a multi-root pipeline and a connector with a credential is deleted whole
- [x] 3.3 Cascade refusals: another user's panel, another user's pipeline on this user's source, a pipeline whose
  output feeds a panel, a source that feeds a pipeline; each leaves the database byte-identical (row counts and content hashes of every table)
- [x] 3.4 Linked rows in passes, newest first, as `fixtures-ledger.cjs` does it: (a) one account's dataset source, pipeline,
  and dashboard with a form panel that submitted a row plus an output panel, all go; (b) two users interlocked one way go
  in both recording orders; (c) a mutual interlock is refused for both, and nothing changes; (d) a pipeline with an alert
  rule and event goes
- [x] 3.5 Protected users: system user, owner account, a non-throwaway domain
- [x] 3.6 Setting refusals, one case each: unset, empty, unparseable, remote host, look-alike hosts
  (`localhost.example.com`, `127.0.0.1.example.com`, `127.1`, `0.0.0.0`), several hosts, `host=`/`hostaddr=`/`service=`
  parameters, socket path, userinfo, a repeated parameter, other port, other database name, percent-encoding outside
  the password's value, malformed encoding in it, a parameter without `=`; `psql` is never started. Accepted: `user`,
  `password` and `sslmode` together in more than one order, for both verbs, with a percent-encoded password that logs in
  on a password-checking cluster. Precedence: a URL parameter wins over `DB_USER`/`DB_PASSWORD`, each on its own
- [x] 3.7 Server refusals: a non-superuser role; a `cloudsqladmin` database; a non-loopback `inet_server_addr()`
- [x] 3.8 `exists`: lane database missing is `absent`; `helio` missing, a missing table, an unreachable server and a
  wrong password are errors with empty stdout
- [x] 3.8a `exists`: wrong kind, a lane-named id whose row is in `helio` (lane database present, and dropped), and a
  `helio`-named id whose row is in the lane database are errors; with a mutation for each lookup
- [x] 3.9 Bad kind, bare uuid, malformed id, another ticket's database, an injection string: errors, never `absent`
- [x] 3.10 Inherited `PGHOST`, `PGSERVICE`, `PGOPTIONS` and `~/.psqlrc` have no effect
- [x] 3.11 No output of any case contains the setting, the role or the password (sentinel values), nor any value of a
  refused, repeated or accepted parameter; a listed name is shown, an unlisted sentinel name reads "unknown"
- [x] 3.12 Mutations: remove each guard in turn and record which case goes red (the name list and the
  precedence included), in `measurements.md`

## 4. Proof outside the selftest

- [x] 4.1 concertino c31bb70's `fixtures.sh` run end to end against `helio_hel2254`: record, teardown, `RESULT
  fixtures=pass`; then drop the database and show a recorded lane row reads `absent`. Run it with the
  setting this lane really has (the script loads `backend/.env` in-process), and report only accepted or refused
- [x] 4.2 The current render still works with the new key: `concertino validate`, `setup-worktree.sh`, hooks
- [ ] 4.3 CI log shows the selftest step ran
