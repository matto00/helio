# Changed files

## Backend

- `backend/src/main/resources/db/migration/V176__webhook_row_keys.sql` - key hashes, counters, `source_delivery_ids` with RLS and grant
- `backend/src/main/scala/com/helio/domain/model/RowKey.scala` - the row key, its validation and wire form
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` - `rowKey`, `skipRepeatedDeliveries` on the webhook config
- `backend/src/main/scala/com/helio/domain/engine/RowKeyHash.scala` - a row's key hash
- `backend/src/main/scala/com/helio/domain/engine/RowKeyDecision.scala` - which incoming rows stay and which stored rows go
- `backend/src/main/scala/com/helio/domain/engine/StoredRowsCut.scala` - rows cut from stored text without parsing; the new price
- `backend/src/main/scala/com/helio/domain/connectors/ReadReservations.scala` - `PageHold.tryAdd`, the late claim of the rewrite floor
- `backend/src/main/scala/com/helio/domain/connectors/README.md` - the settings, replays, write cost, key against the dedupe step, reuse by pulled syncs
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala` - config wire shape and codec, `dedupe` status block
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` - formats
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookIngestRoutes.scala` - reads the sender's id header
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRowAppendOps.scala` - the append, moved out and extended (nothing of webhooks in its signature)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookStoreOps.scala` - plan holds key and setting; calls the append
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookModeOps.scala` - the settings write (marker, hashes, ids)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookOps.scala` - status counts; arming takes the source lock
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala` - mixes in the append trait
- `backend/src/main/scala/com/helio/services/sources/WebhookConfigEdit.scala` - the webhook config edit, moved out of `SourceConfigEditService`
- `backend/src/main/scala/com/helio/services/sources/WebhookSettingsPatch.scala` - the parsed patch laid over the stored config
- `backend/src/main/scala/com/helio/services/sources/WebhookSettingsWrite.scala` - price, hash, write, three tries
- `backend/src/main/scala/com/helio/services/sources/WebhookSyncModeSwitch.scala` - deleted, replaced by the settings write
- `backend/src/main/scala/com/helio/services/sources/WebhookDeliveryId.scala` - where a sender's id is, and its hash
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestService.scala` - hashes and id per delivery, the 56 MiB reservation floor
- `backend/src/main/scala/com/helio/services/sources/WebhookSignedIngestService.scala` - passes the sender's id through
- `backend/src/main/scala/com/helio/services/sources/signing/WebhookSignatureScheme.scala` - GitHub's id header
- `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala` - row hashes from the text read back; the body's top-level `id`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestTokenService.scala` - status `dedupe`
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala` - delegates the webhook edit

## Backend tests

- `backend/src/test/scala/com/helio/api/routes/sources/WebhookDedupeCapacitySpec.scala` - the reservation, the busy answer, what a source without a key or with "first" pays
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookDedupeRaceSpec.scala` - deliveries at once, settings changed during a delivery, arming
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookDedupeSchemaSeamSpec.scala` - answers against the schemas
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRepeatDeliverySpec.scala` - repeats of an own system
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRepeatSignedSpec.scala` - repeats of GitHub and Stripe
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRowKeyEditSpec.scala` - setting, changing and removing the settings
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRowKeySpec.scala` - first and newest, cap, columns
- `backend/src/test/scala/com/helio/domain/engine/RowKeyDecisionSpec.scala` - the decision
- `backend/src/test/scala/com/helio/domain/engine/RowKeyHashSpec.scala` - key equality against the dedupe step
- `backend/src/test/scala/com/helio/domain/engine/StoredRowsCutSpec.scala` - the cut text and its price
- `backend/src/test/scala/com/helio/domain/model/RowKeySpec.scala` - validation
- `backend/src/test/scala/com/helio/infrastructure/persistence/V176WebhookRowKeysNonSuperuserSpec.scala` - the migration and RLS under the real roles
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala` - lists the new table
- `backend/src/test/scala/com/helio/infrastructure/persistence/V172IncrementalSyncNonSuperuserSpec.scala` - lists the new column
- `backend/src/test/scala/com/helio/services/sources/StoredSchemaReadSiteSpec.scala` - read sites that moved
- `backend/src/test/scala/com/helio/testkit/EmptyClusterList.scala` - gains the V176 spec
- `backend/src/test/scala/com/helio/testsupport/WebhookDedupeFixture.scala` - fixture

## Frontend

- `frontend/src/features/sources/types/webhookSourceConfig.ts` - settings and `dedupe` status types; the old repeat note moved out
- `frontend/src/features/sources/types/webhookRepeatText.ts` - design D11's table of what a repeat does
- `frontend/src/features/sources/types/webhookRepeatText.test.ts` - every row of it
- `frontend/src/features/sources/types/webhookRowKey.ts` - key columns as typed, one per line; the example key column under the source's row path
- `frontend/src/features/sources/services/dataSourceServiceWebhook.ts` - settings on create; `saveWebhookDedupeSettings`
- `frontend/src/features/sources/ui/webhook/DedupeFields.tsx` - key columns, row to keep, skip toggle
- `frontend/src/features/sources/ui/webhook/DedupeFields.css` - their layout
- `frontend/src/features/sources/ui/webhook/WebhookDuplicatesPanel.tsx` - the page's "Duplicates" group
- `frontend/src/features/sources/ui/webhook/WebhookDuplicatesPanel.test.tsx` - its tests
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.tsx` - wires the group; the token source's "added nothing new"
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.css` - wrapping of long key names
- `frontend/src/features/sources/ui/webhook/SignedDeliveryDetails.tsx` - "Received, nothing new to add"
- `frontend/src/features/sources/ui/webhook/WebhookStoredRowsPanel.tsx` - repeat text; the switch says the settings go
- `frontend/src/features/sources/ui/webhook/exampleRequest.ts` - the `Idempotency-Key` line
- `frontend/src/features/sources/ui/webhook/signingServices.ts` - `repeatNote` removed
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx` - the fields while rows are added
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.dedupe.test.tsx` - its tests
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` - passes the settings

## Contracts and docs

- `schemas/sources/webhook-source-response.schema.json` - `rowKey`, `skipRepeatedDeliveries`
- `schemas/sources/patch-data-source-request.schema.json` - the same in the config patch
- `schemas/sources/webhook-token-status-response.schema.json` - the `dedupe` block
- `.claude/skills/helio-api-contract/SKILL.md` - settings, answers, write cost
- `docs/feature-flags.md` - what must be settled before `webhookSource` goes on
- `docs/secrets-inventory.md` - what an ingest token can do
- `docs/user-reference-inventory.md` - the new table
- `docs/dev-data-teardown.md` - what goes with a source
