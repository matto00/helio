## Context

HEL-547 shipped `ReadOnlySqlGuard` (`backend/src/main/scala/com/helio/domain/connectors/ReadOnlySqlGuard.scala`, 183
lines): an old keyword regex, the mysql executable-comment refusal, then a dialect-aware lex
(`ReadOnlySqlLexer.scala`) and token checks (`checkTokens` → `leadingKeywordCheck` + `intoCheck`). `leadingDenied`
deliberately omits `CALL` (archived design D2, "NOT listed — CALL"). Every query then runs inside
`SqlReadOnlyTxn` (server-enforced read-only transaction). On MySQL/MariaDB a procedure whose body does
`COMMIT; START TRANSACTION READ WRITE; INSERT ...` writes anyway: HEL-547 skeptic proof
`.concertino/runs/HEL-547/evidence/scratch/skeptic-final-7/live-maria-v10.txt` (`CALL p_esc()`, `CALL p_esc2()` and
`{call p_esc()}` EXECUTED; `CALL p_ins()` refused 25006). PostgreSQL refuses transaction control inside a procedure
called within a transaction block, so pg is not affected.

The guard runs at three points: `check` (create/PATCH/infer/test/propose, before connecting), `checkInSession` and
`checkSentText` (after connecting, on the text as written and on `conn.nativeSQL(query)`), via
`SqlConnectorDriver` (lines ~208/217) and `SqlConnectionProbe.test`. Owner ruling 2026-12-05: refuse `CALL`.

## Goals / Non-Goals

**Goals:** refuse `CALL` (and the JDBC call escape) for mysql and unknown dialects at every guard entry point; pin the
probe's `SqlQueryRefusedException` → message mapping; correct the archived false claim; update the role guide.

**Non-Goals:** pg `CALL`; writing stored functions in `SELECT` (MySQL forbids `COMMIT` in stored functions and
triggers, so the read-only transaction already refuses them); migrating existing sources.

## Decisions

**D1. Where the refusal lives: a token check in `checkTokens`, gated by dialect.** Add a `refuseCall: Boolean` computed
once in `run` as `dialect != "postgresql"` and passed to `checkTokens` (so the unknown-dialect pg scanner refuses too,
matching the executable-comment precedent "mysql and unknown"). Not `leadingDenied`: that set is shared by every
dialect and pg must keep `CALL`. Not a raw-text regex: it would refuse `SELECT 'call p()'` and a backtick `` `call` ``
column (spec scenario "CALL as a name stays accepted").

**D2. Shapes refused (on the masked token stream of the single statement, after dropping any leading run of `(`
and `{` tokens, so nested escapes such as `{{call p()}}` are refused before connecting):**
(a) first token the word `CALL`; (b) punct `{` followed by word `CALL` (covered by the run-dropping above);
(c) punct `?`, punct `=`, word `CALL` after the dropped `{` run. `scanAll` must carry the flag through to
`checkTokens`. `{? = call f()}` is refused for consistency only: Connector/J sends it as `SELECT f()` and a function
cannot commit, so the PR must not call it a proven write path. The lexer emits `{`, `?` and `=` as single-char `Punct` tokens (`ReadOnlySqlLexer.scala` default branch, line
~111) — the executor SHALL confirm this with a test, not assume it; if `?=` or `{`-forms lex otherwise, adapt the
matcher and record why. Comments before `CALL` are already removed by masking.

**D3. Message:** reuse `keywordMessage("CALL")` = `Query must be read-only: CALL statements are not permitted` — the
same family as every other leading keyword; no new constant needed beyond what the spec names.

**D4. `{call}` is caught twice, and both are proven.** Before connecting, D2(b)/(c) refuse the raw escape. After
connecting, `checkSentText` also judges `nativeSQL` (Connector/J rewrites `{call p()}` to `CALL p()`). Tests: unit tests
for each D2 shape via `check` and `checkSentText` (with an identity rewrite AND a rewrite that returns `CALL p()` for a
brace-free input), plus the live MariaDB check (D6) driving `{call p_esc()}` through the real driver.

