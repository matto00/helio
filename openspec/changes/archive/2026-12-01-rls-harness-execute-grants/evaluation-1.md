## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `79efb2ce2c4eda12ddf3bc5b29caf28fad82f4df` against base `043285d28bd82618cf70fbe8ed1ab85353d04cb0`, which was resolved live with `resolve-review-base.sh`. The diff has two commits: 14d41bad1 (red) and 79efb2ce2 (implementation). It touches 74 files. The worktree was clean before review and is clean after it. Every mutation was reverted with `git checkout`.

### Phase 1: Spec Review — PASS
- AC1 ("every RLS harness gets EXECUTE grants from one shared helper; a spec that calls V150's function passes in each harness"): met.
  - `RlsTestRoleGrants.grantAndProve` grants EXECUTE on every function in schema `public`. It then checks `has_function_privilege` for each function and calls `helio_dashboard_write_access` as the role.
  - All 57 harness files use the helper: 59 `grantAndProve` calls and 1 `grantFunctionExecute` call (V94 at target 118).
  - I enumerated the harnesses myself:
    - 58 files contain `ON ALL TABLES IN SCHEMA public`: 57 harnesses plus the guard's own fixtures.
    - No file that grants table privileges to a role other than `helio_privileged` lacks a helper call.
    - Outside the helper, there is no `GRANT EXECUTE` to a role other than `helio_privileged`, including a case-insensitive search.
    - There is no per-table grant to a test role.
    - There is no `GRANT ALL`.
    - Every file that creates a role but has no helper call is a migrate-as-non-superuser harness, which the design excludes. The one other is `PipelineStepsOpCheckOwnershipRequiredSpec`, whose `hel1104_non_owner` role has no grants.
    - This matches the executor's `harness-list.md`.
    - `LateFinisherSpecBase`'s removed grant is covered through `NodePayloadFixtures -> OutputHistoryApiHarness`.
- AC2 (the synced spec says `201`): met.
  - I checked `PanelRoutes.scala:44` myself: `complete(if (r.replayed) StatusCodes.OK else StatusCodes.Created, ...)`.
- Synced spec plus delta: the executor edited `openspec/specs/dashboard-editor-grant-recheck/spec.md` directly (one line) and also wrote the MODIFIED delta.
  - I compared the requirement block in the delta with the one in the synced spec programmatically. They are byte-equal, so syncing on archive is a no-op and the two are consistent.
  - `openspec validate rls-harness-execute-grants --strict` passes, and so do `check:openspec` and `check:spec-structure`.
  - The archived HEL-1898 design.md is untouched.
- Red proof: commit 14d41bad1 has the probe-only helper. `red-phase-run.txt` shows `permission denied for function helio_dashboard_write_access` (42501) in ApiTokenAuthSpec.
- All tasks are checked and match the work. There is no scope creep, no production code change and no migration. `workflow-state.md` CONSTRAINTS is empty.

### Phase 2: Code Review — FAIL
Gates I ran myself (none of these results come from the executor):
- `check:scala-quality` passed. Its one soft warning is pre-existing: DraftUndoRlsFixture is 255 lines and its line count is unchanged by this diff.
- `check:openspec`, `check:spec-structure`, `check:test-temp-dir-hygiene`, `check:repo-integrity` and `check:no-credential-leak` all passed with exit 0.
- No frontend files changed, so no frontend gates were needed.
- sbt shard 1 (`nice -n 19 sbt -J-Xmx3g testOnly ...`), exit 0, 7 suites, 97 tests, 0 failed:
  - RlsTestRoleGrantsGuardSpec, ApiTokenAuthSpec
  - PatchSetAppliedProposalsRlsSpec and DashboardFolderRlsSpec (both two-role)
  - V94OutputsMigrationSpec, V98PipelineRootsMigrationSpec, DashboardLayoutRepairRlsSpec
  - V98 runs the full `grantAndProve` probe and passes, which confirms V150 exists at its grant point.
- sbt shard 2, exit 0, 9 suites, 212 tests, 0 failed:
  - LateFinisherDeleteAfterWonSpec, PipelineSharingAclSpec, RlsPrivilegedDmlSpec, AuditEventsAppendOnlySpec, OutputRoutesSpec, FormSubmitEditorRlsSpec
  - WorkspaceSharedDashboardsSpec (a TwoUserRlsApiFixture subclass) and DraftUndoPanelNamingSpec (a DraftUndoRlsFixture subclass)
  - ProvenanceServiceSpec
  - The tenth name I passed, DashboardWriteAccessSpec, had the wrong package and did not run. It is covered by the executor's shards.
