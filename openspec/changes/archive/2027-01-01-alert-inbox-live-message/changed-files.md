# HEL-517 changed files

## Backend
- `backend/src/main/resources/db/migration/V181__alert_inbox_entries.sql` - new table, partial indexes, forced RLS, grant
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertEventRepository.scala` - `FiringOutcome`, per-rule lock with `lock_timeout`, inbox entry in the event's transaction
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertInboxEntries.scala` - the in-transaction record action
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertInboxRepository.scala` - status, list, announce, read, read-all, dismiss
- `backend/src/main/scala/com/helio/services/alerts/AlertEvaluationService.scala` - tells delivery once per new firing
- `backend/src/main/scala/com/helio/services/alerts/AlertInboxService.scala` - input checks, cursor, claim summary
- `backend/src/main/scala/com/helio/services/alerts/delivery/AlertDeliveryChannel.scala` - notification and channel trait
- `backend/src/main/scala/com/helio/services/alerts/delivery/AlertDeliveryDispatcher.scala` - detached delivery, three tries
- `backend/src/main/scala/com/helio/services/alerts/delivery/README.md` - what the folder holds
- `backend/src/main/scala/com/helio/api/protocols/alerts/AlertInboxProtocol.scala` - wire types
- `backend/src/main/scala/com/helio/api/routes/alerts/AlertInboxRoutes.scala` - `/api/alert-inbox`
- `backend/src/main/scala/com/helio/api/routes/alerts/AlertRouteGroup.scala` - mounts the three alert route families
- `backend/src/main/scala/com/helio/api/JsonProtocols.scala` - mixes in the new protocol
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala` - engine gets a dispatcher with no channel
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` - inbox service
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala` - one line for the alert route group
- `backend/src/main/scala/com/helio/services/security/CspRoutePatterns.scala` - `/alerts`

## Backend tests
- `backend/src/test/scala/com/helio/services/alerts/AlertInboxDeliverySpec.scala` - entry certainty, lock, dispatcher
- `backend/src/test/scala/com/helio/api/routes/alerts/AlertInboxRoutesSpec.scala` - routes under an RLS role, seam fixtures
- `backend/src/test/scala/com/helio/infrastructure/persistence/V181AlertInboxNonSuperuserSpec.scala` - migration, RLS, query plan
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala` - lists the table
- `backend/src/test/scala/com/helio/testkit/EmptyClusterList.scala` - lists the migration spec
- `backend/src/test/scala/com/helio/infrastructure/persistence/alerts/AlertEventRepositorySpec.scala` - new upsert return type
- `backend/src/test/scala/com/helio/infrastructure/persistence/alerts/AlertEventRepositoryOwnerScopingSpec.scala` - new upsert return type
- `backend/src/test/scala/com/helio/infrastructure/persistence/alerts/AlertEventRepositorySupport.scala` - `awaitEvent`
- `backend/src/test/scala/com/helio/api/routes/alerts/AlertEventRoutesSpec.scala` - new upsert return type
- `backend/src/test/scala/com/helio/services/alerts/AlertEventServiceSpec.scala` - new upsert return type
- `backend/src/test/scala/com/helio/services/pipelines/LateRunWritesGuardSpec.scala` - new upsert return type

## Frontend
- `frontend/src/features/alerts/README.md` - what the feature holds
- `frontend/src/features/alerts/types/alert.ts` - wire types
- `frontend/src/features/alerts/services/alertsService.ts` - API calls
- `frontend/src/features/alerts/state/alertInboxSlice.ts` - count, list, actions
- `frontend/src/features/alerts/hooks/useAlertInboxMonitor.ts` - background check and message
- `frontend/src/features/alerts/ui/AlertsPage.tsx` - the page
- `frontend/src/features/alerts/ui/AlertsPage.css` - its layout
- `frontend/src/features/alerts/ui/AlertRow.tsx` - one entry
- `frontend/src/features/alerts/ui/UnreadCount.tsx` - the count pill
- `frontend/src/features/alerts/ui/UnreadCount.css` - its neutral style
- `frontend/src/features/alerts/ui/alertsLabel.ts` - accessible name
- `frontend/src/services/runFinished.ts` - "a run ended" emitter
- `frontend/src/features/panels/services/pipelineRunFanout.ts` - feeds it
- `frontend/src/features/pipelines/hooks/usePipelineRunEvents.ts` - feeds it
- `frontend/src/app/useAppShellLifecycle.ts` - mounts the monitor
- `frontend/src/app/AppRoutes.tsx` - `/alerts`
- `frontend/src/app/shell/AppRail.tsx` - bell
- `frontend/src/app/shell/AppRail.css` - pill position
- `frontend/src/shared/chrome/BottomNav.tsx` - count on Me
- `frontend/src/shared/chrome/BottomNav.css` - pill position
- `frontend/src/shared/chrome/navDestinations.ts` - `/alerts` belongs to Me
- `frontend/src/shared/chrome/sections.ts` - registry entry
- `frontend/src/features/auth/ui/UserMenu.tsx` - phone Alerts row
- `frontend/src/features/auth/ui/UserMenu.css` - its count
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` - the emitter's subscriber set
- `frontend/src/store/store.ts` - slice

