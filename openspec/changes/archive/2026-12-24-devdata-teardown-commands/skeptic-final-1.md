## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `4e1150840d291a7c505cd0efdf6e561941726bbf` against base `3bb55c6700161bbf4714f38dbf31b568900c1cbf`
(resolved live). Everything below was run by me, in throwaway clusters; the shared `helio` was only read.

### What I verified (with evidence)

**Gates.** `npm run selftest:dev-data`: exit 0, 111 tests, 111 pass, 0 skipped, 0 cancelled, 102 s. `lint`,
`format:check`, `check:precommit-ci-parity`, `check:repo-integrity`, `check:openspec`,
`check:test-temp-dir-hygiene`: all exit 0. Jest, sbt and UI not run: no file under `frontend/` or `backend/` changed.

**Acceptance criteria**

| Criterion | Evidence |
| --- | --- |
| `devData.delete` and `exists`, tracked script | `concertino.config.json` devData block; `scripts/dev-data.cjs` |
| Kind and id only from the environment, id bound, one exact row | `main()` in `dev-data.cjs`; `\getenv` + `\bind` in `sql.cjs`; `v_new <> 1` fails |
| Refuses a non-local database, prints no setting | `target.cjs` SETTING, `SERVER_GUARD`; probes below |
| Kinds, current foreign keys, no cascade onto others | live-catalog walk in `sql.cjs`; the selftest finds at least 38 non-SET NULL owner columns; fuzz below |
| `probe` left out with the reason | `docs/dev-data-teardown.md`, "There is no probe" |
| Tests: deleted, neighbour kept, refused | `cases-delete.mjs`, `cases-refusals.mjs` |

**Deleting someone else's row.** I wrote a fuzz: two users, each with a row in every owned table plus full dashboard,
pipeline and source graphs, then 1 to 3 random foreign keys repointed at random rows, then a delete of a random kind.
A checker separate from the script compared full table dumps before and after: every lost row with an owner column
must name the root's owner, every other lost row must hang only from lost rows, and a refusal must change nothing.
500 rounds, 995 repointed keys: 423 deletes, 77 refusals or failures, **0 violations**. Control: the same fuzz with the
ownership refusal turned off (in memory) reported 11 violations in 60 rounds, so the checker can fail.

**False `absent`.** A row whose delete is uncommitted in another session reads `present`. Ticket ids that are
malformed (`HEL-0999`, `hel-999`, a trailing newline, a leading space, empty) are refused with empty stdout for a
lane item. Only a psql exit 0 with exactly `0`, followed by the lookup over all kinds and databases, reaches `absent`.
With this machine's real setting, read-only: a random id is `absent` for all four kinds; the system user is `present`.
The remaining cases are a mistyped uuid and a private cluster on another port; the second is documented.

**Connection values.** A wrapper that logged psql's arguments over 6 calls saw one argument list,
`-X -w -q -A -t -v ON_ERROR_STOP=1 -v VERBOSITY=terse`: no role, password, URL or id. Ten hostile settings with marker
fragments (raw `&` in the password, user part, zone id, broken escape, NUL, other database): no marker echoed.

**Would the tests really fail in CI?** Yes.
- Without `initdb`: exit 1, 111 cancelled, 0 skipped, with the reason shown.
- With the other-owner check removed (in memory): exit 1, 5 individual tests red in the expected cases, and the run ended by itself.
- The step is unconditional in the `frontend` job, which has a 20-minute limit; every CLI call has a 90 s kill. The
  job's own comment puts it near 11.5 minutes, so about 2 to 4 more fit. The Ubuntu 24.04 path and version (16) are
  handled in `postgresBinDir`. I could not run it on a real runner: task 4.3 (read the CI log after the push) stays required.

**Docs.** The command, id form, kinds, what to do for other rows, the wrong-record recovery and the port limit are all
there and match the code. An agent can record a row correctly from them.

**Contract.** `fixtures-ledger.cjs` at c31bb70 always sets `CONCERTINO_TICKET_ID` and accepts only exactly
`present`/`absent`. The saved run of the real `fixtures.sh` agrees with that.

### Verdict: CONFIRM

### Non-blocking notes

- MINOR: the doc could say that a mistyped uuid reads `absent`, so the id should be copied from the API response.
- MINOR: `scripts/concertino/fixtures.sh` does not exist in a lane until the next concertino sync, while `CLAUDE.md`
  already tells agents to record rows. Harmless if the sync follows soon.
- MINOR: a foreign-key failure on the final delete reads only "the query failed". It is loud and changes nothing, but
  naming the table would help the operator. I only reached it with corrupt cross-pipeline step links.
- `measurements.md` and `docs` are accurate where I checked them.
