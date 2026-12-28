# Changed files

All paths under `backend/src/test/scala/com/helio/` unless stated.

## New (`testkit/`)

- `testkit/PreparedCluster.scala`: build the migrated cluster once per process, refuse an unclean one, copy it
- `testkit/EmptyClusterGuard.scala`: unlisted or stale `startEmpty`, staged migration on a copy, mixed file
- `testkit/EmptyClusterList.scala`: the reviewed files that start an empty cluster, with reasons
- `testkit/EmptyClusterGuardSpec.scala`: planted cases and the tree scan
- `testkit/CatalogDump.scala`: catalog and row dump by name, for the equality spec
- `testkit/PreparedClusterEqualitySpec.scala`: a copy equals a migrated database; planted differences
- `testkit/PreparedClusterIsolationSpec.scala`: nothing passes between classes, both orders
- `testkit/PreparedClusterSpec.scala`: build faults, port retry on a copy, folder deletion

## Modified

- `testkit/VerifiedEmbeddedPostgres.scala`: `start` uses a copy, new `startEmpty`, copy step and delete-on-close in `startWith`
- `testkit/EmbeddedPostgresStartGuard.scala`: the rules cover `startEmpty`; `setLocaleConfig` in `start` is rejected
- `testkit/EmbeddedPostgresStartGuardSpec.scala`: a case for those two rules
- `testkit/VerifiedEmbeddedPostgresSpec.scala`: `startEmpty` (never migrates); one description string
- `CONTRIBUTING.md` (repo root): embedded-postgres paragraphs: corrected count, how the copy works, the trap

## One-word edit: `start(` renamed to `startEmpty(` (not eligible for a copy; see `evidence/census-method.md`)

The exact files are the entries of `testkit/EmptyClusterList.scala`:

- `api/routes/pipelines/PipelineRunCrossInstanceSpec.scala`
- `domain/connectors/`: `SourceRowsSqlSpec`, `SqlConnectDeadlineOpenConnectionSpec`, `SqlConnectionPoolSpec`, `SqlConnectorDriverSpec`, `SqlConnectorEgressGuardSpec`, `SqlConnectorGuardSpec`, `SqlConnectorRebindingSpec`, `SqlConnectorTlsSpec`, `SqlDriverErrorCancelSpec`, `SqlDriverErrorGuardSpec`, `SqlHostSeamCancelSpec`, `SqlReadHeapSpec`, `SqlReadLimitSpec`, `SqlReadShapesSpec`, `SqlStepLimitTlsSpec`, `SqlStepSpecSupport`, `SqlTlsPostgresSpec`, `SyncMarkerRunPathSpec`
- `domain/engine/`: `InProcessPipelineEngineConnectorsSpec`, `SchemaFieldRealDumpInvariantSpec`, `SourceRowsAfterHeapSpec`, `SourceRowsConcurrentHeapSpec`, `SourceRowsWorkloadSpec`, `SqlSourceReadLimitEngineSpec`, `SqlSourceRowCapSpec`
- `domain/model/StorableJsonRoundTripSpec.scala`
- `infrastructure/persistence/`: `FlywayNonSuperuserMigrationSpec`, `FormAndConversationObjectDeletionsMigrationSpec`, `PipelineStepsOpCheckOwnershipRequiredSpec`, `PipelineStepsOpCheckSeededRowsSpec`, `ResourceTagMigrationSpec`, `StoredObjectDeletionsMigrationSpec`, `TriggerSourceMigrationSpec`, `UserTierMigrationSpec`, `V100ZeroRootGuardSupport`, `V119MigrationHarness`, `V133RateWindowCascadeMigrationSpec`, `V137LockPipelinesMigrationSpec`, `V150DashboardWriteAccessMigrationSpec`, `V170WebhookIngestNonSuperuserSpec`, `V171TwitchGrantNonSuperuserSpec`, `V172IncrementalSyncNonSuperuserSpec`, `V173SigningSecretsNonSuperuserSpec`
- `infrastructure/persistence/auth/`: `EmailLinkTokensRlsSpec`, `EmailVerificationMigrationSpec`, `LoginAttemptsGrantsSpec`, `PasswordResetGrantsSpec`
- `infrastructure/persistence/`: `panels/LayoutStripDbSupport`, `pipelines/V94OutputsMigrationFixture`, `sources/DataSourceReferenceGuardSupport`, `telemetry/ProductUsageRepositoryRoleSpec`
- `services/pipelines/`: `Hel1503EditorRunGapsSpec`, `Hel1516GranteeDriftPreviewSpec`, `LegacyOutputConfigKeysParitySpec`, `LegacyOutputFormatParitySpec`, `OutputHistoryRetentionInFlightSpec`, `PipelineRunEditorPersistenceSupport`
- `services/sources/`: `SourceRowsSampleBusySpec`, `SourceSampleServiceSpec`
- `testsupport/ProductTelemetryDbHarness.scala`

## Declaration for `squash-branch.sh`: every file this branch changes outside this change folder

