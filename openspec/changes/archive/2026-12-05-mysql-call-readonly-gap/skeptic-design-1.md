## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6240a6653fe36b89fd2c6c1997906a909c322ebd. The change dir is untracked, and the planning artifacts are the only diff.
Owner ruling AC1 = `refuse-call` was treated as settled.

### What I verified (with evidence)

- **Guard structure (design Context, D1).** `ReadOnlySqlGuard.scala` is 183 lines. `run` (102-107) calls the old regex, then
  `executableCommentCheck` (`dialect != PostgreSql`, line 115), then `scanAll` and `checkTokens` (133-142), then
  `leadingKeywordCheck` and `intoCheck`. `leadingDenied` (41-48) has no `CALL` and is shared by every dialect, so a
  dialect-gated token check is the right place for the new rule. One small gap: `scanAll` does not receive `dialect` today,
  so the flag has to be passed through it as well. This is a trivial detail.
- **Lexer token kinds (D2).** `ReadOnlySqlLexer.scala:111` is the default branch. It emits every other character as a
  one-character `Punct`, so `{`, `?` and `=` are separate Punct tokens in both the pg and the mysql scanner. `?` and `=`
  come out as separate tokens whatever the spacing, so matcher (c) handles `{?=call` as well as `{? = call`. Comments are
  dropped (96-97), so `/* x */ CALL` reaches the matcher as `CALL`.
- **Entry points.** I confirmed every place that calls `check` before connecting:
  - `SourceConfigValidation.scala:30` (create and PATCH)
  - `SourceInferTestOps.scala:14` and `:58` (infer and test)
  - `PipelineProposalAnalyze.scala:271` and `ProposalStructureOps.scala:80` (propose)
  - `SqlConnectorDriver.scala:208` (`runGuarded`, which serves preview, refresh, infer, fetch and runs)
  - `SqlConnectionProbe.scala:21`

  After connecting, `SqlConnectorDriver.scala:215-217` and `SqlConnectionProbe.scala:43` run `SqlDriverSendCheck.check`,
  which calls `checkSentText(..., conn.nativeSQL)` (`SqlDriverSendCheck.scala:22`). Execution goes through
  `SqlRowReader.scala:54` `conn.prepareStatement(config.query)`. That call does the same escape processing, so the text
  `nativeSQL` returns is the text the server receives.
- **Live CALL proof.** `/home/matt/Development/helio/.concertino/runs/HEL-547/evidence/scratch/skeptic-final-7/live-maria-v10.txt`
  shows the following on MariaDB 10.11.6 with production `begin` (`@@transaction_read_only = 1`):
  - `CALL p_esc()`, `CALL p_esc2()` and `{call p_esc()}` EXECUTED, and the writes landed (t = 99,99; m = 98).
  - `CALL p_ins()` was refused with DB-READONLY-VIOLATION.
  - `SELECT f_ins()` and `SELECT f_myisam()` were refused.

  This supports the bug, the claim that Connector/J sends `{call}` as a CALL, and the non-goal "functions in SELECT already
  refused".
