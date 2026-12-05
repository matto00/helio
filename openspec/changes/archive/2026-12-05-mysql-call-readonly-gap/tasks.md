## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file or scripts/concertino/.concertino.env; no env-dumping commands.
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls; no compound python in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop helio servers with stop-servers.sh.
- [C4] nice -n 19; sbt -J-Xmx3g; jest 3 workers; Playwright 2 workers total.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it; no background run past the timeout.
- [C12] Red first: write the new tests, run them on unchanged main code, COMMIT the red output as .txt before any
  implementation edit; each new guard rule and the probe arm must be failable by a named mutation.
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-1943/ (TMPDIR for git hooks:
  /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1943).
- [C14] Lane DB helio_hel1943 (jdbc:postgresql://localhost:5432/helio_hel1943); export DATABASE_URL in the same
  command as start-servers.sh, any DB-touching test and any commit-hook run.
- [C15] MariaDB live checks only on a lane-private mariadbd (own datadir/socket/port under the scratch dir); never the
  system MariaDB service or its databases; stop it by exact PID and delete its datadir when done.
- [C16] Any file this PR creates or grows past ~400 lines is split in this PR.

## 1. Red evidence (before implementation, per C12)

- [x] 1.1 Guard tests: mysql + unknown dialect refuse `CALL p()`, `call p(1)`, `/* x */ CALL p()`, `( CALL p() )`,
  `{call p()}`, `{ CALL p() }`, `{{call p()}}`, `{? = call f()}`, `{?=call f()}` via `check` and `checkSentText`,
  with the D3 message
- [x] 1.2 Guard tests: mysql accepts `` SELECT `call` FROM t `` and `SELECT 'call p()' AS s`; pg still accepts `CALL p()`
- [x] 1.3 Flip `ReadOnlySqlGuardSpec` "keeps CHECK TABLE, CHECKSUM TABLE and CALL accepted" (CALL moves to refused)
- [x] 1.4 Lexer test proving `{`, `?`, `=` lex as Punct tokens (design D2)
- [x] 1.5 Probe test: `SqlConnectionProbe.test("CALL p()", "mysql", ...)` returns the CALL message and never opens a
  connection
- [x] 1.6 Probe-mapping test (design D5): `SqlQueryRefusedException` from `SqlReadOnlyTxn.begin` → `Left(ReadOnlyNotEnforcedMessage)`
- [x] 1.7 Run the touched spec files in full on unchanged code; commit the red output as .txt under the change dir's
  `evidence/` (1.6 passes on main; its red is the mutation in 3.2)

### Backend

- [x] 2.1 `ReadOnlySqlGuard`: `refuseCall` flag from dialect into `checkTokens`; refuse the three D2 shapes with
  `keywordMessage("CALL")`; update the object's doc comment
- [x] 2.2 Run the touched spec files green

### Docs

- [x] 2.3 `docs/sql-source-roles.md`: lines ~83-85 and the Residual risks `CALL` entry say CALL is refused on
  mysql/unknown (HEL-1943); keep EXECUTE as defence in depth
- [x] 2.4 Archived `openspec/changes/archive/2026-12-01-shared-readonly-sql-guard/design.md`: annotate the Risks line
  (~137), the "like CALL" line (~103), the D2 "NOT listed — CALL" lines (~109-110) and the Planner Notes CALL line
  (~147) with `Corrected (HEL-1943)`
- [x] 2.6 `SqlReadOnlyTxn.scala` doc comment: name mysql `CALL` of a procedure with its own transaction control as not
  stopped by the txn and refused lexically (HEL-1943)
- [x] 2.5 Grep `openspec/specs/` for any other claim that the read-only txn stops CALL writes; fix if found

### Tests

- [x] 3.1 Mutations (each run, red output saved): drop D2(a); drop D2(b); drop D2(c); make `refuseCall` always false;
  make `refuseCall` always true (pg CALL test must go red)
- [x] 3.2 Mutation: delete the `case SqlQueryRefusedException` arm in `SqlConnectionProbe` → 1.6 red with
  `SQL connection failed`
- [x] 3.3 Live MariaDB check (design D6): `CALL p_esc()`, `call p_esc()`, `{call p_esc()}` write on main, refused on
  the branch with row count unchanged; also `{{call p_esc()}}` and, under `SET SESSION sql_mode='ORACLE'`, bare
  `p_esc` / `p_esc()`; transcript to `/home/matt/Development/helio/.concertino/runs/HEL-1943/evidence/`
- [x] 3.4 Backend shards covering `com.helio.domain.connectors` and the source services/routes that validate SQL
  config; record results
- [x] 3.5 Write `files-modified.md` in the change dir
