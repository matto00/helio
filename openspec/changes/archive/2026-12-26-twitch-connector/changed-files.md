Base: aa1568811. All paths relative to the worktree.

## Exact path list (for the squash guard; each checked against the plan after the last merge)

- `.claude/skills/helio-api-contract/SKILL.md`, `.claude/skills/helio-env-vars/SKILL.md`, `docs/feature-flags.md`, `secrets-inventory.md`, `user-reference-inventory.md`
- `backend/src/main/resources/db/migration/V171__add_twitch_source.sql`
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala`, `ApiRoutesPipelineWiring.scala`, `ApiRoutesTree.scala`, `TwitchWiring.scala`
- `backend/src/main/scala/com/helio/api/protocols/auth/AuthProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`, `DataSourceResponses.scala`, `TwitchSourcePayloads.scala`
- `backend/src/main/scala/com/helio/api/routes/SchemaShells.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourcePreviewRoutes.scala`, `SourceRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/twitch/TwitchOAuthRoutes.scala`
- `backend/src/main/scala/com/helio/app/FeatureFlagWiring.scala`, `Main.scala`, `TwitchTokenValidationActor.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthType.scala`, `ConnectorBrandRegistry.scala`, `ConnectorRegistry.scala`, `README.md`, `TwitchConnectorDriver.scala`, `TwitchMessages.scala`, `TwitchReplies.scala`
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`, `InProcessPipelineEngine.scala`, `PipelineCostEstimator.scala`, `SourceReadLimits.scala`
- `backend/src/main/scala/com/helio/domain/features/FeatureFlagResolver.scala`, `FeatureFlags.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala`, `DataSourceColumns.scala`, `SourceConfigs.scala`, `TwitchDataset.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/OAuthGrantStateStore.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/googlesheets/GoogleSheetsGrantStateRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala`, `DataSourceWriteOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/twitch/TwitchGrantRepository.scala`
- `backend/src/main/scala/com/helio/services/SourceReadRefusal.scala`
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetPreviewSourceProjection.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala`
- `backend/src/main/scala/com/helio/services/sources/DataSourceService.scala`, `SourceConfigEditService.scala`, `SourceRefreshPreviewOps.scala`, `SourceSampleService.scala`, `SourceService.scala`, `SourceTwitchOps.scala`
- `backend/src/main/scala/com/helio/services/twitch/TwitchGrantService.scala`, `TwitchHttp.scala`, `TwitchSettings.scala`, `TwitchTokenClient.scala`, `TwitchTokenProvider.scala`, `TwitchValidationPass.scala`
- `backend/src/test/scala/com/helio/api/protocols/sources/TwitchWireSeamSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/FeatureFlagPayloadConsistencySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/twitch/TwitchAccountDeletionSpec.scala`, `TwitchConnectSpec.scala`, `TwitchHostileTextSpec.scala`, `TwitchMessageSurfaceSpec.scala`, `TwitchSourceSpec.scala`, `TwitchTokenLeakSpec.scala`
- `backend/src/test/scala/com/helio/app/TwitchTokenValidationActorSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorBrandRegistrySpec.scala`, `ConnectorRegistrySpec.scala`, `TwitchBrandSpec.scala`, `TwitchMessagesSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`, `V171TwitchGrantNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/services/twitch/TwitchRaceSpec.scala`, `TwitchRefreshSpec.scala`, `TwitchValidationSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala`
- `backend/src/test/scala/com/helio/testsupport/twitch/FakeTwitch.scala`, `TwitchFixture.scala`
- `e2e/hel2181-add-source-brand-tiles.spec.ts`, `hel2216-feature-flag-sheets-tile.spec.ts`, `hel2257-twitch-source.spec.ts`
- `frontend/src/features/connectors/brandIcons.tsx`, `connectorBrands.test.ts`, `connectorBrands.ts`
- `frontend/src/features/sources/googleSheets/GoogleSheetsGrantPanel.tsx`, `GoogleSheetsSourceForm.tsx`, `googleSheetsReturnState.ts`, `useGoogleSheetsGrant.ts`, `useOAuthReturn.ts`
- `frontend/src/features/sources/hooks/useSourcePreview.ts`
- `frontend/src/features/sources/oauthGrant/OAuthGrantPanel.tsx`, `returnRecord.ts`, `useOAuthGrant.ts`
- `frontend/src/features/sources/services/dataSourceService.ts`, `dataSourceServiceTwitch.ts`
- `frontend/src/features/sources/state/addSourceReopen.ts`
- `frontend/src/features/sources/twitch/TwitchSourceForm.css`, `TwitchSourceForm.test.tsx`, `TwitchSourceForm.tsx`, `externalRedirect.ts`, `twitchDatasets.ts`, `twitchGrantService.ts`, `twitchReturnLanding.test.tsx`, `twitchReturnState.ts`, `twitchSeam.test.ts`
- `frontend/src/features/sources/types/dataSource.ts`, `twitchSourceConfig.ts`
- `frontend/src/features/sources/ui/AddSourceModalTypes.ts`, `SourceBrandPicker.test.tsx`, `SourceDetailPanel.tsx`, `SourceListTable.tsx`, `brandForms.ts`
- `frontend/src/features/sources/utils/labelForKind.ts`
- `frontend/src/shared/session/sessionStorageAllowlist.ts`
- `frontend/src/store/store.ts`
- `schemas/auth/twitch-grant-status-response.schema.json`, `twitch-oauth-start-response.schema.json`
- `schemas/sources/data-source.schema.json`, `twitch-source-response.schema.json`
- `scripts/check-schema-drift/case-classes.mjs`
- `scripts/e2e-backend.sh`
- `shared-test-fixtures/connector-brands/brands.json`
- `shared-test-fixtures/feature-flags/me-all-free.json`, `me-all-owner.json`, `me-off-free.json`, `me-off-owner.json`, `me-ownerOnly-free.json`, `me-ownerOnly-owner.json`
- `shared-test-fixtures/twitch/wire.json`

## Backend: grant

- `backend/src/main/resources/db/migration/V171__add_twitch_source.sql` — grant tables, RLS, privileged GRANT, source type check
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/OAuthGrantStateStore.scala` — shared state store
- `backend/src/main/scala/com/helio/infrastructure/persistence/googlesheets/GoogleSheetsGrantStateRepository.scala` — thin class over it
- `backend/src/main/scala/com/helio/infrastructure/persistence/twitch/TwitchGrantRepository.scala` — grant, lease and validation claim SQL
- `backend/src/main/scala/com/helio/services/twitch/TwitchHttp.scala` — the one sender, over `PinnedExchange`
- `backend/src/main/scala/com/helio/services/twitch/TwitchTokenClient.scala` — exchange, refresh, validate, revoke
- `backend/src/main/scala/com/helio/services/twitch/TwitchTokenProvider.scala` — single-flight refresh and on-read validation
- `backend/src/main/scala/com/helio/services/twitch/TwitchValidationPass.scala` — background pass
- `backend/src/main/scala/com/helio/services/twitch/TwitchGrantService.scala` — consent flow and disconnect
- `backend/src/main/scala/com/helio/services/twitch/TwitchSettings.scala` — optional settings
- `backend/src/main/scala/com/helio/app/TwitchTokenValidationActor.scala` — timer
- `backend/src/main/scala/com/helio/api/routes/twitch/TwitchOAuthRoutes.scala` — four routes
- `backend/src/main/scala/com/helio/api/TwitchWiring.scala` — construction
- `backend/src/main/scala/com/helio/api/{ApiRoutes,ApiRoutesPipelineWiring,ApiRoutesTree}.scala`, `app/Main.scala` — wiring
- `backend/src/main/scala/com/helio/api/protocols/auth/AuthProtocol.scala` — start and status shapes
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala` — `TwitchSourceOff`

## Backend: source kind

- `domain/connectors/{TwitchConnectorDriver,TwitchReplies,TwitchMessages}.scala` — reads, dataset rows, texts
- `domain/model/{TwitchDataset,DataSource,DataSourceColumns,SourceConfigs}.scala` — kind and datasets
- `services/sources/SourceTwitchOps.scala` — create, refresh, preview; infer and test refused
- `services/sources/{SourceService,SourceRefreshPreviewOps,SourceSampleService,SourceConfigEditService,DataSourceService}.scala` — kind arms
- `api/protocols/sources/{TwitchSourcePayloads,DataSourceProtocol,DataSourceResponses}.scala`, `api/routes/SchemaShells.scala`, `api/routes/sources/{SourceRoutes,SourcePreviewRoutes}.scala` — wire and dispatch
- `infrastructure/persistence/sources/{DataSourceRepository,DataSourceWriteOps}.scala` — codec arms
- `domain/engine/{EngineSourceLoadOps,InProcessPipelineEngine,PipelineCostEstimator,SourceReadLimits}.scala`, `services/pipelines/PipelineRunService.scala`, `services/patchsets/PatchSetPreviewSourceProjection.scala`, `services/SourceReadRefusal.scala` — engine arms and statuses
- `domain/features/{FeatureFlags,FeatureFlagResolver}.scala`, `app/FeatureFlagWiring.scala` — flag and readiness
- `domain/connectors/{ConnectorRegistry,ConnectorBrandRegistry,ConnectorAuthType}.scala`, `README.md` — registry, brand, narrowed provider rule

(Backend paths in this section are under `backend/src/main/scala/com/helio/`.)

## Frontend

- `frontend/src/features/sources/oauthGrant/{useOAuthGrant.ts,OAuthGrantPanel.tsx,returnRecord.ts}` — extracted from Sheets
- `frontend/src/features/sources/googleSheets/{useGoogleSheetsGrant.ts,GoogleSheetsGrantPanel.tsx,googleSheetsReturnState.ts,useOAuthReturn.ts,GoogleSheetsSourceForm.tsx}` — on the shared pieces; the landing also handles `?twitch=`
- `frontend/src/features/sources/twitch/{TwitchSourceForm.tsx,TwitchSourceForm.css,twitchGrantService.ts,twitchReturnState.ts,twitchDatasets.ts,externalRedirect.ts}` — new
- `frontend/src/features/sources/{services/dataSourceServiceTwitch.ts,services/dataSourceService.ts,types/twitchSourceConfig.ts,types/dataSource.ts,state/addSourceReopen.ts,utils/labelForKind.ts}` — service and types
- `frontend/src/features/sources/ui/{brandForms.ts,AddSourceModalTypes.ts,SourceDetailPanel.tsx,SourceListTable.tsx}` — form, list and detail (the panel's duplicate `labelForKind` removed)
- `frontend/src/features/connectors/{brandIcons.tsx,connectorBrands.ts}`, `shared/session/sessionStorageAllowlist.ts`, `store/store.ts` — icon and sign-out reset

## Evaluation 1 (74a0ff7c3) and the main merge (a6f8fa213)

- `services/twitch/TwitchTokenProvider.scala` — a waiter fails only when its lease was cleared; a vanished credential row re-reads the grant
- `infrastructure/persistence/twitch/TwitchGrantRepository.scala` — `prepareRefreshed` plus a `storeRefreshed` that recognises its own write
- `domain/connectors/TwitchMessages.scala` — "1 second"
- `frontend/src/features/sources/{oauthGrant/OAuthGrantPanel.tsx,twitch/TwitchSourceForm.tsx}` — "Reconnect Twitch"
- `frontend/src/features/sources/hooks/useSourcePreview.ts` (from HEL-587), `ui/SourceDetailPanel.tsx` — merge: the twitch preview branch moved into the hook
- `backend/src/test/**` — `TwitchRaceSpec`, `TwitchMessagesSpec`, `TwitchTokenValidationActorSpec`; Pekko DEBUG in the leak spec
- `design.md` D5 step 4; `docs/feature-flags.md` and the env-vars skill flag strings

## After evaluation 2: HEL-2265 merged (0c10536f3), then a1ae3a26b

- `backend/src/test/scala/com/helio/api/routes/twitch/TwitchAccountDeletionSpec.scala` — task 5.12
- `frontend/src/features/sources/twitch/TwitchSourceForm.tsx` — the privacy note promises deletion with the whole pipeline only
- `docs/feature-flags.md`, `domain/features/FeatureFlags.scala` (comment), `design.md` D8/D9/Risks, `proposal.md`, `tasks.md`, the source-connector spec delta — HEL-2265 is on main; HEL-2272 is the open limit
- Task 6.2 is still open: HEL-604 was not on main.

## Run 4: main merged (HEL-604 and others)

- Every source-kind list: `webhook` kept, `twitch` after it (and before `google_sheets`)
- `domain/connectors/TwitchReplies.scala` — unstorable characters replaced; counts and times validated
- `infrastructure/persistence/auth/OAuthGrantStateStore.scala` — the two verifier statements run as plain JDBC, so Slick never logs one
- `backend/src/main/resources/logback.xml` — back to main's (the `slick` pin blanked the statement lines HEL-604's specs read)
- `TwitchHostileTextSpec` (new), `TwitchTokenLeakSpec` (Slick positive control), `V171TwitchGrantNonSuperuserSpec` (order and type list), `TwitchFixture`
- Spec deltas `connector-registry` (task 6.2), `connector-brands`, `twitch-source-connector`; `design.md` D2; `docs/feature-flags.md` (HEL-562)

## Run 5: CI fix on PR #1592

CI's `selftest:dev-data` needs a seed row in every user-owned table; V171 added two. The teardown command finds tables from the foreign keys,
so only the self-test's seeds changed.

- `scripts/dev-data/selftest/seeds.mjs` — seeds `twitch_grant_states`, and `twitch_grants` with its own two `connector_credentials` rows
- `openspec/changes/archive/2026-12-26-twitch-connector/changed-files.md` — this note

## Run 6: main merged (v0.10.7; HEL-2274, 2286, 2268, 2270)

- `backend/src/main/scala/com/helio/domain/connectors/TwitchReplies.scala` — `storableText` now comes from `domain/model/StorableJson`
- `docs/feature-flags.md` — HEL-2283 added as a condition before `twitchSource` goes on for users
- `openspec/changes/archive/2026-12-26-twitch-connector/changed-files.md` — this note

No new source-kind, user-table or flag list on main needed Twitch added. `TwitchConfigCodec` keeps a plain `JsonParser`, as the
other kinds' codecs under `api/protocols` do on main; the `StoredJson` guard covers `infrastructure/persistence` only.

## Contracts, tests, docs

- `schemas/auth/twitch-*.schema.json`, `schemas/sources/{twitch-source-response,data-source}.schema.json`, `scripts/check-schema-drift/case-classes.mjs`
- `scripts/e2e-backend.sh` — `twitchSource=owner` and placeholder `TWITCH_*`
- `shared-test-fixtures/{twitch/wire.json,connector-brands/brands.json,feature-flags/me-*.json}`
- `backend/src/test/**` — Twitch fake, fixture and specs; kind, brand, flag-map, RLS guard lists
- `frontend/src/**/*.test.ts(x)` — Twitch form, seam and landing; tile lists
- `e2e/{hel2257-twitch-source,hel2181-add-source-brand-tiles,hel2216-feature-flag-sheets-tile}.spec.ts`
- `docs/{feature-flags,secrets-inventory,user-reference-inventory}.md`, `.claude/skills/{helio-api-contract,helio-env-vars}/SKILL.md`
