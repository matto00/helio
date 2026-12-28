# Changed files (base 92dcc42bf)

## Backend

- `backend/src/main/resources/db/migration/V173__add_webhook_signing_secrets.sql` — the signing-secret link table, RLS forced, grants
- `backend/src/main/scala/com/helio/services/sources/signing/WebhookSignatureScheme.scala` — the scheme trait, GitHub, Stripe, registry
- `backend/src/main/scala/com/helio/services/sources/signing/UnverifiedBodyPool.scala` — the bounded pool of bodies read before the sender is known
- `backend/src/main/scala/com/helio/services/sources/signing/FlatBuffer.scala` — a body held in one array, charged the heap it takes
- `backend/src/main/scala/com/helio/services/sources/WebhookSignedIngestService.scala` — signed admission and verification
- `backend/src/main/scala/com/helio/services/sources/WebhookSigningSecretService.scala` — set and remove the secret
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestService.scala` — setup check, results of verified deliveries, credential type
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestSettings.scala` — injectable pool and master keys
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestTokenService.scala` — signed sources take no token; status of both kinds
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookBodyReader.scala` — the one body reader of both paths
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookIngestRoutes.scala` — the request picks the path
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookTokenRoutes.scala` — adds `signing-secret`
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala` — `service`, status and secret shapes
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` — their formats
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala` — wiring
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala` — passes the secret service to the routes
- `backend/src/main/scala/com/helio/api/http/ClientIpRateLimiter.scala` — the client network of a request
- `backend/src/main/scala/com/helio/services/ratelimit/ClientIpLimits.scala` — same
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` — `service`
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — signing services and replays
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/WebhookCredential.scala` — the credential re-check of the write
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookSigningOps.scala` — repository and the shared delete
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookOps.scala` — `replaceWebhookDelivery` checks a credential
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala` — mixes the new ops in
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala` — source delete removes the secret
- `backend/src/main/scala/com/helio/infrastructure/persistence/workspace/WorkspaceTeardownRepository.scala` — teardown too
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/EmailLinkTokenRepository.scala` — password reset too
- `backend/src/main/scala/com/helio/services/auth/PasswordResetService.scala` — audit count
- `backend/src/main/scala/com/helio/services/auth/PasswordResetMessages.scala` — notice text
- `backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventLabels.scala` — two audit actions

## Merge with HEL-606

- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookStoreOps.scala` — the write takes the
  `WebhookCredential` and re-checks it on every try; `replaceWebhookDelivery` is gone
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx` — both choices, and the hints for a signed source
- `frontend/src/features/sources/ui/webhook/{WebhookDeliverySection,WebhookStoredRowsPanel,SigningSecretControls}.tsx` — mode
  wording, stored rows for signed sources, each service's repeat note
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedSyncModeSpec.scala`,
  `frontend/src/features/sources/ui/webhook/SignedSyncMode.test.tsx`,
  `frontend/src/features/sources/ui/forms/WebhookSourceForm.signedMode.test.tsx` — the merged behaviour
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsStructureChecks.scala` — the RLS guard's catalog checks,
  split out of `RlsPolicyGuardSpec` (same 176 test names before and after)

## Frontend

- `frontend/src/features/sources/ui/webhook/signingServices.ts` — the service registry and its words
- `frontend/src/features/sources/ui/webhook/SignedDeliveryDetails.tsx` — steps and last result
- `frontend/src/features/sources/ui/webhook/SigningSecretControls.tsx` — secret controls
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.tsx`, `.css` — the signed variant
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx` — who sends the data
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — passes `service`
- `frontend/src/features/sources/types/webhookSourceConfig.ts`, `services/dataSourceServiceWebhook.ts` — types and calls
- `frontend/src/features/audit/ui/actionLabels.ts`, `shared-test-fixtures/audit-sort/labels.json` — the two labels

## Schemas, docs, tests

- `schemas/sources/webhook-{signing-secret-request,signing-secret-response,source-response,token-status-response}.schema.json`
- `scripts/check-schema-drift/case-classes.mjs` — the raw-read request has no case class
- `.claude/skills/helio-api-contract/SKILL.md`, `docs/{feature-flags,secrets-inventory,user-reference-inventory,dev-data-teardown}.md`
- `backend/src/test/...` — new specs, `WebhookSigningFixture`, fixtures under `resources/webhook-signing/`
- `backend/src/test/scala/com/helio/api/routes/auth/PasswordResetRevocationSpec.scala` — the audit key set gains one key
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala` — the new table
- `e2e/hel2271-signed-webhook.spec.ts`, two frontend specs

## Amendment D4a (security review)

- `services/sources/signing/UnverifiedBodyPool.scala` — slot and bytes released separately, each once; per-owner cap (a
  quarter of the pool, 8 MiB)