- My own mutations, run in one sbt invocation and then reverted:
  - (M1) In OutputRoutesSpec, I changed the helper's role argument to the wrong role. The guard went red: `OutputRoutesSpec.scala:123: table grant to 'helio_app_test_output_routes' with no RlsTestRoleGrants call naming it`.
  - (M2) I removed the `GRANT` statement from the helper and kept the privilege check. ApiTokenAuthSpec aborted with `IllegalStateException: test role helio_app_test still cannot execute hel1498_lock_panels(...) after the grant`, so the helper's own check works.
  - (M3) I added `st.execute("grant execute on all functions in schema public to helio_app_test")` (lowercase) to PublicFormSchemaRlsSpec. The guard did **not** flag it, because its patterns are case-sensitive (see Change Request 2).
  - The executor's three D5 mutations in `guard-mutations.txt` agree with M1 for the uppercase forms.

Issues:
1. **Misplaced comments after removing the grant lines.** In 7 files the "why" comment for the removed raw `GRANT EXECUTE` line stayed in place. It now sits below the new helper call and directly above an unrelated `helio_privileged` (or sequence) grant, so it reads as explaining the wrong line. This breaks CONTRIBUTING.md "Comments": a comment that no longer matches the code next to it "silently stops being true". Sites:
   - `backend/src/test/scala/com/helio/api/routes/firstrun/FirstRunRoutesFixture.scala:103`
   - `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineApplyProposalSpecBase.scala:151`
   - `backend/src/test/scala/com/helio/api/routes/proposals/ApplyProposalSpecBase.scala:132`
   - `backend/src/test/scala/com/helio/api/routes/proposals/CombinedApplyProposalSpecBase.scala:114`
   - `backend/src/test/scala/com/helio/infrastructure/persistence/sources/ConnectorRepositorySpec.scala:86`
   - `backend/src/test/scala/com/helio/services/workspace/WorkspaceTeardownServiceSpec.scala:128`
   - `backend/src/test/scala/com/helio/infrastructure/persistence/dashboards/DashboardLayoutRepairRlsSpec.scala:65`
2. **The guard fails open on lowercase SQL.** At `RlsTestRoleGrantsGuardSpec.scala:25-26`, `ExecuteGrant` and `TableGrant` are case-sensitive. A lowercase `grant execute ... to helio_app_test` (M3) or `... on all tables in schema public to x` passes unreported. SQL keywords are case-insensitive, and the guard's stated job is to stop a new harness from bypassing the helper.

Everything else meets the standard:
- The helper is small and its role name is validated before it is interpolated.
- The probe's transaction rolls back and restores the connection's autocommit setting.
- No dead code, no inline fully-qualified names, and nothing over-engineered.
- The change preserves behaviour: no harness asserts that a function is refused.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala` or `schemas/**` files changed. The `openspec/specs/**` change is a one-word text correction with no runtime surface, so no servers were started.

### Overall: FAIL

### Change Requests
1. In each of the 7 files listed in Issue 1, move the comment so it sits directly above the `RlsTestRoleGrants.grantAndProve(...)` call it now explains, and reword it to describe that call. Alternatively, delete it, since `RlsTestRoleGrants`'s scaladoc already states the reason. For example, at `DashboardLayoutRepairRlsSpec.scala:65`, the HEL-1898 comment should come before line 64, not after it.
2. In `RlsTestRoleGrantsGuardSpec.scala:25-26`, make `ExecuteGrant` and `TableGrant` case-insensitive by prefixing `(?i)`. Keep the `helio_privileged` comparison exact, or lowercase the parsed roles. Add a unit case, for example `"flag a lowercase raw EXECUTE grant"`, with `grant execute on all functions in schema public to helio_app_test`. That case must be red against the current patterns and green after the fix. Record that red run in `guard-mutations.txt`.

### Non-blocking Suggestions
- The guard covers only `ON ALL TABLES IN SCHEMA public` grants. A per-table `GRANT SELECT ON <table> TO <role>` to a test role would not be detected. None exist today, so a scaladoc line stating this limit is enough.
- The new `import com.helio.testsupport.RlsTestRoleGrants` is placed first in each import block rather than grouped with the other `com.helio.testsupport` imports. This is cosmetic and no rule enforces it.