The branch carries two tickets (HEL-2301 and HEL-2299). The sections above say what the HEL-2301 files are for;
`openspec/changes/leaner-browser-tests/changed-files.md` says it for the HEL-2299 files. Listed against `origin/main`
(`c0708b141`), full paths, deleted files included.

### Outside `openspec/changes`

- `.github/workflows/ci.yml`
- `.github/workflows/e2e-slow.yml`
- `CONTRIBUTING.md`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineRunCrossInstanceSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SourceRowsSqlSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectDeadlineOpenConnectionSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectionPoolSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorDriverSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorEgressGuardSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorGuardSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorRebindingSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorTlsSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlDriverErrorCancelSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlDriverErrorGuardSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlHostSeamCancelSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlReadHeapSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlReadLimitSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlReadShapesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepLimitTlsSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepSpecSupport.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SqlTlsPostgresSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SyncMarkerRunPathSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineConnectorsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SchemaFieldRealDumpInvariantSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SourceRowsAfterHeapSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SourceRowsConcurrentHeapSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SourceRowsWorkloadSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SqlSourceReadLimitEngineSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SqlSourceRowCapSpec.scala`
- `backend/src/test/scala/com/helio/domain/model/StorableJsonRoundTripSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/FlywayNonSuperuserMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/FormAndConversationObjectDeletionsMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/PipelineStepsOpCheckOwnershipRequiredSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/PipelineStepsOpCheckSeededRowsSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/ResourceTagMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/StoredObjectDeletionsMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/TriggerSourceMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/UserTierMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V100ZeroRootGuardSupport.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V119MigrationHarness.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V133RateWindowCascadeMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V137LockPipelinesMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V150DashboardWriteAccessMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V170WebhookIngestNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V171TwitchGrantNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V172IncrementalSyncNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V173SigningSecretsNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/auth/EmailLinkTokensRlsSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/auth/EmailVerificationMigrationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/auth/LoginAttemptsGrantsSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/auth/PasswordResetGrantsSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/panels/LayoutStripDbSupport.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/V94OutputsMigrationFixture.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/DataSourceReferenceGuardSupport.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/telemetry/ProductUsageRepositoryRoleSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/Hel1503EditorRunGapsSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/Hel1516GranteeDriftPreviewSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LegacyOutputConfigKeysParitySpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LegacyOutputFormatParitySpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/OutputHistoryRetentionInFlightSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineRunEditorPersistenceSupport.scala`
- `backend/src/test/scala/com/helio/services/sources/SourceRowsSampleBusySpec.scala`
- `backend/src/test/scala/com/helio/services/sources/SourceSampleServiceSpec.scala`
- `backend/src/test/scala/com/helio/testkit/CatalogDump.scala`
- `backend/src/test/scala/com/helio/testkit/EmbeddedPostgresStartGuard.scala`
- `backend/src/test/scala/com/helio/testkit/EmbeddedPostgresStartGuardSpec.scala`
- `backend/src/test/scala/com/helio/testkit/EmptyClusterGuard.scala`
- `backend/src/test/scala/com/helio/testkit/EmptyClusterGuardSpec.scala`
- `backend/src/test/scala/com/helio/testkit/EmptyClusterList.scala`
- `backend/src/test/scala/com/helio/testkit/PreparedCluster.scala`
- `backend/src/test/scala/com/helio/testkit/PreparedClusterEqualitySpec.scala`
- `backend/src/test/scala/com/helio/testkit/PreparedClusterIsolationSpec.scala`
- `backend/src/test/scala/com/helio/testkit/PreparedClusterSpec.scala`
- `backend/src/test/scala/com/helio/testkit/VerifiedEmbeddedPostgres.scala`
- `backend/src/test/scala/com/helio/testkit/VerifiedEmbeddedPostgresSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/ProductTelemetryDbHarness.scala`
- `e2e/README.md`
- `e2e/hel1023-breakpoint-layout-derivation-invalid-states.spec.ts`
- `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts`
- `e2e/hel1398-chart-narrow-footnotes-geometry.spec.ts`
- `e2e/hel1444-footnoted-chart-canvas-widths.spec.ts`
- `e2e/hel1573-motion-primitives-full-subtle.spec.ts`
- `e2e/hel1573-motion-primitives-off-reduce-snap.spec.ts`
- `e2e/hel1579-pipeline-spine-layout-layout-and-accent.spec.ts`
- `e2e/hel1579-pipeline-spine-layout-selection-and-sweep.spec.ts`
- `e2e/hel1582-mobile-pipeline-motion-and-states-sheet-motion-and-probes.spec.ts`
- `e2e/hel1582-sweep-375-c8.spec.ts`
- `e2e/hel1582-sweep-375-maximal.spec.ts`
- `e2e/hel1582-sweep-768.spec.ts`
- `e2e/hel1583-glass-nav-dark.spec.ts`
- `e2e/hel1583-mobile-dashboard.spec.ts`
- `e2e/hel1584-motion-surfaces-surface-matrix.spec.ts`
- `e2e/hel1632-live-output-server-step-and-screenshots.spec.ts`
- `e2e/hel1646-skeleton-refresh-slot.spec.ts`
- `e2e/hel1656-pull-to-refresh-motion-levels-and-screenshots.spec.ts`
- `e2e/hel1665-home-phone-stability-dark-dashboards-first.spec.ts`
- `e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts`
- `e2e/hel1665-home-phone-stability-light-dashboards-first.spec.ts`
- `e2e/hel1668-header-meta.spec.ts`
- `e2e/hel1668-phone-sheet.spec.ts`
- `e2e/hel1668-schema-panel-copy.spec.ts`
- `e2e/hel1734-draft-roots-discard-keep-and-screenshots.spec.ts`
- `e2e/hel1744-insight-panel-author-and-public-viewer.spec.ts`
- `e2e/hel1746-ask-ui-viewer-free-and-errors.spec.ts`
- `e2e/hel1749-home-opening-skeleton-lines.spec.ts`
- `e2e/hel1756-popover-viewport-fit-provenance-popover.spec.ts`
- `e2e/hel1759-popover-keyboard-focus.spec.ts`
- `e2e/hel1875-ai-disclosure.spec.ts`
- `e2e/hel2010-source-warning-spacing.spec.ts`
- `e2e/hel2029-backgrounds-pinned.spec.ts`
- `e2e/hel2029-backgrounds-render.spec.ts`
- `e2e/hel2029-backgrounds-scrolled.spec.ts`
- `e2e/hel2030-home-key-numbers-load.spec.ts`
- `e2e/hel2033-pipeline-resizable-panes-screenshots.spec.ts`
- `e2e/hel2035-resource-folders.spec.ts`
- `e2e/hel2040-assistant-markdown.spec.ts`
- `e2e/hel2042-proposal-review-summary.spec.ts`
- `e2e/hel2043-dashboard-proposal-card.spec.ts`
- `e2e/hel2043-patch-proposal-card.spec.ts`
- `e2e/hel2077-shared-pipeline-lists.spec.ts`
- `e2e/hel2078-desktop-unchanged.spec.ts`
- `e2e/hel2078-folder-header-pinned.spec.ts`
- `e2e/hel2078-overview-widths.spec.ts`
- `e2e/hel2083-image-plates.spec.ts`
- `e2e/hel2083-image-readability.spec.ts`
- `e2e/hel2083-image-tinted-rows.spec.ts`
- `e2e/hel2094-shared-pipelines-palette-recents.spec.ts`
- `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts`
- `e2e/hel2097-move-picker-sheet.spec.ts`
- `e2e/hel2103-gradient-error-banner.spec.ts`
- `e2e/hel2107-folder-header-heights.spec.ts`
- `e2e/hel2269-run-while-stream-opens.spec.ts`
- `e2e/hel514-google-sheets-return.spec.ts`
- `e2e/hel516-palette-quick-create.spec.ts`
- `e2e/shard-weights.tsv`
- `e2e/support/hel1573-motion-primitives.ts`
- `e2e/support/hel1575-dashboard-tabs.ts`
- `e2e/support/hel1582Phone.ts`
- `e2e/support/hel1582Phone/c8.ts`
- `e2e/support/hel1582Phone/floor.ts`
- `e2e/support/hel1582Phone/maximal.ts`
- `e2e/support/hel1582Phone/sweeps.ts`
- `e2e/support/hel1583-glass-nav/describe.ts`
- `e2e/support/hel1583-glass-nav/icon.ts`
- `e2e/support/hel1665-home-phone-stability.ts`
- `e2e/support/hel1684-draft-structural/mode.ts`
- `e2e/support/hel2034-add-source-suite.ts`
- `e2e/support/hel2103-banner.ts`
- `e2e/support/modalScrollExtent/cases.ts`
- `e2e/support/modalScrollExtent/measure.ts`
- `e2e/support/modalScrollExtent/suite.ts`
- `frontend/src/theme/themeSizeParity.css.test.ts`
- `openspec/specs/home-page/spec.md`

### The HEL-2299 change folder

- `openspec/changes/leaner-browser-tests/.openspec.yaml`
- `openspec/changes/leaner-browser-tests/changed-files.md`
- `openspec/changes/leaner-browser-tests/design.md`
- `openspec/changes/leaner-browser-tests/evaluation-1.md`
- `openspec/changes/leaner-browser-tests/evaluation-2.md`
- `openspec/changes/leaner-browser-tests/faults.md`
- `openspec/changes/leaner-browser-tests/ledger.md`
- `openspec/changes/leaner-browser-tests/proposal.md`
- `openspec/changes/leaner-browser-tests/removed-tests.json`
- `openspec/changes/leaner-browser-tests/skeptic-design-1.md`
- `openspec/changes/leaner-browser-tests/skeptic-design-2.md`
- `openspec/changes/leaner-browser-tests/skeptic-design-3.md`
- `openspec/changes/leaner-browser-tests/tasks.md`
- `openspec/changes/leaner-browser-tests/ticket.md`
- `openspec/changes/leaner-browser-tests/timing.md`
