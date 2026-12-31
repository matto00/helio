# Changed files

## Backend

- `backend/src/main/scala/com/helio/domain/engine/RowKeyHash.scala` - `ofRows` also answers the key columns a row held a value in (not in skipped rows), from the same pass
- `backend/src/main/scala/com/helio/domain/engine/RowKeyDecision.scala` - `keepAll`: a decision that stores every row, so the hashes are stored
- `backend/src/main/scala/com/helio/domain/model/StoredRows.scala` - `StoredShape.keyColumnsWithValue`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/WebhookShapeCodec.scala` - reads and writes that list; left out while empty
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRowAppendOps.scala` - `AppendPolicy.key`; the state is read once under the lock; nothing is replaced or left out while a column is unseen, whichever row the key keeps
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookStoreOps.scala` - passes the whole row key to the append
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookModeOps.scala` - the settings write stores the list with new hashes and removes it with the key
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookOps.scala` - `IncrementalFacts` carries the names; the status summary statement also reads the config and the list
- `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala` - the names into the delivery's facts
- `backend/src/main/scala/com/helio/services/sources/WebhookSettingsWrite.scala` - gathers the names while hashing stored rows
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestTokenService.scala` - `dedupe.keyColumnsWithoutValue`
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala` - the response field
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` - one format gets one more field
- `schemas/sources/webhook-token-status-response.schema.json` - the field
- `backend/src/main/scala/com/helio/domain/connectors/README.md` - the rule (the file was 420 lines before this change and is 424 now)
- `.claude/skills/helio-api-contract/SKILL.md` - the rule and the field, in one line of the document

## Frontend

- `frontend/src/features/sources/types/webhookKeyColumnNotice.ts` - new: the columns to name, and the texts of `texts.md`
- `frontend/src/features/sources/types/webhookSourceConfig.ts` - the response field
- `frontend/src/features/sources/ui/webhook/WebhookDuplicatesPanel.tsx` - the standing notice in place of the one shown after a save; the repeat sentences
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.tsx` - the "Stored rows" sentence speaks as for no key while nothing is compared

## Tests

- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRowKeySpec.scala` - new cases. CHANGED ON PURPOSE: "rows without a key, and large numbers ... be stored, the former counted" keys on `id` and `data.ref`, and `data.ref` never had a value there, so its last delivery would now be added. It first sends one row with both, then asserts what it did before (large numbers stay apart, `{}` is no value, one replacement); its row counts are one higher
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRowKeyEditSpec.scala` - new cases
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookDedupeRaceSpec.scala` - two new cases
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookDedupeSchemaSeamSpec.scala` - one new case
- `backend/src/test/scala/com/helio/domain/engine/RowKeyHashSpec.scala` - `.keys` for the new return type; one new case
- `backend/src/test/scala/com/helio/testsupport/WebhookDedupeFixture.scala` - `withoutValue`
- `frontend/src/features/sources/types/webhookKeyColumnNotice.test.ts` - new
- `frontend/src/features/sources/ui/webhook/WebhookDuplicatesPanel.test.tsx` - new cases. CHANGED ON PURPOSE: "edits, saves and returns focus, saying what stays" no longer asserts "None of the stored rows has a key. Check the column names.", which is removed (`texts.md`); the new notice has its own cases
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSigningSecretBodySpec.scala` - its own test-only commit (HEL-2337's fourth case, owner's yes): "5,000 chunked bytes" accepts a close with nothing sent, as three cases did, its held-database variant included, and sends chunks and end mark in one write. No other case changed

## The owner's scope note of 2026-12-31 (task 5)

- "Keep the first row" now adds every row too. The `WebhookRowKeySpec` case "be named by a source that keeps the first row, which leaves rows out as before" is CHANGED ON PURPOSE into "be named, and every row added by a source that keeps the first"; two more cases follow it. In the jest files the "first" rows of the text table and the sentences for "first" are changed to the approved texts.
- Task 3.6, `evidence/mutation-10-11-names-in-the-plan-and-first-adds.txt` (mutation 11) and `evidence/mutation-12-13-page-unfiltered-list-and-first-added-twice.txt` (mutation 13) belong to the state BEFORE the scope note: 11 and 13 mutate towards what is now the rule, and prove nothing against it. Mutations 10 and 12 in the same files still hold.
- Proof of the new state: `evidence/red-first-row-backend.txt`, `evidence/red-first-row-frontend.txt`, mutations 14 and 15, and the raw probe run of the fourth case, `.concertino/runs/HEL-2320/evidence/fourth-case-probe-run-1.txt` in the main checkout (2 MB, so not committed; taken with a temporary `println` in the spec, removed before the commit).

## Planning and evidence

- `openspec/changes/name-empty-webhook-key-columns/proposal.md`
- `openspec/changes/name-empty-webhook-key-columns/design.md`
- `openspec/changes/name-empty-webhook-key-columns/tasks.md`
- `openspec/changes/name-empty-webhook-key-columns/texts.md`
- `openspec/changes/name-empty-webhook-key-columns/ticket.md`
- `openspec/changes/name-empty-webhook-key-columns/workflow-state.md`
- `openspec/changes/name-empty-webhook-key-columns/skeptic-design-1.md`
- `openspec/changes/name-empty-webhook-key-columns/skeptic-design-2.md`
- `openspec/changes/name-empty-webhook-key-columns/specs/incremental-append-dedupe/spec.md`
- `openspec/changes/name-empty-webhook-key-columns/skeptic-design-3.md`
- `openspec/changes/name-empty-webhook-key-columns/skeptic-design-4.md`
- `openspec/changes/name-empty-webhook-key-columns/evaluation-1.md`
- `openspec/changes/name-empty-webhook-key-columns/evidence/red-first-row-backend.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/red-first-row-frontend.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-14-first-never-leaves-out.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-15-first-decision-without-this-delivery.txt`
- `openspec/changes/name-empty-webhook-key-columns/measurements.md`
- `openspec/changes/name-empty-webhook-key-columns/changed-files.md`
- `openspec/changes/name-empty-webhook-key-columns/evidence/red-backend.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/red-frontend.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-1-decision-without-this-delivery.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-2-stored-names-ignored.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-3-settings-write-without-names.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-4-state-read-before-the-lock.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-5-removal-keeps-the-names.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-6-list-filtered-by-the-earlier-read.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-7-skipped-rows-counted.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-8-9-empty-source-listed-and-hashes-not-stored.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-10-11-names-in-the-plan-and-first-adds.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/mutation-12-13-page-unfiltered-list-and-first-added-twice.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/measure-before-2.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/measure-after-2.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/measure-before-5.txt`
- `openspec/changes/name-empty-webhook-key-columns/evidence/measure-after-5.txt`
- `openspec/changes/name-empty-webhook-key-columns/.openspec.yaml`
- `openspec/changes/name-empty-webhook-key-columns/evaluation-2.md`
- `openspec/changes/name-empty-webhook-key-columns/skeptic-final-1.md`