- **Other routes to a procedure on mysql (the brief's question).**
  - `PREPARE` and `EXECUTE` (this includes MariaDB `EXECUTE IMMEDIATE`), `DO`, `HANDLER`, `SET` (this includes MariaDB
    `SET STATEMENT ... FOR CALL`), `BEGIN` and `DECLARE` are all in `leadingDenied`.
  - MariaDB anonymous compound statements (`IF ... THEN CALL p(); END IF`, `lbl: BEGIN NOT ATOMIC ...`) need `;` inside the
    body, so the stacked check refuses them (`checkTokens` 134-137).
  - Connector/J never sets allowMultiQueries (`SqlDriverSendCheck` doc comment).
  - MySQL forbids a commit inside a stored function and inside any procedure a function calls (error 1422).
  - The server accepts `CALL` only at the start of a statement.
  - The post-connect check re-lexes the driver's actual rewrite, so any escape form that becomes a leading `CALL` is caught
    there even when the text as written looks different.

  I found no route the plan misses. Two residuals I could not settle by reading code are listed under Non-blocking notes.
- **D5 can reach the `SqlQueryRefusedException` arm.** The path is
  `SqlConnectionProbe.test` → `check("SELECT 1")` passes → `openConnection()` → `probe` → `SqlSessionModeReader.read`. A
  stub whose `executeQuery("SELECT @@SESSION.sql_mode")` throws makes `readMysqlWith` return `Unreadable`. The lenient
  all-mode check then accepts `SELECT 1`, provided `nativeSQL` returns its argument.

  Next comes `SqlReadOnlyTxn.begin` → `enforceMysql`. A `SET SESSION TRANSACTION READ ONLY` that throws reaches `Failure`,
  which throws `SqlQueryRefusedException(ReadOnlyNotEnforcedMessage)` (`SqlReadOnlyTxn.scala` ~98-100). That throw is
  inside the `Try` at `SqlConnectionProbe.scala:22`, so it is mapped by the arm at :33. If the arm is deleted, it falls to
  `case e => ConnectionFailedMessage` (:36-38). The mutation is real.

  The design is right to require `nativeSQL`: the existing `FakeMysql` in `SqlReadOnlyTxnSpec.scala` (lines 67-77) has no
  `nativeSQL` case. Its `def0` would return null, `wireText(null)` would throw NPE, and the test would land on
  `ConnectionFailedMessage` for the wrong reason. `FakeMysql` is `private` to that spec, so it has to be copied or moved.
  `SqlConnectorGuardSpec.scala` is 349 lines, so the design's "or a new small spec" is the likely outcome.
- **Existing test that flips.** `ReadOnlySqlGuardSpec.scala:85-86`, "[mysql] keeps CHECK TABLE, CHECKSUM TABLE and CALL
  accepted", matches task 1.3.
- **Spec delta is verbatim apart from the intended change.** I diffed live `openspec/specs/read-only-sql-guard/spec.md`
  lines 33-79 and 93-103 against the delta. Results:
  - In requirement 1, the only removed text is the sentence "`CALL` SHALL NOT be rejected by this rule." It is replaced by
    the new mysql/unknown paragraph, which keeps that sentence as a pg-only rule. Every other sentence and all six existing
    scenarios are byte-identical. Three scenarios are appended.
  - In requirement 2, only the "except" clause gains the CALL refusal. The rest is identical, and the trailing blank line
    differs.
  - No other live spec mentions `CALL` (`grep -rnw CALL openspec/specs docs`).
- **Docs and archive line numbers (D7).** All the cited lines match:
  - `docs/sql-source-roles.md`: 83-85 (EXECUTE bullet), 110 ("error 1370") and 131-133 (Residual risks).
  - The archived design: 109-110 (D2 "NOT listed — CALL"), 137 (the false Risks claim) and 147 (Planner Notes).
- **AC coverage.**
  - AC1 is the owner ruling.
  - AC2 is covered by tasks 1.x (red first), 3.1 and 3.2 (mutations), 3.3 and D6 (live MariaDB check), and Planner Notes
    (PR disclosure).
  - AC3 is not applicable, though the role guide is updated anyway (2.3).
  - AC4 is covered by 2.4 and 2.5 and the spec delta.
  - AC5 is covered by D5, 1.6 and 3.2.

  No scope drift. No API, schema or frontend change is needed, and I confirmed that no frontend, prompt or MCP text tells
  users that SQL `CALL` is allowed.
- **Placeholders and contradictions.** None found. The design's "executor SHALL confirm with a test" for the lexer claim
  is a defined acceptance signal (task 1.4), not a deferral.

### Verdict: CONFIRM

### Non-blocking notes
1. **Nested escape.** I recall, but did not verify, that Connector/J's EscapeProcessor first rewrites the inner part of a
   nested escape such as `{{call p()}}`. If so, the driver sends `CALL p()`. D2(b) needs `{` directly before `CALL`, so the
   pre-connect `check` would accept this shape and the source could be saved; only the post-connect `checkSentText`
   would refuse it.

   That is still safe, because no run executes it. But the spec says the escape is refused "on the text as written
   (before connecting)". Either:
   - drop any run of leading `{`/`(` tokens before matching; or
   - add `{{call p_esc()}}` to the D6 live check and state in the spec that the nested form is caught after connecting.
2. **MariaDB `sql_mode=ORACLE`.** It is in `lexingNeutralFlags` (`SqlSessionMode.scala`), so such sessions are accepted.
   As far as I know, a bare procedure name without `CALL` is allowed only inside a stored-routine or anonymous-block body,
   and those need `BEGIN`/`DECLARE` (both denied) plus `;`. If the D6 instance makes it cheap, add one line under
   `SET SESSION sql_mode='ORACLE'` driving `p_esc` and `p_esc()` through the guard path. That would turn this assumption
   into evidence.
3. **One more archive line.** The archived design also says "like CALL" on line 103 (CHECK/CHECKSUM accepted "like
   CALL"). Annotate it with the other three lines for consistency.
4. **Two doc comments.** `SqlReadOnlyTxn.scala`'s doc comment ("Not stopped by it ... COPY ... INTO OUTFILE") could also
   name mysql `CALL` of a procedure with its own transaction control, now refused lexically. The `ReadOnlySqlGuard` object
   doc should mention the CALL refusal next to the executable-comment one (task 2.1 already says "update the object's doc
   comment").
5. **`{? = call f()}` rewrite.** Connector/J rewrites it to `SELECT f()`, not `CALL`, and a function cannot commit, so it
   is not a write route on its own. Refusing it is harmless and consistent with the spec. Do not describe it in the PR as
   a proven write path.
