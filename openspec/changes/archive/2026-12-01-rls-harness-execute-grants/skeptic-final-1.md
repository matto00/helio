## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `9ac05fd1b7ec56857079497e762423f93bac2242` (commits 14d41bad1, 79efb2ce2, 9ac05fd1b). The diff base came from
`resolve-review-base.sh` (exit 0) and is `043285d28`. `main` has moved on to `4ac916090` (HEL-1920, HEL-1916). Running
`git merge-tree --write-tree main HEAD` shows no conflict, and neither main commit adds a GRANT or CREATE ROLE line to test code.

### What I verified (with evidence)

**AC1: every RLS harness gets EXECUTE grants from one shared helper.**
- `backend/src/test/scala/com/helio/testsupport/RlsTestRoleGrants.scala`:
  - `grantFunctionExecute` runs `GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public`, then checks the grant with `has_function_privilege` against every `pg_proc` in schema public.
  - `assertCanCallDashboardWriteAccess` runs `SET LOCAL ROLE`, then `helio_dashboard_write_access(...) = 'gone'`, then rolls back.
- In the condensed diff, every removed raw `GRANT EXECUTE ... TO <test role>` line is replaced by a helper call: 60 calls in 57 files, including both `rls_app` and `rls_owner` in the two files that grant both roles. The six `... TO helio_privileged` per-function lines are kept, as design D4a says.
- `LateFinisherSpecBase` drops its own grant. It inherits the role from `OutputHistoryApiHarness`, which now calls `grantAndProve(stmt.getConnection, roleName)` after its table grant (line 82).
- I checked the exclusions myself. I listed every test file that has `CREATE ROLE` or `SET [LOCAL] ROLE` but no helper call:
  - Every `CREATE ROLE` file migrates as `helio_migration_test` (or a similar role) through Flyway. That role is the migrating role, so it already holds EXECUTE, as production does. I spot-read ProductUsageRepositoryRoleSpec, ProductTelemetryDbHarness, Hel1503, Hel1516, PipelineRunEditorPersistenceSpec and DataSourceReferenceGuardNonSuperuserSpec.
  - Every `SET ROLE`-only file is one of three kinds: an `UPDATE ... SET role=` false positive, `SET ROLE helio_privileged` through LockRaceSupport/LayoutStripDbSupport (which migrate non-superuser), or a superuser-only fixture (FormPanelRouteFixture, DashboardPanelAclSpec, PipelineCapabilitiesRoutesSpec).
  - No in-scope harness was missed.
- Every in-scope test role is created `NOSUPERUSER` without `BYPASSRLS`. I grepped the `CREATE ROLE` lines in all helper-calling files and found no `BYPASSRLS` or `SUPERUSER` flag apart from `helio_privileged`.
- Guard `RlsTestRoleGrantsGuardSpec`: I read the source. Its patterns are case-insensitive, it parses comma-separated role lists, it matches interpolated identifiers, and it fails closed on mismatched variable names. The mutation records (`guard-mutations.txt`) cover all three D5 mutations plus the lowercase red. In my own run the guard is green: it is in shard 3, below.

**AC1 (driver note): a V150 call passes in each harness as a non-superuser, non-bypass role, with a recorded list of runs.**
- I built the run list again from `harness-runs.txt` (201 specs). Every concrete in-scope spec is in it.
- I also computed the transitive closure of subclasses and mixins of the 8 shared fixtures (180 names). Every concrete spec class in that closure is in the list. The only names outside it are 5 non-spec helper classes.
- I ran all 201 specs myself in 4 shards, from the worktree's `backend` with `nice -n 19 sbt -J-Xmx3g "testOnly ..."`. Logs are in `.concertino/scratch/HEL-1915/sk-run-0{0..3}.log`.
  - shard 0: exit 0, Suites: completed 55, aborted 0, Tests: succeeded 496, failed 0
  - shard 1: exit 0, Suites: completed 50, aborted 0, Tests: succeeded 627, failed 0
  - shard 2: exit 0, Suites: completed 45, aborted 0, Tests: succeeded 417, failed 0
  - shard 3: exit 0, Suites: completed 51, aborted 0, Tests: succeeded 610, failed 0, canceled 1 (the opt-in measurement spec)
  - Total: 201 suites, 0 aborted. A missing grant aborts its suite at setup, so every harness's probe passed. This includes V98 (which migrates to latest before the grant) and V94 (`grantFunctionExecute` only, at target 118, as design D3 allows).

**AC1 (driver note): red proof, 42501 before and pass after, with no committed mutation.**
- I extracted commit `14d41bad1` with `git archive` into scratch. That commit has the helper with only the probe, plus the `ApiTokenAuthSpec` wiring.
- I ran `testOnly com.helio.api.ApiTokenAuthSpec` on it: exit 1, `PSQLException: ERROR: permission denied for function helio_dashboard_write_access` (SQLSTATE class 42501), `1 SUITE ABORTED`. Log: `sk-red.log`. I then removed the scratch tree.
- At HEAD the same spec passes (shard 0).
- At base, `ApiTokenAuthSpec` had no EXECUTE grant: `git show 043285d28:...ApiTokenAuthSpec.scala | grep EXECUTE` finds nothing.
- The red is a committed implementation stage, not a mutation. HEAD contains no mutation.

**AC2: the synced spec says `201`.**
- `PanelRoutes.scala:44`: `complete(if (r.replayed) StatusCodes.OK else StatusCodes.Created, ...)`, so a fresh unkeyed append answers 201.
- `openspec/specs/dashboard-editor-grant-recheck/spec.md:95` now says `201`. The only change under `openspec/specs/` is that one-word edit.
- The delta spec's MODIFIED requirement matches the synced requirement text word for word.
- `openspec validate rls-harness-execute-grants --strict` reports the change as valid.
- The archived HEL-1898 design.md is untouched.

**Gates.**
- `npm run check:scala-quality`: exit 0, "clean (302 soft warning(s))". No warning names the new files. The `DraftUndoRlsFixture` 255-line warning comes from the file's existing length: its diff only swaps one line for another.
- I did not run the configured `backend-test` gate (`sbt testFull`). The change is test-only, and the 201 affected suites plus the guard are covered above.
- No UI change, so I started no servers.

### Verdict: CONFIRM

### Non-blocking notes
- `assertCanCallDashboardWriteAccess` calls `conn.rollback()` unconditionally. If a future caller passes a connection that is already inside a transaction (`autoCommit=false`), the call would roll back that caller's uncommitted grants. No current call site does this, because every grant point runs in autocommit. A scaladoc line ("connection must be in autocommit") would make the precondition explicit.
- The guard detects only `ON ALL TABLES IN SCHEMA public` table grants. Its scaladoc states this limit, and no per-table grant to a test role exists today.