**D5. Probe-mapping test (AC5).** In `SqlConnectorGuardSpec` (or a new small spec if that file would pass ~400 lines),
call `SqlConnectionProbe.test("SELECT 1", "mysql", opener)` where `opener` returns a stub `Connection` (reuse the stub
pattern of `SqlReadOnlyTxnSpec`) whose `SET SESSION TRANSACTION READ ONLY` fails, so `SqlReadOnlyTxn.begin` throws
`SqlQueryRefusedException(ReadOnlyNotEnforcedMessage)`; assert `Left(ReadOnlyNotEnforcedMessage)` and NOT
`ConnectionFailedMessage`. The stub must also satisfy `SqlSessionModeReader` (`SELECT @@SESSION.sql_mode`) and
`nativeSQL`. Mutation: delete the `case SqlQueryRefusedException` arm in `SqlConnectionProbe` → test red with
`SQL connection failed`. Note a `CALL` refusal in the probe returns from the pre-connect `check` and never exercises
this arm, which is why the test uses the txn path.

**D6. Live check on MariaDB.** A lane-private `mariadbd` instance (own `--datadir`, `--socket`, TCP port, under
`/home/matt/Development/helio/.concertino/scratch/HEL-1943/`), the way HEL-547's skeptic ran it (`live2/`,
`skeptic-final-7/`); never the system MariaDB service or its databases. Create `p_esc` (COMMIT; START TRANSACTION
READ WRITE; INSERT) and a table; run `CALL p_esc()`, `{call p_esc()}`, `call p_esc()` through the real
`SqlConnectionProbe.test` and `SqlConnectorDriver` path on main (write lands, row count +1) and on the branch (refused
with the D3 message, row count unchanged). Stop the instance by exact PID and delete its datadir afterwards. Transcript
to `.concertino/runs/HEL-1943/evidence/`.

**D7. Docs and archive correction.** `docs/sql-source-roles.md`: lines 83-85 and the Residual risks entry (131-133) say
`CALL` is refused on mysql/unknown since HEL-1943 (keep the EXECUTE advice as defence in depth; line 110's verified
"error 1370" stays true). Archived `2026-12-01-shared-readonly-sql-guard/design.md`: line 137 Risks entry and the D2
"NOT listed — CALL" / Planner Notes "CALL left accepted" lines get an inline `Corrected (HEL-1943): ...` note stating
the read-only txn does NOT stop a mysql procedure with its own transaction control and that `CALL` is now refused —
annotate, do not rewrite history. Live spec: the delta modifies the two requirements naming `CALL`/compat.

## Risks / Trade-offs

- [Existing mysql sources with a `CALL` query break] → owner-accepted; curated message; PR states the break.
- [A previously accepted read-only `CALL` of a pure reporting procedure is lost] → workaround: query the procedure's
  underlying `SELECT`; accepted by the owner ruling.
- [Other paths to call a procedure on mysql] → `EXECUTE`/`PREPARE` already in `leadingDenied`; stacked statements
  refused; Connector/J has no multi-query. `HANDLER`, `DO` already denied.
- [File growth] → `ReadOnlySqlGuard.scala` ~183 → ~200 lines; test files watched against ~400.

## Migration Plan

No data migration, no API shape change. Rollback = revert.

## Planner Notes

- OWNER-APPROVED back-compat deviation (2026-12-05, HEL-1943 AC1 `refuse-call`): mysql/unknown-dialect `CALL` and the
  JDBC call escape newly rejected. State it in the PR, with the impact on existing mysql CALL sources.
- Self-approved: reuse `keywordMessage("CALL")`; gate by `dialect != postgresql` like the executable-comment check.
- Self-approved: annotate the archived design rather than rewrite it.