- `services/sources/signing/FlatBuffer.scala` — a reservation floor: a small signed body keeps its 64 KiB
- `services/sources/WebhookSignedIngestService.scala` — slot released at verification, owner cap taken there
- `services/sources/WebhookIngestService.scala` — `refuseVerified`, so the cap's `503` is recorded as `refused`
- `services/ratelimit/IpLimitPolicy.scala` — policy `webhook_signed_ingest`, `WEBHOOK_SIGNED_INGEST_IP_LIMIT` (6,000)
- `api/routes/sources/WebhookIngestRoutes.scala`, `api/ApiRoutesPipelineWiring.scala` — the budget chosen by the request
- `.claude/skills/helio-env-vars/SKILL.md`, `helio-api-contract/SKILL.md` — the variable and the limits
- Specs: `UnverifiedBodyPoolSpec`, `WebhookSignedSharedSenderSpec`, `WebhookSignedAddressLimitSpec`, additions to
  `IpRateLimitConfigSpec` and `WebhookBodyReaderSpec`; red run `red-run/backend-5.1-d4a.txt`

Mutations shown red: slot not released at verification; `releaseSlot` not idempotent; owner claim not returned; no
reservation floor; signed requests on the token budget; no owner cap.

One figure in `WebhookSignedSharedSenderSpec` was wrong in the red run and was corrected after: a 1.5 MB body is copied
to an exact array and charged 2 MiB, not 3, so the spec now uses a 1.83 MiB body.

## Evaluation 1 and the second security review (task 5.5)

- `services/sources/WebhookSignedIngestService.scala` — one decrypt and one HMAC whatever was found; after verification:
  per-source limit, then set-up check or byte cap, then the shared wait; the hold released before every statement
- `services/sources/WebhookIngestService.scala` — `countDelivery` / `storeCounted`; the `429` note decided in memory
- `services/sources/signing/WebhookSignatureScheme.scala` — Stripe's refusal reads for a person too; `matches` no longer
  `final`, so that its calls can be counted
- `ui/webhook/useWebhookTokenStatus.ts`, `WebhookDeliverySection.tsx` — the load failure names the right credential
- `ui/forms/WebhookSourceForm.css` — the sender choice fits a phone
- Specs: `WebhookSignedWorkSpec`, `WebhookSignedNoteSpec`; red runs `red-run/backend-cr1-hmac.txt` and
  `red-run/backend-5.5-notes.txt`; `e2e/hel2271` checks the sender choice at 1280, 390, 375 and 360

### Root cause (evaluation 1, change request 1)

- **Cause:** service layer: `mine.filter(_ => scheme.matches(...))` never called `matches` when nothing was found.
- **Probe:** `WebhookSignedWorkSpec`, counting the calls; and the timing script on the running server.
- **Output:** one HMAC for a source with a secret, none for the five other targets; medians 2.32 against 1.26 to 1.31 ms.

### D4a's exit table, checked against the code

Each row holds as written. `WebhookSignedNoteSpec` blocks every note and shows, for the limit, set-up check, byte cap,
busy, `400` and `422` exits, that the pool holds nothing and the body array is collectable. The `400` and `422` rows already
held before this change.

### Mutations shown red (5.5)

The releases before a statement (all four sites); the `429` note decided in memory; byte cap before the per-source limit;
a note that keeps the body reachable.

## Limit notice per service

- `ui/webhook/signingServices.ts`, `SignedDeliveryDetails.tsx` — the notice after a limit refusal is each service's own:
  GitHub events are lost until redelivered; Stripe sends them again. Red run `red-run/frontend-limit-notice.txt` (kept as
  a file only: the hook runs Jest, so a red commit is refused).

## Final review 1

- `api/routes/sources/WebhookTokenRoutes.scala`, `services/sources/WebhookSigningSecretService.scala` — a signing-secret
  body that is too long, cut off or badly framed is a fixed `400`, one that stalls a fixed `408`; no `ERROR`, nothing
  quoted. `WebhookSigningSecretBodySpec`, on a real server
- `services/sources/WebhookIngestService.scala` — the in-memory `429` note is keyed by secret, not source
- `ui/webhook/signingServices.ts`, `forms/WebhookSourceForm.tsx` — Stripe's add-source text says the owner pastes its
  secret
- `ui/webhook/SignedDeliveryDetails.tsx` — the limit notice shows only for a refusal less than 7 days old
- Red runs: `red-run/backend-secret-body.txt`, `backend-limit-note-key.txt`, `frontend-review-notes.txt` (the last two
  kept as files, committed with their fixes)

### Root cause (change request 1)

- **Cause:** route layer: `extractStrictEntity` fails the route with an exception, which the top-level handler answers
  `500` and logs at `ERROR`.
- **Probe:** `WebhookSigningSecretBodySpec` against a real bound server, before the fix.
- **Output:** `HTTP/1.1 500 Internal Server Error` for every unreadable body; 10 of 11 cases red.

## Root causes found while implementing

