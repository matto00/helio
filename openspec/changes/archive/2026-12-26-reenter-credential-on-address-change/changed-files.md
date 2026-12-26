## Backend

- `backend/src/main/scala/com/helio/domain/connectors/SecretDestination.scala` — origin comparison (as in HEL-595) and `describe` for messages
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorAddressWrites.scala` — the locked `PATCH` and rotation writes
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorCredentialRetirement.scala` — reduced to the retire step, run on the locked row, encrypting only when needed
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorRepository.scala` — `patch` replaces `update`/`updateRetiringCredential`; rotation takes a base URL; two refusals
- `backend/src/main/scala/com/helio/services/sources/ConnectorEntityService.scala` — refusals mapped to `400`/`403`/`409`; `baseUrl` on rotation
- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorEntityProtocol.scala` — `baseUrl` on the rotate request
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorEntityRoutes.scala` — passes it through
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — the rule and where writes belong

## Frontend

- `frontend/src/features/connectors/connectorOrigin.ts` — what the form compares
- `frontend/src/features/connectors/ui/EditConnectorModal.tsx` — asks for the credential; sends only what changed
- `frontend/src/features/connectors/ui/RotateCredentialModal.tsx` — can save a base URL with the credential
- `frontend/src/features/connectors/state/connectorsSlice.ts` — the update rejection carries the status
- `frontend/src/features/connectors/types/connector.ts` — `baseUrl` on the rotate request

## Completion page (D8) and edit form layout

- `backend/.../domain/connectors/SecretDestination.scala` — `printableOrigin`, which `describe` uses
- `backend/.../services/sources/ConnectorCompletionService.scala`, `api/routes/sources/ConnectorCompletionRoutes.scala`, `api/protocols/sources/ConnectorEntityProtocol.scala` — the lookup returns `destination`
- `schemas/sources/pending-connector-auth-shape-response.schema.json` — `destination`
- `frontend/src/features/connectors/services/connectorCompletionService.ts`, `ui/ConnectorCompletionPage.tsx`, `ui/ConnectorCompletionPage.css` — the page names the address, tied to the field, and wraps a long host
- `frontend/src/features/connectors/ui/EditConnectorModal.tsx` — the Add connector form's field stack; the hint and the pending message are tied to their inputs

## A long address wraps

- `frontend/src/features/connectors/ui/ConnectorAddress.css` — `overflow-wrap: anywhere` on the edit form's hint and inline message and on the "Replace credential" description when it names an address, so a quoted address wraps instead of widening its dialog; the shared styles are as on `main`
- `EditConnectorModal.tsx`, `RotateCredentialModal.tsx` — the two classes those selectors start from
- `e2e/hel2274-connector-address.spec.ts` — measures the dialog's body and each text with a long host (hint, server message, "Replace credential" description), and that the credential hint still breaks between words
- `red-run/e2e-wrap-red.txt`, `red-run/e2e-wrap-green.txt` — that spec before and after wrapping, at 1280 and 390 px (the green run was taken with the rule in the shared styles; the spec passes the same way with the rule on the two classes)

## The address the person saw

- `ConnectorEntityProtocol.scala`, `ConnectorEntityRoutes.scala`, `ConnectorEntityService.scala` — optional `expectedBaseUrl` on the rotate request
- `ConnectorAddressWrites.scala` — the token's `403` is answered before the changed-address `409`
- `EditConnectorModal.tsx`, `RotateCredentialModal.tsx`, `connectorsSlice.ts`, `types/connector.ts` — every rotation sends the address shown; "Replace credential" names it; a `409` reads the list again
- `ConnectorAddress.css` — the dialog's message wraps too
- `red-run/jest-seen.txt`, `red-run/backend-seen.txt` — the failing runs; `red-run/mutation-6-expected-address.txt` — `expectedBaseUrl` ignored
- `ExistenceNotLeakedRows.scala` and the classification file of the 2026-10-02 change (section I) — the new `403` is classified: only the Connector's owner reaches it. `ConnectorOriginRoutesSpec` shows another user's id answering like an absent one on both routes; `red-run/mutation-7-owner-filter.txt` turns it red without the owner filter

## A replacement names its address

- `ConnectorEntityService.scala` — `PUT .../credential` with neither `expectedBaseUrl` nor `baseUrl` is `400`; an absent, `oauth2` or pending Connector keeps its answer
- `EditConnectorModal.tsx`, `RotateCredentialModal.tsx` — after a conflict the message says the address changed and names it
- `README.md` of `domain/connectors`, scaladoc, the API contract skill, design D3 with "Edits in sequence"
- New: `ConnectorEditSequenceSpec.scala`, `EditConnectorModal.seenAddress.test.tsx`, `EditConnectorModal.testHarness.tsx` (the address specs' shared setup)
- Existing tests changed: `ConnectorEntityRoutesSpec.scala`, `ConnectorOriginRoutesSpec.scala` (a credential-only replacement names the stored address; the case that accepted neither field now expects the refusal), `ConnectorAddressConcurrencySpec.scala` (the overlap names the address; a second case names a new path only)
- `red-run/jest-required.txt`, `red-run/backend-required.txt` — the failing runs; `red-run/mutation-8-missing-address.txt` — the missing field accepted

## Docs

- `.claude/skills/helio-api-contract/SKILL.md` — the rule, statuses and messages, and an entry for the completion lookup

## New tests

- `ConnectorOriginRoutesSpec.scala`, `ConnectorAddressRealReadSpec.scala`, `ConnectorAddressConcurrencySpec.scala`, `SecretDestinationSpec.scala`
- `frontend/src/features/connectors/ui/EditConnectorModal.address.test.tsx`
- `e2e/hel2274-connector-address.spec.ts`

## Existing tests changed

- `ConnectorAuthChangeCredentialSpec.scala` — the "no config keeps the secret" case moved the Connector to another host under a stored `none` kind, which now retires the secret; it now changes the path only (the retiring move is covered in `ConnectorOriginRoutesSpec`)
- `PatchSetUndoCombinedConnectorWiringSpec.scala`, `DataSourceDeleteAutoConnectorSpec.scala` — rename through `patch`, since `update` is removed
- `ConnectorCompletionLookupApiSpec.scala` — the exact key set gains `destination`, with a base URL that carries user info, a path and a query; one case added for an address that does not parse. `CompletionTokenApiFixture.pendingConnector` takes a base URL
- `ConnectorCompletionServiceSpec.scala` — `describePending` now returns the shape with the origin
- `ConnectorModals.headers.test.tsx` (two cases) and `e2e/hel1717-connector-custom-headers.spec.ts` (one assertion) — a rename now sends the name only, not the unchanged base URL

## Every file, by full path

- `.claude/skills/helio-api-contract/SKILL.md`
- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorEntityProtocol.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorCompletionRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorEntityRoutes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/README.md`
- `backend/src/main/scala/com/helio/domain/connectors/SecretDestination.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorAddressWrites.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorCredentialRetirement.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorRepository.scala`
- `backend/src/main/scala/com/helio/services/sources/ConnectorCompletionService.scala`
- `backend/src/main/scala/com/helio/services/sources/ConnectorEntityService.scala`
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorCompletionLookupApiSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorEntityRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorOriginRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SecretDestinationSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/ConnectorAddressConcurrencySpec.scala`
- `backend/src/test/scala/com/helio/services/patchsets/PatchSetUndoCombinedConnectorWiringSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/ConnectorAddressRealReadSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/ConnectorAuthChangeCredentialSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/ConnectorCompletionServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/ConnectorEditSequenceSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/DataSourceDeleteAutoConnectorSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/CompletionTokenApiFixture.scala`
- `e2e/hel1717-connector-custom-headers.spec.ts`
- `e2e/hel2274-connector-address.spec.ts`
- `frontend/src/features/connectors/connectorOrigin.ts`
- `frontend/src/features/connectors/services/connectorCompletionService.ts`
- `frontend/src/features/connectors/state/connectorsSlice.ts`
- `frontend/src/features/connectors/types/connector.ts`
- `frontend/src/features/connectors/ui/ConnectorAddress.css`
- `frontend/src/features/connectors/ui/ConnectorCompletionPage.css`
- `frontend/src/features/connectors/ui/ConnectorCompletionPage.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorCompletionPage.tsx`
- `frontend/src/features/connectors/ui/ConnectorModals.headers.test.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.address.test.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.seenAddress.test.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.testHarness.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.tsx`
- `frontend/src/features/connectors/ui/RotateCredentialModal.tsx`
- `openspec/changes/archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md`
- `schemas/sources/pending-connector-auth-shape-response.schema.json`

## Evidence

- `red-run/backend.txt`, `red-run/jest.txt` — the failing run before the implementation. Three backend cases that call the new `baseUrl` parameter could not compile then and were added with the implementation
- `red-run/mutation-1..5-*.txt` — origin, token, pending and rotation re-check, and the `PATCH` row lock, each removed, each turning a test red
- `red-run/backend-d8.txt`, `red-run/jest-d8.txt` — the failing run before the completion page and field-wiring changes
