## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `da657144d99afa6d089183d7f02d9847f9e8ab5f`. Base resolved live with `resolve-review-base.sh`:
`6240a6653fe36b89fd2c6c1997906a909c322ebd` (origin/main). Branch commits: `2546e3c2f` (red tests), `f1c8bfd67`
(implementation + docs), `da657144d` (evidence, tasks). Spawn-cwd guard: `READY`. My run output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1943/skeptic-final/`.

### What I verified (with evidence)

- **Red first, and genuinely red on main.** `git show --stat 2546e3c2f` touches only tests and change artifacts.
  `git diff 2546e3c2f HEAD` touches no test file, so the tests did not change after the red commit. I put main's
  `ReadOnlySqlGuard.scala` (`git show 6240a6653:...`) into the worktree, ran
  `sbt -J-Xmx3g "testOnly ...ReadOnlySqlGuardCallSpec ...ReadOnlySqlGuardSpec"` and got
  `Tests: succeeded 208, failed 53`. All 53 failures are the CALL cases: 48 shape cases (mysql and oracle, `check` and
  `checkSentText`), the flipped GuardSpec case, 2 checkSentText cases and the 2 probe-CALL cases. Then I restored the
  file, and `sha256sum -c` was OK (`red-main.out`).
- **Mutations I ran myself.** Both were applied in one run and then restored exactly (`sha256sum -c` OK; worktree
  status afterwards showed only the evaluator's untracked `evaluation-1.md`). Diff: `mut-skeptic.diff`.
  - Probe arm: I deleted `case SqlQueryRefusedException(msg) => ...` in `SqlConnectionProbe.scala`. The test
    `[mysql] return the specific read-only-not-enforced message ...` went red:
    `Left("SQL connection failed") was not equal to Left("Query could not be run: the database session could not be placed in a read-only transaction")`.
    AC5 holds.
  - New guard mutation, not in the executor's set: in `callCheck`, I dropped `(` from the leading-run strip. Four
    tests went red (`( CALL p() )` for mysql and oracle, through `check` and `checkSentText`).
  - Total for the run: `succeeded 256, failed 5`, each failure attributable to one of the two mutations.
  - The executor's M-a..M-f (`evidence/mutations.txt`) are consistent with this. The evaluator independently
    reproduced M-b, M-c, M-e and M-f with the same counts.
- **The `{call}` forms are caught on the driver path.** I read the harness
  `.concertino/scratch/HEL-1943/maria/Live1943.java`. It calls the real `ReadOnlySqlGuard.check`, opens a real
  mysql-connector-j 8.3.0 connection, then runs `SqlSessionModeReader.read`, `SqlDriverSendCheck.check`,
  `SqlReadOnlyTxn.begin`, `prepareStatement(q).execute()` and `end`. That is the same order as
  `SqlConnectorDriver.runGuarded` / `queryRows` (lines ~203-220). It also calls the real `SqlConnectionProbe.test`.
  - Main transcript: `CALL`, `call`, `{call}`, `{ CALL }`, `/* x */ CALL` and ORACLE-mode `CALL`/`{call}` each
    wrote one row (0 to 7). `nativeSQL` rewrites `{call p_esc()}` to `CALL p_esc()`.
  - Branch transcript: every one of them is refused before connecting, with the CALL message, and the row count
    stays 0. `SELECT 1` and a backtick `call` column still execute.
  - The transcripts are internally consistent and match the harness, so I did not re-run a mariadbd.
- **No other route to a procedure past the guard.** Every place that runs a user query goes through the guard:
  `grep` shows `SourceConfigValidation`, `SourceInferTestOps` (x2), `ProposalStructureOps`,
  `PipelineProposalAnalyze`, `SqlConnectorDriver.runGuarded` (both pooled and unpooled reads) and
  `SqlConnectionProbe`. The only user-SQL `DriverManager` open is `SqlConnectorDriver.connect`. Other candidate forms:
  - `EXECUTE`, `PREPARE`, `DO`, `HANDLER`, `SET` (which covers MariaDB `SET STATEMENT ... FOR CALL`), `BEGIN` (which
    covers `BEGIN NOT ATOMIC`) and `DECLARE` are all in `leadingDenied`.
  - MariaDB top-level `IF`/`CASE`/`LOOP`/`WHILE`/`FOR` blocks need a `;` inside their body, so the stacked-statement
    check refuses them. This is reasoned from the grammar, not tested live.
  - ORACLE-mode bare `p_esc` / `p_esc()` is a syntax error at top level (live transcript).
  - A stored function cannot `COMMIT` (MySQL error 1422), so `SELECT f()` stays covered by the read-only transaction.
  - `dialect` is restricted to supported values by `validateConfigShape`. `refuseCall = dialect != "postgresql"`
    fails closed for anything else.
- **Spec delta.** I diffed live `openspec/specs/read-only-sql-guard/spec.md` lines 33-79 against the delta's MODIFIED
  requirement of the same name.
  - The only text change replaces line 49's "`CALL` SHALL NOT be rejected by this rule" with the mysql/unknown
    refusal, while pg keeps CALL.
  - Three scenarios are added and none is dropped. The second MODIFIED requirement adds only the CALL exception.
  - `openspec validate mysql-call-readonly-gap` (non-strict) prints "is valid", and `--deltas-only` parses 2
    MODIFIED deltas, so archiving will update line 49.
- **Docs and archive annotations.**
  - `docs/sql-source-roles.md` lines 83-85 and 131-135 now say CALL is refused on mysql since HEL-1943, keep
    EXECUTE as defence in depth, and disclose the break for existing sources.
  - Line 110 ("CALL refused, error 1370") is a role-level server check and is still true.
  - The archived design's four `Corrected (HEL-1943)` notes (lines 103, 110, 137, 147) are accurate. They annotate
    the old claims rather than rewriting them.
  - The doc comments in `SqlReadOnlyTxn.scala` and `ReadOnlySqlGuard.scala` are accurate.
- **File sizes.** The largest touched file is `ReadOnlySqlGuard.scala` at 198 lines; the new spec file is 128. No
  touched file is near 400.
- **No regressions.**
  - `testOnly com.helio.domain.connectors.*`: `succeeded 983, failed 0, canceled 2`. The 2 cancels are the
    env-gated `SqlReadHeapSpec` tests, pre-existing and untouched (`connectors.out`).
  - SQL config validation paths (`SourceServiceSpec`, `SourceConfigEditSpec`, `PipelineInlineSqlShapeSpec`,
    `SqlSourcePoolingServiceSpec`, `PipelineProposalProtocolSpec`, `SqlSourceRowCapSpec`): `Suites: completed 6`,
    `succeeded 69, failed 0` (`sources.out`), run with the lane DB exported.
  - A grep of tests, fixtures, the frontend and helio-mcp finds no other `CALL` SQL query that would now break.
- **AC trace.**
  - AC1: owner ruling `refuse-call` (workflow-state `AC1_RULING`, proposal, design Planner Notes).
  - AC2: red-first test, mutations and the live MariaDB check are all verified above. Disclosing the deviation in the
    PR is still outstanding, because no PR exists yet; the orchestrator must do it.
  - AC3: not applicable (keep-CALL branch not taken).
  - AC4: the archive is corrected and the spec delta updates line 49.
  - AC5: the probe-mapping test exists and the mutation turns it red.
- No UI change, so I did not start servers.

### Verdict: CONFIRM

### Non-blocking notes
- The PR body must state the owner-approved back-compat break: an existing mysql source whose query is a `CALL` or
  `{call}` now fails on refresh, preview, infer, run and connection test until rewritten as a `SELECT`. This is AC2's
  "disclose the deviation in the PR".
- `openspec validate --strict` fails only on task-numbering warnings: tasks 2.x and 3.x sit under the "## 1." heading,
  with `###` subheadings. Non-strict validation and `check-openspec-hygiene.mjs` both pass. This is cosmetic.
- The `docs/sql-source-roles.md` "Residual risks" lead-in ("Roles are the mitigation for each") is now slightly off
  for the CALL bullet, which is mitigated lexically. This is cosmetic.
