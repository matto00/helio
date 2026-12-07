## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `431ef8d833e6626a74b1b1794b45e0d6c6efb734` against the live-resolved base `32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24`
(commits e416be643 red + 431ef8d83 implementation). Durable evidence for this report:
`/home/matt/Development/helio/.concertino/runs/HEL-1864/evidence/.concertino/scratch/HEL-1864/eval/` (gate log, D6 reproduction log, six screenshots).

### Phase 1: Spec Review — FAIL

The implementation itself meets all three acceptance criteria and the owner rulings:
- Verify is the default (Postgres `verify-full` through Helio's JVM-trust-store factory, MySQL `VERIFY_IDENTITY` with no `allowPublicKeyRetrieval`).
- There is a per-source `tlsMode` opt-out, owner-only, settable at create, inline roots, PATCH and MCP.
- The UI shows the warning on the create form, in settings and on the detail panel. MCP results carry the warning.
- V155 grandfathers existing sources as `insecure`.
- C16 holds: `SourceRowsPool`, `SqlRowReader`, `AssistantToolExecutor`, `AssistantSystemPrompt` and `check-migration-versions.mjs` are untouched.
- C17 holds: `SqlPoolRegistry.scala:118` hashes `config.tlsMode.wire`.
- C18 holds: the Insecure-default probe is not committed; `SqlTlsMode.Default = Verify` at HEAD.

It fails on the owner-ruled test-suite rule (design D6 (a)(iii)/(iv)) and on D4's test-coverage requirement.

Issues:
1. **D6 (a)(iv) set equality is violated.** The edited existing backend test files should be the 24 mapped targets in `tls-fixture-files.txt` plus `SqlTestTls.scala`. The diff edits one extra file: `backend/src/test/scala/com/helio/services/sources/SourceConfigEditSpec.scala`. A new test case was added at :160-170 ("edit tlsMode as a tuning-only key"). It is not a mapped target, and the executor's own red-2 evidence calls it an "addition".
2. **D6 (a)(iii) hunk shape is violated** in a mapped target. In `backend/src/test/scala/com/helio/domain/connectors/SqlConnectionPoolSpec.scala`, the hunk at :91-101 adds a new case ("close the old pool when the stored tlsMode changes"), and the `SqlTlsMode` import at :3 exists only for that case. This is neither S1 nor S2, and D6 (b)/(c) name only `SqlConnectorDriverSpec` and `SqlConnectorTlsSpec` as exceptions. The test's content is good; it is in the wrong file.
3. **D4 surfaces are not all proven by tests, and the route-level spec D4 requires is missing.** D4 says "One route-level spec pins 422 + the message on the sample route and on a dry run", and "the executor's route/run tests (D6) are what prove each surface".
   - `SqlTlsRunStatusSpec` is service-level: `sampler.sample`, `runEither`, `sqlService.preview/refresh/inferSql`. There is no HTTP route test.
   - These D4 surfaces have no test asserting the curated message or 422:
     - step/Output preview;
     - analyze-proposal;
     - create `fetchError`;
     - config-PATCH `fetchError`;
     - the connection test `error`.
   - The shared code paths make these likely correct (`fetchPooled` → `SourceReadLimitException`; `isLimitError` equality; `SqlConnectionProbe`). D4 still makes the tests the proof.
4. **Planning artifacts do not match the final behavior.**
   - The helio-mcp `add_root` (`addPipelineRootHandler`, `pipelinesHandlers.ts:307-319`) now carries `tlsWarning`. This is beyond design D5, and the spec deltas and design do not mention it.
   - No test covers it (`sqlTls.test.ts` has no `add_root` case).
   - The `add_root` tool description in `helio-mcp/src/tools/pipelines.ts` does not mention it.
   - The extension is sensible, because both tools share `resolveSource` and dropping the warning there would be worse. It still needs a test and a recorded scope.
   - `tasks.md` 3.4 and 5.3 are still unchecked.
5. **Fixture-map evidence is inaccurate in two rows.** I reproduced the red run independently (see Phase 2), and the real failures differ from the paraphrases:
   - Row 14 (`PipelineApplyProposalRollbackSpec`): the real failure is `true was not equal to false (PipelineApplyProposalRollbackSpec.scala:90)`, not "refused / 422".
   - Row 15 (`SourceCreatePostInsertCleanupSpec`): the real failures are `Expected exception java.lang.IllegalStateException to be thrown, but no exception was thrown (:113)` and `201 Created was not equal to 500 Internal Server Error (:165)`, not "create returned fetchError".
   - Row 17 is accurate in substance.
   - D6 (a)(i) also asked for the raw output of every leg. `red-2`/`green-4` are filtered summaries. My reproduction substitutes for this, so it is not blocking on its own.

Checks that passed:
- No AC was silently reinterpreted.
- No regression in other specs (the whole suite is green).
- Schemas are updated: `data-source`, `patch-data-source-request`, `create-pipeline-request`, `pipeline-proposal`.
- CLAUDE.md is updated: the PATCH editable keys plus a `tlsMode` bullet.

### Phase 2: Code Review — FAIL (only through Phase 1 items 1-3; the production code is clean)

**Gates, run fresh at HEAD in WORKTREE_PATH:**
- Backend: all 8 legs of the owner-ruled command `HELIO_TEST_SHARD_INDEX=I HELIO_TEST_SHARD_COUNT=8 nice -n 19 sbt -J-Xmx3g testFull` (lane DB). The command is re-runnable, and each leg took about 200-240 s.
  - Results: 1031 / 1459 / 1426 / 2336 / 1730 / 1343 / 1461 / 1469 tests; 0 failed and 0 aborted in every leg.
  - Cancels: 4 / 2 / 9 / 1 in legs 4-7, all gated measurement cases, the same as the executor's.
- `npm run lint` passed, with 0 warnings.
- `npm run format:check` passed.
- `npm test` (3 workers): root 128/128 suites and 1307 tests; frontend 1109/1109 suites and 11449 tests.
- `npm --prefix frontend run build` passed.
- Frontend typecheck and helio-mcp typecheck/build passed.
- `check:schemas`, `check:scala-quality`, `check:tokens`, `check:openspec`, `check:spec-structure`, `check:test-temp-dir-hygiene` and `check:no-credential-leak` all passed.

**Independent D6 reproduction** (`git worktree add --detach` of HEAD in scratch, removed afterwards):
- RED (i): the 24 mapped targets checked out at base, under the Verify default. Result: 204 passed, 94 failed, and all 25 admitted suites are red.
- CONTROL (ii): the same tree plus `Default = Insecure`. Result: 297 passed, 1 failed. The one failure is the D6 (b) MySQL-URL case.
- The admitted set is causally attributable, and the S1/S2 hunks in the 24 mapped files are clean: wraps, JSON key and imports only. The `perl -pi` import hunks are correct, and `git diff --check` is clean.

**V155 RLS:**
- The NO FORCE / FORCE bracket is present.
- `SqlSourcesTlsModeGrandfatherMigrationSpec` runs Flyway as a NOSUPERUSER NOBYPASSRLS owner role under FORCE RLS.
- Mutation check: deleting the two `ALTER TABLE` lines makes the spec fail (FlywayMigrateException, SQLSTATE 42704). The spec is therefore not vacuous.
- It is hand-rolled rather than built on `FlywayNonSuperuserAssertions`. That harness is specific to HEL-913, so this is acceptable.

**C15:** both fakes bind `127.0.0.1`. Certificates are minted at test runtime with `keytool`/`openssl`. No external host is ever contacted, because the `93.184.216.34` resolver only feeds the guard, and the driver connects to loopback.

**D4 classification is Verify-only** (`SqlTls.classify`).
- It uses five typed triggers: `SSLException`, `SqlTlsHostMismatchException`, `CertificateException`, pgjdbc `CONNECTION_REJECTED` plus `GT.tr`, and Connector/J `MysqlIO.15`. No Helio or host text is matched.
- Each trigger appears in `trigger-probe-6.txt`.
- An Insecure broken handshake keeps "SQL execution failed", and both dialects test this.
- Carrier: `fetchPooled` maps to a source-named `SourceReadLimitException`. `failureMessage`/`SqlConnectionProbe` map to the curated message, and `isLimitError` adds an equality check. The engine reaches SQL only through `fetchPooled` (`EngineSourceLoadOps.scala:123`), so no unpooled engine path escapes.

**File-size budget:** no changed file passes about 400 lines. `SqlConnectorDriver.scala` went from 377 to 391 lines, and the TLS logic was correctly put in the new 111-line `SqlTls.scala`.

Remaining code-quality checks:
- Canonical/design [mechanical] rules: no violation found. Tokens only; the `⚠` glyph has precedent (`TruncatedRowCountBadge`, `SpineStatusStrip`); the shared `Toggle` is used.
- Type safety: no `any`. The MCP `config.tlsMode as ...` cast follows the existing pattern next to it.
- Security: the password is never logged, and the refusal message is value-free.
- No dead code was found.

### Phase 3: UI Review — PASS

Servers: `start-servers.sh` with lane DB `helio_hel1864`, ports 7296/10203, `assert-phase.sh servers` passed. V155 was applied on the lane DB. A throwaway user was registered, then deleted by exact id with `buildUserDeleteSql`; I confirmed 0 users and 0 sources remain.

- **Create form (SQL tab):** "Verify TLS certificate (recommended)" is on by default (`switch [checked]`). Turning it off shows the warning (`role="status"`, icon plus text). Space toggles it from the keyboard, and the switch has an accessible name. Checked in both themes.
- **Detail panel, settings closed:** the warning shows for an `insecure` SQL source and is absent for a `verify` one.
- **Settings form:** the control is prefilled (off for an insecure source) and the warning shows. Switching to verify and saving sends one PATCH (200) with no re-read confirmation, the DB row becomes `"tlsMode":"verify"`, and the detail warning disappears.
- **Breakpoints:** at 1440, 1100, 768 and 375 there is no horizontal overflow (`scrollWidth == innerWidth`), and the warning wraps at 375.
- **Console:** no errors except the expected unauthenticated `401 /api/auth/me` before sign-in.
- **Screenshots** (`ref=` under `.../runs/HEL-1864/evidence/.concertino/scratch/HEL-1864/eval/`): `create-form-dark-insecure.png`, `create-form-light-insecure.png`, `detail-dark-insecure.png`, `settings-dark-insecure.png`, `settings-light-insecure.png`, `detail-light-375.png`.
- **For the skeptic (judgment, not graded here):**
  - With settings open, the warning appears twice, as D5 intended (in the form and on the panel).
  - The panel copy sits flush under the Save/Cancel row (0 px gap, measured). This is inherited from the `pagingWarning` slot it shares.

### Overall: FAIL

### Change Requests
1. **Move the new case out of `SourceConfigEditSpec.scala`** (:160-170, "edit tlsMode as a tuning-only key") into a NEW spec file, for example `backend/src/test/scala/com/helio/services/sources/SqlTlsModeEditSpec.scala` (mixing in `PagingRunHarness` the way `SourceConfigEditSpec` does). Then revert `SourceConfigEditSpec.scala` to base, so that the edited existing files equal the mapped set plus `SqlTestTls.scala` (D6 (a)(iv)).
2. **Move the new case out of `SqlConnectionPoolSpec.scala`** (:91-101, "close the old pool when the stored tlsMode changes", and the `SqlTlsMode` import at :3) into a NEW spec file, for example `backend/src/test/scala/com/helio/domain/connectors/SqlTlsPoolSpec.scala` (it can reuse `SqlPoolSpecSupport`/`FakePgJdbc`). After the move, `SqlConnectionPoolSpec.scala`'s hunks are only the S1 `SqlTestTls.insecure(...)` wrap and its import (D6 (a)(iii)).
3. **Add the missing D4 surface tests** (new files only, to respect CR1/CR2), each asserting the exact `SqlTls.RefusedMessage` against `FakePgTlsServer(None)`:
   - (a) HTTP route level: `GET /api/data-sources/:id/sample` answers `422` with the source-named message, and the dry-run route answers `422` with the message.
   - (b) step/Output preview: `422`, source-named.
   - (c) `analyze-proposal` with an inline `verify` SQL root: `422` with the message.
   - (d) create: `fetchError == RefusedMessage`.
   - (e) config PATCH with a data-shaping key on a verify source: `fetchError == RefusedMessage`.
   - (f) the connection test: `error == RefusedMessage`.
4. **Settle the helio-mcp `add_root` `tlsWarning` scope.** Either add a test in `helio-mcp/src/tools/sqlTls.test.ts` (an insecure inline SQL root through `addPipelineRootHandler` carries `tlsWarning`, and a verify one does not), mention `tlsWarning` in the `add_root` tool description in `helio-mcp/src/tools/pipelines.ts`, and record the extension in `design.md` D5 and the spec delta. Or remove it from `pipelinesHandlers.ts:307-319`. The first option is recommended.
5. **Fix `tls-fixture-files.txt`** (both copies: the committed `openspec/changes/sql-tls-verify-default/evidence/` one and `.concertino/runs/HEL-1864/evidence/`): replace the row 14 and row 15 red messages with the verbatim failures quoted in Phase 1 issue 5.
6. **Update `tasks.md`.** Mark 3.4 and 5.3 done and reference this report's Phase 3 evidence for the in-browser check (or perform it yourself).
7. **Fix the comment order** in `frontend/src/features/sources/ui/SourceDetailPanel.tsx:256-259`. The HEL-1864 line and its comment were inserted between the HEL-1901 comment and the `pagingWarning` block that comment describes. Move lines 258-259 above line 256.

### Non-blocking Suggestions
- `helio-mcp/src/tlsWarning.ts:12`: the doc comment says the helper returns "The tlsMode ... or undefined", but `insecureSqlSource` returns a boolean. Reword it.
- `SqlTlsWarning.css` copies the `.source-detail-panel__paging-warning` surface declarations. A shared warning-surface class would remove the duplication.
- Committing `openspec/changes/sql-tls-verify-default/evidence/*.txt` is appropriate: C12 requires the red run committed as `.txt`, and the copies are byte-identical to `.concertino/runs/HEL-1864/evidence/`. Raw leg output, rather than filtered summaries, would make the evidence self-authenticating next time.
