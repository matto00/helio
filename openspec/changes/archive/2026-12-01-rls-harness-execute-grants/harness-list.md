# HEL-1915 harness list (task 1.1)

Re-derived at 043285d28 with
`grep -rln "ON ALL TABLES IN SCHEMA public TO" backend/src/test/scala` (57 files) and a wider scan
`grep -rlE "GRANT .* TO |CREATE ROLE|SET ROLE|NOBYPASSRLS|NOSUPERUSER" backend/src/test/scala` (57 + 56 others,
the others are all excluded below). Per-table grants (`GRANT ... ON <table> TO <role>`) were searched for: the only
hits are `helio_privileged` (ProductUsageRepositoryRoleSpec) and are out of scope.

## Counts before the change

- 57 files grant `ON ALL TABLES IN SCHEMA public` to a test role (59 grant lines to a non-`helio_privileged` role: ApiTokenAuthSpec and others
  once each; AuditEventsAppendOnlySpec re-grants twice inside tests; PatchSetAppliedProposalsRlsSpec and DashboardFolderRlsSpec grant `rls_app, rls_owner` in one statement).
- 22 `GRANT EXECUTE ON ALL FUNCTIONS` lines to a test role (21 in harness files, 1 in `LateFinisherSpecBase`, which borrows `OutputHistoryApiHarness`'s role).
- 8 per-function `GRANT EXECUTE ON FUNCTION` lines to a test role.
- 6 per-function lines to `helio_privileged` (kept, design D4a): PatchSetPreviewServiceSpec, RlsPrivilegedDmlSpec, RlsSharingAwareTablesSpec,
  PipelineSharingAclSpec, AuditEventRepositorySpec, AuditEventsAppendOnlySpec.
- After: 0 raw EXECUTE grants to a test role (the guard enforces it); 60 helper calls in the 57 files: 59 `grantAndProve` and 1 `grantFunctionExecute` (V94, which migrates to V118 only). `RetentionLockGuardSpec` and `OutputHistoryApiHarness` (`roleName`) are included.

## In scope (57 files)

Each line: file, kind, the helper call(s) now in it. Roles interpolated as `roleName` are `helio_app_test_output_history`.

- `com/helio/api/ApiTokenAuthSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/api/routes/assistant/AssistantConversationRoutesFixture.scala` (shared fixture/base) — grantAndProve("helio_app_test")
- `com/helio/api/routes/auth/BetaAccessRoutesSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/api/routes/dashboards/PublicFormSchemaRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/api/routes/firstrun/FirstRunRoutesFixture.scala` (shared fixture/base) — grantAndProve("helio_app_test")
- `com/helio/api/routes/mcp/McpRefreshFamilyRoutesSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/api/routes/pipelines/OutputRoutesSpec.scala` (spec) — grantAndProve("helio_app_test_output_routes")
- `com/helio/api/routes/pipelines/PipelineApplyProposalSpecBase.scala` (shared fixture/base) — grantAndProve("helio_app_test")
- `com/helio/api/routes/proposals/ApplyProposalSpecBase.scala` (shared fixture/base) — grantAndProve("helio_app_test")
- `com/helio/api/routes/proposals/CombinedApplyProposalSpecBase.scala` (shared fixture/base) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/DashboardFolderRlsSpec.scala` (spec) — grantAndProve("rls_app"); grantAndProve("rls_owner")
- `com/helio/infrastructure/persistence/NodePayloadHistoryRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/NodePayloadTrimPurgeLockOrderSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/OutputHistoryRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/OutputInsightRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/PipelineSharingAclSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/PublicPathRlsSmokeSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/RetentionLockGuardSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/RlsOwnerTablesSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/RlsPrivilegedDmlSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/RlsSharingAwareTablesSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/V98PipelineRootsMigrationSpec.scala` (spec) — grantAndProve("hel913_test_role") [migrateToLatest before the grant: V150 present]
- `com/helio/infrastructure/persistence/assistant/AssistantConversationRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/assistant/AssistantDailyUsageRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/audit/AuditEventRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/audit/AuditEventsAppendOnlySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/auth/ConnectorCredentialRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/auth/InviteCodeRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/dashboards/DashboardLayoutRepairRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/pipelines/PipelineAutoRunDebounceRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/pipelines/PipelineRepositoryRunTransactionallyRlsSpec.scala` (spec) — grantAndProve("helio_app_test_runtx_rls")
- `com/helio/infrastructure/persistence/pipelines/PipelineRunGuardRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/pipelines/PipelineRunStepRowCountsRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/pipelines/V94OutputsMigrationSpec.scala` (spec) — grantFunctionExecute("helio_app_test_v94") [target 118: V150 absent, grantFunctionExecute only, no probe]
- `com/helio/infrastructure/persistence/proposals/AuthoringConversationRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/sharing/ShareTokenRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/sources/ConnectorRepositorySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/infrastructure/persistence/sources/DataSourceRepositoryApplyWriteBacksRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/panels/FormSubmitEditorRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetAppliedProposalsRlsSpec.scala` (spec) — grantAndProve("rls_app"); grantAndProve("rls_owner")
- `com/helio/services/patchsets/PatchSetPreviewServiceSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetPreviewWriteParitySpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetUndoBoundOutputPanelsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetUndoDatasetLaterWorkSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetUndoInlineDatasetLaterWorkSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetUndoLaterAlertRulesSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/patchsets/PatchSetUndoLaterOutputsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/pipelines/Hel1661GranteeAnalyzeVerdictSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/pipelines/Hel1799GranteeConciseAnalyzeSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/pipelines/OutputHistoryRetentionPrivilegedSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/pipelines/PipelineRunServiceUpsertSourceRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/pipelines/ProvenanceServiceSpec.scala` (spec) — grantAndProve("helio_app_test_provenance")
- `com/helio/services/pipelines/UpsertTargetWritableRlsSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/services/workspace/WorkspaceTeardownServiceSpec.scala` (spec) — grantAndProve("helio_app_test")
- `com/helio/testsupport/DraftUndoRlsFixture.scala` (shared fixture/base) — grantAndProve("helio_app_test")
- `com/helio/testsupport/OutputHistoryApiHarness.scala` (shared fixture/base) — grantAndProve(roleName)
- `com/helio/testsupport/TwoUserRlsApiFixture.scala` (shared fixture/base) — grantAndProve("helio_app_test")

Shared fixtures/bases (8): AssistantConversationRoutesFixture, FirstRunRoutesFixture, PipelineApplyProposalSpecBase,
ApplyProposalSpecBase, CombinedApplyProposalSpecBase, DraftUndoRlsFixture, OutputHistoryApiHarness, TwoUserRlsApiFixture.
Their subclasses are run (harness-runs.txt: 201 concrete specs = the 49 concrete in-scope specs plus every spec that extends or mixes in a fixture, transitively).

## Excluded (one reason each)

- Migration-as-non-superuser harnesses: they run Flyway AS the non-superuser migrating role (`helio_migration_test`,
  `hel1074_migration_test`, `hel932_migration_test`, `$Role` / `$AppRole` in V119MigrationHarness, StoredObjectDeletionsMigrationSpec,
  FormAndConversationObjectDeletionsMigrationSpec, V133RateWindowCascadeMigrationSpec, LayoutStripDbSupport), so the role IS the migrating role and
  already holds EXECUTE exactly as production does: FlywayNonSuperuserMigrationSpec, V100ZeroRootGuardNonSuperuserSpec, V106DatasetRowsMigrationSpec,
  V114BackfillSignupEventsSpec, V117DeadOutputConfigKeysMigrationSpec, V118LegacyMetricFormatMigrationSpec, V119MigrationHarness (and its
  V119OwnerFkCleanupSpec/V119OwnerFkGuardSpec users), V133RateWindowCascadeMigrationSpec, V137LockPipelinesMigrationSpec,
  V150DashboardWriteAccessMigrationSpec, V96CanonicalizeInferredSchemaTypeMigrationSpec, StoredObjectDeletionsMigrationSpec,
  FormAndConversationObjectDeletionsMigrationSpec, DataSourceReferenceGuardNonSuperuserSpec, ProductUsageRepositoryRoleSpec,
  ProductTelemetryDbHarness, Hel1503EditorRunGapsSpec, Hel1516GranteeDriftPreviewSpec, PipelineRunEditorPersistenceSpec, LayoutStripDbSupport (and the
  V122/V123 strip specs and panels race specs that use it).
- `PipelineStepsOpCheckOwnershipRequiredSpec`: `hel1104_non_owner` owns nothing and is only asked to ALTER a table; no table or function grant exists.
- Specs that only inherit a fixture's role (TwoUserRlsApiFixture, DashboardGrantFixture, DraftSaveApiFixture, ...): covered once by the fixture; not listed
  separately but run (harness-runs.txt).
- Files matching the wide scan only because of `SET ROLE`/`GRANT` text in comments or app-code probes (DbContextSpec, CountingDataSource,
  AutoRunDebounceWriteGenerationGrantsSpec, PipelineRunServiceSpec, LateRunWritesGuardSpec, StoredObjectDeletionServiceSpec,
  FormAndConversationObjectDrainSpec, WorkspaceSharedDashboardsSpec, AskGranteeRlsSpec, DashboardWriteAccessSpec ...): no role is created and no
  table grant issued in the file; fixtures they use are in scope.
- `RlsTestRoleGrants.scala` / `RlsTestRoleGrantsGuardSpec.scala`: the helper and the guard.
- D4 check: no in-scope harness asserts its test role is REFUSED a function (`42501` / `permission denied for function` assertions exist only in
  table/ownership checks), so none was excluded for that reason.
- `InsightRefreshGrantRecheckSpec` (sibling lane HEL-1916) is NOT edited; it was run unchanged as a subclass of InsightRenderFixture.