- **The unverified pool held 1.5 times what it counted.** Layer: JVM allocation of the body array. Probe: 16 plain
  `new Array[Byte](2 MiB)` grew the heap by 48 MiB (see `measurements.md`). Fix: `FlatBuffer.heapBytes`, locked by
  `WebhookBodyReaderSpec`.
- **Two specs could not fail.** The chunk test watched the `ByteString` wrapper, which `++` replaces; the mid-body
  replacement test never reached the write's re-check. Both were shown green under their mutation, rewritten, then shown red.

## Mutations shown red

| Mutation | Red test |
| --- | --- |
| accept `v0`; drop the time check | scheme spec: `v0` only; 300 and 301 s |
| drop the dot | scheme spec: time-dot-body, vector, two `v1` |
| look the source up before the type check, with its own answer | uniformity: one 415, 413, 408, 503 |
| bind the path id as given | uniformity: ids Helio never mints |
| unverified bodies on the shared body pool | exposure: four tests |
| append chunks (`_ ++ _`) | reader spec: chunks not kept |
| write re-check not keyed on the credential | secret spec: replaced after verification |
| no once-a-minute guard | status spec: limit refusal |
| no secret delete on source delete, teardown, reset | secret spec (two) and reset spec |

## Every path outside the change directory (git diff --name-only)

- `.claude/skills/helio-api-contract/SKILL.md`
- `.claude/skills/helio-env-vars/SKILL.md`
- `backend/src/main/resources/db/migration/V173__add_webhook_signing_secrets.sql`
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala`
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala`
- `backend/src/main/scala/com/helio/api/http/ClientIpRateLimiter.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookBodyReader.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookIngestRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookTokenRoutes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/README.md`
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventLabels.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/EmailLinkTokenRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookSigningOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/WebhookCredential.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/workspace/WorkspaceTeardownRepository.scala`
- `backend/src/main/scala/com/helio/services/auth/PasswordResetMessages.scala`
- `backend/src/main/scala/com/helio/services/auth/PasswordResetService.scala`
- `backend/src/main/scala/com/helio/services/ratelimit/ClientIpLimits.scala`
- `backend/src/main/scala/com/helio/services/ratelimit/IpLimitPolicy.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestService.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestSettings.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestTokenService.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookSignedIngestService.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookSigningSecretService.scala`
- `backend/src/main/scala/com/helio/services/sources/signing/FlatBuffer.scala`
- `backend/src/main/scala/com/helio/services/sources/signing/UnverifiedBodyPool.scala`
- `backend/src/main/scala/com/helio/services/sources/signing/WebhookSignatureScheme.scala`
- `backend/src/test/resources/webhook-signing/README.md`
- `backend/src/test/resources/webhook-signing/github-example-delivery.json`
- `backend/src/test/resources/webhook-signing/github-issue-full.json`
- `backend/src/test/resources/webhook-signing/github-push-commits.json`
- `backend/src/test/resources/webhook-signing/stripe-event.body`
- `backend/src/test/resources/webhook-signing/stripe-event.openssl.txt`
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/PasswordResetRevocationSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/PasswordResetSigningSecretSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookBodyReaderSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedAddressLimitSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedExposureSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedNoteSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedSchemaSeamSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedSharedSenderSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedStatusRowsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedUniformitySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedWorkSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSigningSecretBodySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSigningSecretSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V173SigningSecretsNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/services/ratelimit/IpRateLimitConfigSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/signing/UnverifiedBodyPoolSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/signing/WebhookSignatureSchemeSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/WebhookSigningFixture.scala`
- `docs/dev-data-teardown.md`
- `docs/feature-flags.md`
- `docs/secrets-inventory.md`
- `docs/user-reference-inventory.md`
- `e2e/hel2271-signed-webhook.spec.ts`
- `frontend/src/features/audit/ui/actionLabels.ts`
- `frontend/src/features/sources/services/dataSourceServiceWebhook.ts`
- `frontend/src/features/sources/types/webhookSourceConfig.ts`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.css`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.signed.test.tsx`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx`
- `frontend/src/features/sources/ui/webhook/SignedDeliveryDetails.tsx`
- `frontend/src/features/sources/ui/webhook/SignedDeliverySection.test.tsx`
- `frontend/src/features/sources/ui/webhook/SigningSecretControls.tsx`
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.css`
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.tsx`
- `frontend/src/features/sources/ui/webhook/signingServices.ts`
- `frontend/src/features/sources/ui/webhook/useWebhookTokenStatus.ts`
- `openspec/changes/archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md`
- `schemas/sources/webhook-signing-secret-request.schema.json`
- `schemas/sources/webhook-signing-secret-response.schema.json`
- `schemas/sources/webhook-source-response.schema.json`
- `schemas/sources/webhook-token-status-response.schema.json`
- `scripts/check-schema-drift/case-classes.mjs`
- `shared-test-fixtures/audit-sort/labels.json`
