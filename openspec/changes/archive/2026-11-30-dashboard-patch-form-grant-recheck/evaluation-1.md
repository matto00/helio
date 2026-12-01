## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `0064037a5924d1728fbe3a216ff7c7710f2a7a6a` against live-resolved base `e9969629ae50210b261f3af1202f6ef19dc6a4d8`. The change is backend only. Phase 3 triggers did not match.

### Phase 1: Spec Review — PASS
- AC1 (re-check inside the write's own transaction, after any lock it already takes) is met:
  - `DashboardFieldWriteOps.writeFields` runs `guard.require(site, ...)` as the first statement of each attempt's `.transactionally`, inside `withUserContext(owner)`. Each CAS retry calls `writeFields` again, so every attempt re-checks.
  - `appendBuiltRowAction` runs the guard right after `lockSource`, before the schema read and the submit-key replay lookup.
  - A refusal is recovered outside the transaction: `.recover` on the Future, after the rollback.
- AC2 (red-first race tests, failable by mutation): `red-phase-run.txt` was committed in cadd363bb, before the implementation in 8f5c9b8b6. Each red result is the intended one:
  - The racer fired and the write landed: `201`, or the full dashboard body for D7/D8.
  - The keyed dashboard-delete race returned `500`.
  - The resend race returned the `200` replay.
  - Parity and V150 specs: "function does not exist".
- AC3 (non-race behaviour unchanged): `DashboardPatchFormGuardRoutesSpec` pins owner, unchanged editor, revoke-first, downgrade-first, public, committed-revoke resend and committed dashboard delete, through the real routes on the NOBYPASSRLS harness. It stays green after the change (my run).
- Ruled on whether any non-race answer changed:
  - The admission answers (`AccessCheckerImpl.requireAccess`) match the function's six states. `DashboardWriteRefusal` reproduces them: Viewer→403 ViewOnly, NoAccessPublic→404 "Dashboard not found", otherwise 404 "Dashboard not found" for D7/D8 and "Panel not found" for D9.
  - I found no non-race answer change. Every race-only change in the diff is one of the items in design.md D-6, including the D9 dashboard-DELETE race (`200`/`500` → `404 Panel not found`).
- Ticket lane note verified: a resend after a committed revoke is refused by admission (GUARD "answer admission's 404 Panel not found to a resend after a COMMITTED revoke"). The in-transaction check changes resend behaviour only in the race.
- All tasks are ticked and match the diff. There is no scope creep, and no API or schema change.
- CONSTRAINT C1 (any DB ACL claim proven by a Flyway run as a non-superuser NOBYPASSRLS role) is honoured. `V150DashboardWriteAccessMigrationSpec` migrates as `helio_migration_test` (NOSUPERUSER NOBYPASSRLS). It asserts `prosecdef`, owner `helio_privileged`, PUBLIC has no EXECUTE, the migrating role has EXECUTE, and `proconfig` row_security/search_path. It then calls the function as that role under a third user's GUC, where `count(*) FROM resource_permissions` = 0, and gets `editor`/`viewer`/`no_access`/`no_access_public`/`gone`/`owner`. M11 (drop the `ALTER FUNCTION ... OWNER`) turns both tests red (evidence M11).
- The plpgsql deviation is sound and documented in the migration header. The `DashboardLayoutRepairRlsSpec` harness grant of EXECUTE to its stand-in role mirrors what `TwoUserRlsApiFixture` already does; V150 grants it in production to `current_user`, the role Flyway and the app share (`DB_USER`).

### Phase 2: Code Review — FAIL

**Gates (my own fresh runs, in WORKTREE_PATH at 0064037a5, `nice -n 19 sbt -J-Xmx3g`, sharded):**

| Shard | Suites | Tests | Failed | Canceled |
|---|---|---|---|---|
| domain, spark, testkit, eval, testsupport, api.http, api.protocols | 194 | 4048 | 0 | 0 |
| infrastructure | 127 | 1253 | 0 | 0 |
| api.routes.pipelines | 89 | 1118 | 0 | 0 |
| api.routes, all subpackages (pipelines re-included) | 198 | 2326 | 0 | 0 |
| services.pipelines | 110 | 859 | 0 | 2 |
| every other services subpackage | 178 | 2011 | 0 | 3 |
| `services.OutputRepositoryRequiredSpec` | 1 | 5 | 0 | 0 |
| root `DevEnvSpec`, `ScalaTestSummaryGuardSpec` | 2 | 15 | 0 | 0 |
| new and key touched specs, plus `ExistenceNotLeakedRoutesSpec` | 10 | 209 | 0 | 0 |

- This covers the domain, spark and testkit shards the executor skipped. It also re-runs the shards that failed for the executor before its fixture commit (`DashboardLayoutRepairRlsSpec`, `PanelFormFileSubmissionFailedAppendSpec`); both are now green.
- The 5 canceled tests are pre-existing, opt-in `assume(HELIO_MEASURE=1)` measurement tests: `OutputFilteredMetricMeasurementSpec:50`, `RunPathHeapSpec:331`, `DatasetWriteSubmitLatencySpec:226` and siblings. They are unrelated to this change.
- `npm run check:scala-quality`, `check:test-temp-dir-hygiene`, `check:openspec`, `check:spec-structure` and `check:repo-integrity` are all clean.

**Mutations I re-ran myself (each reverted; worktree clean afterwards):**
- M7: the new sites use the plain `requireAction`. The 3 GUARDs "let a second editor submit a form an editor owns (row security enforced)" go red (JSON, keyed, file). This confirms the RLS hazard test is live.
- M2-writeFields: the guard call is removed from `writeFields`. 12 tests go red: the D7 PATCH, `/update` and D8 revoke/downgrade/public races, both CAS-retry tests, and the patch-set refusal test.
- The executor's evidence for M1, M3, M5, M6, M8, M9, M10, M11 and M12 is present and shows red outputs.

**Issues:**
1. **[blocking] Hard-coded developer-machine absolute path in a committed spec, written on every run.**
   - Where: `backend/src/test/scala/com/helio/services/panels/DashboardPatchFormGrantRaceSpec.scala:195`, plus the writes at `:215-216`. Line 195 is `java.nio.file.Paths.get("/home/matt/Development/helio/.concertino/runs/HEL-1898/evidence/patchset-refusal-outcomes.txt")`.
   - CI fails: CI runs `testFull` on `ubuntu-latest` (`.github/workflows/ci.yml:332`), where `/home/matt` does not exist and `/home` is root-owned. `Files.createDirectories` throws `AccessDeniedException`, so the test "be refused with nothing written when the grant is revoked at the guard, and record the outcome" fails there.
   - Every local run overwrites lane evidence: each run, from any worktree, rewrites the same file in the main checkout's lane evidence directory. My own gate run rewrote it.
   - It also violates the CONTRIBUTING.md Imports & Qualifiers rule (inline `java.nio.file.Paths` / `java.nio.file.Files` at :195, :215, :216). `check:scala-quality` does not catch java.* FQNs, but the rule is binding.
2. [non-blocking] `backend/src/test/scala/com/helio/infrastructure/persistence/dashboards/DashboardLayoutRepairRlsSpec.scala:6` adds `import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite`. The file is already in that package, so the import is redundant.

Everything else holds:
- DRY: reuses `DashboardWriteRefusal`, `RaceDashboardGuard` and `DashboardGrantFixture`.
- Typed refusal values `AccessRefused` are converted outside the transaction.
- `writeCheck` is required on `appendBuiltRow`/`appendBuiltRowKeyed`, and `appendFormRow` always passes `Some`.
- `writeFields(actor, site)` has no default.
- The function's `ORDER BY (role='editor') DESC LIMIT 1` is only a tiebreak; the Scala predicate's `headOption` agrees whenever a grantee has one row.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change.

### Overall: FAIL

### Change Requests
1. In `DashboardPatchFormGrantRaceSpec.scala:193-219`, remove the absolute-path evidence write from the committed spec.
   - Keep the test's assertions (`raceGuard.fired`, `stateOf(s) shouldBe before`). Add an assertion on the outcome you observed: `code.intValue shouldBe 200` and `messageOf`/body `failure == "Dashboard not found"`. That pins the patch-set refusal shape instead of only logging it.
   - Record `patchset-refusal-outcomes.txt` outside the test, by hand from a test run's output, as HEL-1889 did. If the spec must emit it, gate the write on an env var (e.g. `HEL1898_EVIDENCE_DIR`), skip it when unset, and import `java.nio.file.{Files, Paths}` at the top of the file.
   - Re-run the full `DashboardPatchFormGrantRaceSpec` file after the change.

### Non-blocking Suggestions
- Drop the redundant same-package import at `DashboardLayoutRepairRlsSpec.scala:6`.
- The spec delta (`specs/dashboard-editor-grant-recheck/spec.md`) could add a scenario for the D9 dashboard-DELETE race (D-6 item 4), since that race-only answer change is also stated in the PR.
