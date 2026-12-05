## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `da657144d99afa6d089183d7f02d9847f9e8ab5f`. The base was resolved live with `resolve-review-base.sh`: `6240a6653fe36b89fd2c6c1997906a909c322ebd`, which is main HEAD. The branch has 3 commits:
`2546e3c2f` (red tests), `f1c8bfd67` (implementation and docs), `da657144d` (evidence and tasks).
My own run output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1943/eval1/`.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (decide): the owner ruled `refuse-call` on 2026-12-05. It is recorded in proposal.md and design.md Planner Notes as an owner-approved deviation from backward compatibility.
- AC2 (refuse path), red first:
  - `2546e3c2f` (09:20) touches only the tests and the change artifacts. `f1c8bfd67` (09:30) is the first commit that touches `ReadOnlySqlGuard.scala`. The test files are unchanged between `2546e3c2f` and HEAD.
  - I reproduced the red run: main's `ReadOnlySqlGuard.scala` with the new tests gives `succeeded 208, failed 53`. That matches `evidence/red-run.txt` exactly, and every failure is a CALL case or one of the two probe CALL cases.
- AC2 (mutation): I re-ran 4 of the 6 mutations (M-b, M-c, M-e, M-f), each restored with `git checkout HEAD -- <file>`. The tree was clean after each run. My counts match `evidence/mutations.txt` exactly:
  - M-b: 239/22
  - M-c: 253/8
  - M-e: 260/1, with the failing test `[postgresql] still accept CALL p()`
  - M-f: 260/1, with the failing test `[mysql] return the specific read-only-not-enforced message ...`
- AC2 (live MariaDB): I read `/home/matt/Development/helio/.concertino/runs/HEL-1943/evidence/live-mariadb-{main,branch}.txt`. The harness is lane scratch `maria/Live1943.java`.
  - On main, `CALL p_esc()`, `call p_esc()`, `{call p_esc()}`, `{ CALL p_esc() }`, `/* x */ CALL p_esc()` and ORACLE-mode `CALL`/`{call}` each write a row (0 → 7). Connector/J's `nativeSQL` turns `{call p_esc()}` into `CALL p_esc()`.
  - On the branch, every one of them is refused before connecting, with `Query must be read-only: CALL statements are not permitted`. The row count stays 0, `SqlConnectionProbe.test` returns the same message, and `SELECT 1` and a backtick `call` column still run.
  - The `{call}` escape is therefore proven caught twice: by unit tests through `check` and through `checkSentText` (both the identity rewrite and a rewrite to `CALL p()`), and by the live transcript.
- AC2 (disclose in the PR): not checkable yet because no PR exists. The Planner Notes require it, and the orchestrator must include it.
- AC4 (correct the archived claim): `openspec/changes/archive/2026-12-01-shared-readonly-sql-guard/design.md` lines 103, 110, 137 and 147 each carry an inline `Corrected (HEL-1943)` note. The notes are accurate: the read-only transaction does not stop a mysql procedure with its own transaction control, and CALL is now refused on mysql and unknown dialects.
- AC4 (live spec): `openspec/specs/read-only-sql-guard/spec.md:49` still says "`CALL` SHALL NOT be rejected by this rule". The delta MODIFIES the same-named requirement and replaces that line with the mysql/unknown refusal, while keeping "In the postgresql dialect `CALL` SHALL NOT be rejected".
  - A line diff of the live requirement against the delta shows only that change plus 3 added scenarios. Every existing scenario is kept.
  - The second MODIFIED requirement ("Read-only queries stay accepted") adds only the CALL exception.
  - `openspec validate` reports the change as valid, and `openspec show --deltas-only` parses 2 MODIFIED deltas. Archiving will therefore update line 49.
- AC5 (probe-mapping test): `ReadOnlySqlGuardCallSpec` "SqlConnectionProbe.test mapping" passes on HEAD. Deleting the `case SqlQueryRefusedException(msg) =>` arm (`SqlConnectionProbe.scala:33-35`) turns it red, with `Left("SQL connection failed")` vs `Left(ReadOnlyNotEnforcedMessage)`. It can genuinely fail.
- Scope: only the guard, a doc comment, tests, docs and the archived design are touched. There is no API, schema or frontend change.
- Tasks: all are ticked, and they match the diff.
- CONSTRAINTS C1–C16: honoured. The largest touched file is 198 lines (`ReadOnlySqlGuard.scala`), so C16 is not triggered. C12 red-first is verified above.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself (backend only; no `frontend/**` changes, so the frontend gates do not apply):
- `testOnly ReadOnlySqlGuardCallSpec ReadOnlySqlGuardSpec`: 261 passed, 0 failed.
- `testOnly com.helio.domain.connectors.*`: 983 passed, 0 failed, 2 canceled.
  - Both canceled tests are in `SqlReadHeapSpec` ("record every shape (gated by HELIO_SQL_HEAP_EVIDENCE_PATH)" and "time R1 and R2 ... (gated)"). They are `assume`-gated on env vars and land on main via HEL-1963 `f1c6e869a`. This branch does not touch that file, so they are pre-existing and unrelated.
- `testOnly com.helio.services.sources.* com.helio.api.routes.sources.*`: 706 passed, 0 failed, 3 canceled. The canceled tests are `HELIO_MEASURE=1` report-only tests, also pre-existing.
- `npm run check:scala-quality`: clean, soft warnings only, none in touched files.
- `prettier --check` on the changed docs and openspec files: clean.
- `check-openspec-hygiene.mjs`: clean.
- Not run: the whole `sbt testFull` (C5 shard limits). The only behaviour change is CALL refusal for non-pg dialects. A repo-wide grep finds no other test or production code that issues `CALL`, `{call` or `{? = call`, so the shards above cover every caller of the changed behaviour.

Code:
- `callCheck` is small and gated by `refuseCall = dialect != PostgreSql` in the single `run`. `check`, `checkInSession` and `checkSentText` all go through `run`, so all three entry points are covered, including the unknown-dialect scan that uses both lexers.
- It reuses `keywordMessage("CALL")`, a fixed string with no echo of the query.
- It matches on masked tokens, so a `call` inside a literal, a backtick identifier or a comment stays accepted, and tests cover this.
- The lexer assumption (`{`, `?`, `=` are single Punct tokens) is proven by a test, as design D2 required.

### Phase 3: UI Review — N/A
No file matches a UI trigger (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`).
- The change touches the backend guard, a doc comment, tests, `docs/` and openspec change and archive files only.
- The live-spec update happens only at archive time, through the delta. That delta changes guard semantics, not any API shape or UI.
- The only user-visible effect is a curated error string for mysql CALL queries, which already render through the existing source-error path.

No dev servers were started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `docs/sql-source-roles.md:126-127`: the "Residual risks" lead-in still reads "Copied from the read-only guard's release notes (HEL-547, PR #1333). Roles are the mitigation for each." The CALL entry is no longer copied from HEL-547, and its primary mitigation is now the guard rather than roles. Consider a short qualifier on that entry, or moving it out of "Residual risks".
- `tasks.md`: groups 2 and 3 have no `## 2.` / `## 3.` headings (only `### Backend/Docs/Tests` under `## 1.`), so `openspec validate --strict` warns about task numbering. Non-strict validation passes.
- The live harness `Live1943.java` copies `SqlConnectorDriver.execute`'s order (guard → connect → session mode → send-check → read-only transaction → execute) rather than calling `SqlConnectorDriver` itself. It does call the real `SqlConnectionProbe.test`. The branch refusal happens at `ReadOnlySqlGuard.check`, which `SqlConnectorDriver.scala:208` calls before connecting, so the evidence holds. The PR should say "mirrors the driver order" rather than "through SqlConnectorDriver".
- `ReadOnlySqlGuardCallSpec.scala:88-91` uses `java.lang.Boolean.TYPE` and similar inline qualifiers. This copies the existing `SqlReadOnlyTxnSpec` pattern and passes `check:scala-quality`, but an `import java.lang.{Boolean => JBoolean, Long => JLong}` would follow CONTRIBUTING's import rule more closely.
- The spec delta says "after any leading `(`", but the code also drops leading `{` runs (the escape forms). The scenarios cover the escapes, so this is only a wording nuance.
- PR body must disclose the backward-compatibility break: existing mysql sources whose query is a `CALL` now fail on refresh, preview, infer, run and connection test.
