# Files modified (HEL-1898)

- `backend/src/main/resources/db/migration/V150__dashboard_write_access_fn.sql` — SECURITY DEFINER plpgsql `helio_dashboard_write_access` (plpgsql, not sql: a SQL body is planned at CREATE under FORCE RLS and fails 42501 for a non-superuser; found by the V150 non-superuser spec), V129/V137 ACL and owner bracket
- `backend/src/main/scala/com/helio/app/Main.scala` — pass `Enforced` to `DataSourceRepository` explicitly
- `backend/src/main/scala/com/helio/infrastructure/persistence/dashboards/DashboardFieldWriteOps.scala` — `writeFields(actor, site)`, guard first per attempt, `AccessRefused` recovered outside the transaction
- `backend/src/main/scala/com/helio/infrastructure/persistence/dashboards/DashboardWriteAccess.scala` — `currentActionDefiner` / `requireActionDefiner`
- `backend/src/main/scala/com/helio/infrastructure/persistence/dashboards/DashboardWriteGuard.scala` — three new sites; `Enforced` dispatches per site (six HEL-1889 sites unchanged, new sites use the definer)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala` — guard constructor param, `writeCheck`, guard after `lockSource`, `FormRowBuildFailure.AccessRefused`
- `backend/src/main/scala/com/helio/services/dashboards/DashboardService.scala` — thread `user` into `applyUpdate`
- `backend/src/main/scala/com/helio/services/dashboards/DashboardWrites.scala` — thread `user`, map `AccessRefused`
- `backend/src/main/scala/com/helio/services/panels/AutoLayoutService.scala` — pass actor/site, map `AccessRefused`
- `backend/src/main/scala/com/helio/services/panels/PanelFormFileSubmission.scala` — pass `panel.dashboardId` to `appendFormRow`
- `backend/src/main/scala/com/helio/services/panels/PanelService.scala` — pass `panel.dashboardId` to `appendFormRow`
- `backend/src/main/scala/com/helio/services/sources/DataSourceService.scala` — `appendFormRow(dashboardId)`, map `AccessRefused`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V150DashboardWriteAccessMigrationSpec.scala` — new: V150 applied as a non-superuser NOBYPASSRLS role, function called under a third user's context (constraint C1)
- `backend/src/test/scala/com/helio/infrastructure/persistence/dashboards/DashboardLayoutRepairRlsSpec.scala` — semantics-driven fixture change: `writeFields` actor/site args; harness grants EXECUTE on functions to its stand-in app role (production grants it in V150); assertions unchanged
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/CounterEventRowModelSpec.scala` — semantics-driven fixture change: `writeCheck = None` (not a form submit)
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/DatasetRowSubmitKeyRepositorySpec.scala` — semantics-driven fixture change: `writeCheck = None` (not a form submit)
- `backend/src/test/scala/com/helio/services/dashboards/DashboardServiceLayoutPolicySpec.scala` — semantics-driven fixture change: `writeFields` override signature
- `backend/src/test/scala/com/helio/services/panels/DashboardPatchFormGrantRaceSpec.scala` — new: race specs (revoke, downgrade, public, CAS retry, dashboard delete, keyed resend, file-attached, RLS second editor, patch-set)
- `backend/src/test/scala/com/helio/services/panels/DashboardPatchFormGuardRoutesSpec.scala` — new: GUARDs pinning the non-race answers through the real routes
- `backend/src/test/scala/com/helio/services/panels/DashboardWriteAccessParitySpec.scala` — new: parity of the SQL function and the Scala predicate over six states and three connections
- `backend/src/test/scala/com/helio/services/panels/FormSubmitEditorRlsSpec.scala` — semantics-driven fixture change: `writeCheck = None` (not a form submit)
- `backend/src/test/scala/com/helio/services/panels/PanelFormFileSubmissionFailedAppendSpec.scala` — semantics-driven fixture change: seed dashboard `d-1` owned by the submitter (the append now reads the grant)
- `backend/src/test/scala/com/helio/services/patchsets/PatchSetUndoDatasetLaterWorkSpec.scala` — semantics-driven fixture change: editor grant for `otherUser` on the created dashboard, real dashboard id; assertions unchanged
- `backend/src/test/scala/com/helio/services/sources/DataSourceServiceDeniedPipelinesSpec.scala` — semantics-driven fixture change: seed a dashboard owned by the submitter
- `backend/src/test/scala/com/helio/services/sources/DatasetWriteSubmitLatencySpec.scala` — semantics-driven fixture change: seed a dashboard owned by the submitter
- `backend/src/test/scala/com/helio/testsupport/DashboardFormFixture.scala` — new: form panels, recording file system, submit helpers, D7/D8 write paths
- `backend/src/test/scala/com/helio/testsupport/DashboardGrantFixture.scala` — `stateOf` also reads dashboard name and appearance
- `backend/src/test/scala/com/helio/testsupport/RaceDashboardGuard.scala` — `armSequence` and `firedCount` for the CAS-retry race
- `backend/src/test/scala/com/helio/testsupport/TwoUserRlsApiFixture.scala` — `autoRunDebounceRepoFor` and `fileSystemFor` hooks

No `git commit -n` used.