## Frontend tests
- `frontend/src/features/alerts/hooks/useAlertInboxMonitor.test.tsx` - new
- `frontend/src/features/alerts/services/alertsService.test.ts` - new, shared fixtures
- `frontend/src/features/alerts/ui/AlertsPage.test.tsx` - new
- `frontend/src/features/alerts/ui/AlertsPage.css.test.ts` - 44 px touch targets of the buttons and the rule link
- `frontend/src/services/runFinished.test.ts` - new
- `frontend/src/features/panels/services/pipelineRunFanout.runFinished.test.ts` - new
- `frontend/src/app/shell/AppRail.test.tsx` - bell and count
- `frontend/src/shared/chrome/BottomNav.test.tsx` - count and menu row
- `frontend/src/shared/chrome/navDestinations.test.ts` - Me prefixes
- `frontend/src/shared/chrome/sections.test.ts` - registry
- `frontend/src/shared/session/signOutReset.slices.test.ts` - seeds the new slice
- `frontend/src/test/renderWithStore.tsx` - slice
- `frontend/src/app/test/AppFixtures.tsx` - slice and status stub
- `frontend/src/app/test/AppMockFactories.tsx` - alerts service mock
- `frontend/src/app/AppShell.dashboardMetaRow.test.tsx` - slice and mock
- `frontend/src/app/AppShell.rail.test.tsx` - slice and mock
- `frontend/src/app/AppShell.tabsHydration.test.tsx` - mock
- `frontend/src/app/ShareDialogFocusRestore.test.tsx` - slice and mock

## Browser test support (no new browser test)
- `e2e/support/backgroundReads.ts` - recognises the background count read
- `e2e/support/apiRequestCounter.ts` - counts it apart, limit 110 on the sum
- `scripts/e2e-background-reads.test.js` - jest test of the counter
- `e2e/support/hel1631-draft-mode.ts` - recorder leaves it out
- `e2e/support/hel1632-live-output.ts` - recorder leaves it out
- `e2e/support/hel1684-draft-structural/base.ts` - recorder leaves it out
- `e2e/support/hel1733-draft-outputs-shapes/base.ts` - recorder leaves it out
- `e2e/hel1578-home-changed-dot.spec.ts` - path list leaves it out
- `e2e/hel1566-chart-entrance.spec.ts` - sum check
- `e2e/hel1579-pipeline-spine-layout-layout-and-accent.spec.ts` - sum check
- `e2e/hel1579-pipeline-spine-layout-selection-and-sweep.spec.ts` - sum check
- `e2e/hel1585-document-never-scrolls-route-tour.spec.ts` - sum check
- `e2e/hel1631-draft-mode-burst-discard-save.spec.ts` - sum check
- `e2e/hel1631-draft-mode-server-step-and-navigation.spec.ts` - sum check
- `e2e/hel1632-live-output-baseline-burst-and-stale.spec.ts` - sum check
- `e2e/hel1632-live-output-server-step-and-screenshots.spec.ts` - sum check
- `e2e/hel2269-run-while-stream-opens.spec.ts` - sum check
- `e2e/support/formStackFixture.ts` - sum check
- `e2e/support/modalScrollExtent/measure.ts` - sum check
- `e2e/support/hel1583-glass-nav/menus.ts` - Alerts in the Me menu
- `e2e/support/hel1585-document-never-scrolls.ts` - `/alerts` in the route list

## Contract, docs and tools
- `schemas/alerts/alert-inbox-status-response.schema.json` - wire shape
- `schemas/alerts/alert-inbox-list-response.schema.json` - wire shape
- `schemas/alerts/alert-inbox-item-response.schema.json` - wire shape
- `schemas/alerts/alert-inbox-output-response.schema.json` - wire shape
- `schemas/alerts/alert-inbox-announce-response.schema.json` - wire shape
- `schemas/alerts/alert-inbox-announce-request.schema.json` - wire shape
- `schemas/alerts/alert-inbox-read-all-request.schema.json` - wire shape
- `shared-test-fixtures/alert-inbox/status.json` - seam fixture
- `shared-test-fixtures/alert-inbox/list.json` - seam fixture
- `shared-test-fixtures/alert-inbox/announce.json` - seam fixture
- `shared-test-fixtures/csp-reports/route-patterns.json` - `/alerts`
- `.claude/skills/helio-api-contract/SKILL.md` - endpoints
- `DESIGN.md` - rail order, count colour, Me menu
- `docs/user-reference-inventory.md` - the table's user reference
- `docs/dev-data-teardown.md` - entries go with a pipeline
- `scripts/dev-data/target.cjs` - a pipeline delete may reach the table
- `scripts/dev-data/selftest/seeds.mjs` - seeds a row
- `scripts/dev-data/selftest/cases-delete.mjs` - asserts it goes
- `openspec/changes/alert-inbox-live-message/` - the change itself
