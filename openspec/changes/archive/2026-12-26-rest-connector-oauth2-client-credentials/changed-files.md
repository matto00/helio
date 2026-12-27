# Changed files

## Backend: shape, rules, contract

- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthType.scala` — new type `oauth2_client_credentials`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthShape.scala` — reads and writes the `clientCredentials` block
- `backend/src/main/scala/com/helio/domain/connectors/ClientCredentialsSettings.scala` — the block
- `backend/src/main/scala/com/helio/domain/connectors/ClientCredentialsRules.scala` — the one validator (D1)
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala` — the REST brand lists the type
- `backend/src/main/scala/com/helio/services/sources/ClientCredentialsConnectorOps.scala` — create, PATCH and re-key rules
- `backend/src/main/scala/com/helio/services/sources/ConnectorEntityService.scala` — wires those rules in; rotation takes a base URL and block
- `backend/src/main/scala/com/helio/services/sources/ConnectorCompletionService.scala` — pending create validates the block and both URLs
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorSignInWrites.scala` — locked-row checked writes
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorRepository.scala` — exposes `signInWrites`
- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorEntityProtocol.scala` — rotation, pending and lookup fields
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorEntityRoutes.scala` — passes the rotation fields
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorCompletionRoutes.scala` — unknown-key refusal on pending; lookup answers both addresses and the client id
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` — egress seams for the completion service

## Backend: tokens and reads

- `backend/src/main/scala/com/helio/services/oauth/OAuthTokenClient.scala` — the token request (D2)
- `backend/src/main/scala/com/helio/services/oauth/ClientCredentialsTokens.scala` — the in-memory cache (D3)
- `backend/src/main/scala/com/helio/domain/connectors/ClientCredentialsTokenSource.scala` — domain seam and `IssuedToken`
- `backend/src/main/scala/com/helio/domain/connectors/OAuthTokenMessages.scala` — the fixed texts (D6)
- `backend/src/main/scala/com/helio/domain/connectors/RestSignIn.scala` — 401 mark and the one repeat (D4)
- `backend/src/main/scala/com/helio/domain/connectors/RestSignedReads.scala` — resolved-Connector reads; paged read moved here from the driver
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` — uses the above
- `backend/src/main/scala/com/helio/domain/connectors/RestConnectorResolver.scala` — asks the token source for this type
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestComposer.scala` — Bearer header, redaction and mark
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` — marks a 401
- `backend/src/main/scala/com/helio/domain/connectors/RestTokenRedaction.scala` — carries several values
- `backend/src/main/scala/com/helio/domain/connectors/ConnectionTestFailure.scala` — redacts them in test messages
- `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala` — reports the source's budget on a repeat
- `backend/src/main/scala/com/helio/domain/connectors/RestRateLimit.scala` — names the greatest retry wait
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` — runs keep the sign-in texts; "unavailable" is busy (still 397 lines)
- `backend/src/main/scala/com/helio/app/Main.scala` — one token cache per process

## Frontend and MCP

- `frontend/src/features/connectors/clientCredentials.ts`, `connectorConfig.ts` — form state and the shared config builder
- `frontend/src/features/connectors/ui/ClientCredentialsInputs.tsx`, `ChangeSignInModal.tsx` — new
- `frontend/src/features/connectors/ui/ConnectorCredentialField.tsx`, `CreateConnectorModal.tsx`, `InlineConnectorSetup.tsx` — the new option
- `frontend/src/features/connectors/ui/EditConnectorModal.tsx` — read-only settings, one change action, reads the stored connector
- `frontend/src/features/connectors/ui/ConnectorRow.tsx`, `ConnectorCompletionPage.tsx` — label; client secret and its destination
- `frontend/src/features/connectors/connectorBrands.ts`, `types/connector.ts`, `services/connectorCompletionService.ts` — types and fallback list
- `helio-mcp/src/tools/connectorSchema.ts`, `connectorHandlers.ts`, `write.ts`, `helioApi.ts`, `types.ts` — `create_connector` takes the block

## Contract, docs, tests

- `schemas/sources/*` (three), `shared-test-fixtures/` (brand lists and the new `connectors/client-credentials.json`)
- `.claude/skills/helio-api-contract/SKILL.md`, `backend/.../domain/connectors/README.md`, `docs/secrets-inventory.md`
- New specs: `ClientCredentialsReadApiSpec`, `ClientCredentialsConnectorRoutesSpec`, `ClientCredentialsRulesSpec`, `RestClientCredentialsDriverSpec`,
  `OAuthTokenClientSpec`, `ClientCredentialsTokensSpec`, fakes `FakeOAuthServers` and `ClientCredentialsApiHarness`; Jest `ClientCredentialsConnector.test.tsx`;
  e2e `hel595-oauth-client-credentials.spec.ts`
- Edited specs: `ConnectorAuthTypeSpec` and `ConnectorBrandRegistrySpec` (the list gains the type), `CorsExposeApiBase` (three overridable hooks)

## After the merge of main (run 2)

- `backend/src/test/scala/com/helio/domain/connectors/SecretDestinationSpec.scala` — the origin comparison's own spec (moved out of
  `ClientCredentialsRulesSpec`)
- `helio-mcp/src/tools/write.ts`, `connectorSchema.ts`, `connectorHandlers.ts`, `read.ts` — `create_connector`'s title, description and
  the texts that said it only creates unauthenticated Connectors
- `openspec/changes/rest-connector-oauth2-client-credentials/specs/{connector-brands,connector-spi,rest-api-connector}/spec.md` —
  deltas for the specs that list the auth types
- The merge had no text conflict. New backend suites have no row in `backend/project/test-suite-weights.tsv`: rows come from measured CI runs.

## Run 3: the redaction strings (design D3 amendment)

- `backend/src/main/scala/com/helio/domain/connectors/RestTokenRedaction.scala` — the request attribute's value prints `<redacted>`,
  also where a request's attribute map is printed (`red-run/04`)
- `backend/src/main/scala/com/helio/services/oauth/ClientCredentialsTokens.scala` — a timer removes an entry at its token's expiry
- `backend/src/test/scala/com/helio/domain/connectors/RestSignInPrintingSpec.scala` — new: nothing printable shows the secret
- `ClientCredentialsTokensSpec` (three cases), `ClientCredentialsApiHarness` (a compile warning), example hosts in
  `SecretDestinationSpec` and `ClientCredentialsConnectorRoutesSpec`
- `design.md` D3 and `docs/secrets-inventory.md` — what stays in memory after an edit, rotation or delete

## Run 4: evaluation-1 change requests

- `RestSignedReads.scala`, `RestApiConnectorDriver.scala` — the resolved-Connector inference and the single request share one time limit;
  a repeat of an unpaged or paged run read uses the same retrier
- `ConnectorEntityService.scala` — no client-credentials Connector reaches the unchecked rotation, a pending one included
- `ConnectorEntityProtocol.scala` — the three request classes that carry the client secret print `<redacted>`
- `EditConnectorModal.tsx` — Save is disabled while the base URL names another host; `ClientCredentialsInputs.tsx` — shown-only settings
  use the shared disabled style
- `.claude/skills/helio-api-contract/SKILL.md`, the pending-request schema and `design.md` D2 — where the 5-minute default is documented
- Cases added to `RestClientCredentialsDriverSpec`, `ClientCredentialsConnectorRoutesSpec`, `RestSignInPrintingSpec` and the Jest file;
  red output in `red-run/05` and `06`

## Run 5: skeptic-final-1

- `backend/src/main/scala/com/helio/domain/connectors/RedactionMatcher.scala` — new: finds a protected value in any escaped or
  percent-encoded spelling
- `RestTokenRedaction.scala`, `ConnectionTestFailure.scala` — error texts and the connection test's redaction use it
- `ClientCredentialsTokens.scala` — an entry holds the secret and the Basic value only
- `RestRequestIssuer.scala`, `RestSignedReads.scala` — a repeat out of time names its own limit, not the paging text
- `ConnectorEntityProtocol.scala` — `CompletionLookupRequest` prints `<redacted>`
- New `RestTokenRedactionSpec` and `EchoSpellings`; cases in `ClientCredentialsReadApiSpec`, `RestClientCredentialsDriverSpec`,
  `RestSignInPrintingSpec`; `red-run/07`
- `design.md` D3 and `docs/secrets-inventory.md`

## Run 6: evaluation-3

- `RedactionMatcher.scala` — rewritten: decode the text to a depth of two, then search literally (replaces run 5's tolerant matcher)
- `ConnectionTestFailure.scala` — for an OAuth request, protected and literal secrets are redacted as merged ranges (one `[redacted]`
  for an echoed header again); other requests as on the base commit
- The same `scrub` serves Google Sheets and BigQuery error texts, so they gain the decoded search too
- New `RestRedactionRoundTripSpec` (evaluation probes, seeded round trip, CPU cost); `EchoSpellings` gains an `encodeURI`-like form
- `red-run/08`, `mutation-10-no-json-decoder`, `-11-no-percent-plus-space`, `-12-no-percent-plus-kept`, `-13-depth-one`

## Run 7

- `RedactionMatcher.scala` — replacement characters at the very end of a text yield no byte, so a value cut inside a raw character is
  still taken (`red-run/09`); a case in `RestRedactionRoundTripSpec`; `design.md` D3
- Merge of `origin/main` (538c5bc97, HEL-2278)

## Run 8: skeptic-final-2

- Outbound replies are never quoted in the log: new `infrastructure/http/OutboundClientSettings.scala`, used by
  `PinnedPoolSettingsCache.scala`, `GoogleTokenClient.scala`, `OAuthRoutes.scala`, `HttpClaudeTransport.scala` and `HttpResendEmailSender.scala`
- `RestRequestIssuer.scala` — the failure lines of reads and of the connection test
- New `OutboundHeadersNotQuotedSpec` and `testsupport/RawReplyServer`; `design.md` D6 and the spec delta
- Run 9: new `logging/UnreadableReplyFilter.scala` (and spec), wired into both appenders in `logback.xml`
- Run 10: new `OutboundRepliesNotQuotedSpec` (four paths, the `json` appender); `ConnectionTestFailureWireSpec` expects the body's kind
- `RedactionMatcher.scala` — a value with no bytes is not searched for; a case in `RestTokenRedactionSpec`
- `EditConnectorModal.tsx` (hint), a Jest assertion
- Deleted three `red-run/mutation-*` files that tested code that is gone
- Merge of `origin/main` (92dcc42bf, HEL-2269)
- This run's red output is kept outside the repository

## Run 12: merge of HEL-2274

- Merge of `origin/main` (ad2f6335d). `SecretDestination` and its spec are main's, with our further cases added to the spec;
  `ConnectorCredentialRetirement` is main's, and `ConnectorSignInWrites` uses it
- A rotation of this type names both addresses (`expectedTokenUrl` is new); a personal access token gets `403` for moving either
  (`ClientCredentialsConnectorOps`, `ConnectorSignInWrites`, one row in `ExistenceNotLeakedRows`)
- The handling instance drops the cached token after a rotation, a change to `none` or a delete (`ClientCredentialsTokens.forget`)
- Completion lookup: `destination` is the token URL's origin for this type and `tokenUrl` is gone; `auth.css` and
  `ConnectorCredentialRetirement` are as on main
- Edit and sign-in forms on `connectorOrigin.ts`; the sign-in dialog sends the addresses it showed and reads again after a `409`
- New `ClientCredentialsAddressRulesSpec`; our own route, token-cache and Jest cases follow the new rules
- The host names in the saved outputs `red-run/01`, `02` and `mutation-01` were renamed (`other.example.test`, `other.test`)
- This run's red output is kept outside the repository

## Run 13: evaluation-6

- `ChangeSignInModal.tsx` — after a `409` the message names every changed address, the token URL first; each untouched field takes the stored
  value and each edited one stays; the message takes focus. New `ChangeSignInModal.conflict.test.tsx`
- This run's red output is kept outside the repository

## Run 14: skeptic-final-3

- Merge of `origin/main` (3e0b46921, HEL-2270): `ConnectorSignInWrites`, `ClientCredentialsConnectorOps` and `ConnectorAuthShape` read
  stored config with `StoredJson.parse`
- Completion: the lookup also returns `apiDestination` (this type only) and the page names both addresses, or asks for nothing
  (`ConnectorCompletionService`, routes, protocol, schema, shared fixture, `ConnectorCompletionPage.tsx`)
- `ClientCredentialsRules` — both addresses need a printable origin and the base URL no user-info; the PATCH of this type refuses it too
- "Client secret" in the sign-in dialog's hint and on the completion page's button and success text
- New `ConnectorCompletionPage.clientCredentials.test.tsx`; cases in `ClientCredentialsAddressRulesSpec` and `ClientCredentialsRulesSpec`;
  one destructuring in `ConnectorCompletionServiceSpec` follows the new return value
- This run's red output is kept outside the repository

## Run 15: skeptic-final-4

- Completion page of this type: three labelled rows instead of a sentence, the client ID last, monospace, two lines with "Show all"
  (new `ClientCredentialsDestinations.tsx`, `ConnectorCompletionPage.tsx` and `.css`); the first line says "client secret"
- `ChangeSignInModal.tsx` — the `409` message names a changed address by its origin ("another path on" it when only the path changed)
- This run's red output is kept outside the repository

## Run 16: evaluation-9

- The secret field's description is the two address rows only (`ClientCredentialsDestinations.tsx`, `ConnectorCompletionPage.tsx`, a Jest
  case, `design.md` D7). This run's red output is kept outside the repository

## Run 17: merge of HEL-2257

- Merge of `origin/main` (9a5696e64). Resolved by hand, both sides kept: `ConnectorAuthType.scala` (comments), `SourceReadLimits.scala`
  (both sets of texts), `domain/connectors/README.md`. `openspec/specs/connector-spi/spec.md` names the `twitch` kind beside the
  `google_sheets` provider, and one README remark about this ticket is brought up to date

## Deviations from the design

- The client secret is redacted from API error texts as well as the token. The token source therefore keeps the secret's spellings in memory
  beside the cached token. The spec requires that an error body echoing the secret shows it nowhere.
- A connection test of this type answers at its limit through an outer timer; other auth types are tested as before.
- The checked PATCH retires a secret on the row it has locked, with `ConnectorCredentialRetirement.replaceWithEmpty`.

## Evidence

`red-run/01` (route specs before the code), `02` (unit specs before the code), `03` (the edit-form defect found in the app check),
`mutation-01` to `mutation-09`.

## Every file outside this directory

- `.claude/skills/helio-api-contract/SKILL.md`
- `backend/src/main/resources/logback.xml`
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala`
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorEntityProtocol.scala`
- `backend/src/main/scala/com/helio/api/routes/auth/OAuthRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorCompletionRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorEntityRoutes.scala`
- `backend/src/main/scala/com/helio/app/Main.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ClientCredentialsRules.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ClientCredentialsSettings.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ClientCredentialsTokenSource.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectionTestFailure.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthShape.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthType.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala`
- `backend/src/main/scala/com/helio/domain/connectors/OAuthTokenMessages.scala`
- `backend/src/main/scala/com/helio/domain/connectors/README.md`
- `backend/src/main/scala/com/helio/domain/connectors/RedactionMatcher.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestConnectorResolver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestRateLimit.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestComposer.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestSignIn.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestSignedReads.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestTokenRedaction.scala`
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`
- `backend/src/main/scala/com/helio/infrastructure/README.md`
- `backend/src/main/scala/com/helio/infrastructure/ai/HttpClaudeTransport.scala`
- `backend/src/main/scala/com/helio/infrastructure/email/HttpResendEmailSender.scala`
- `backend/src/main/scala/com/helio/infrastructure/http/OutboundClientSettings.scala`
- `backend/src/main/scala/com/helio/infrastructure/http/README.md`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorSignInWrites.scala`
- `backend/src/main/scala/com/helio/logging/UnreadableReplyFilter.scala`
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleTokenClient.scala`
- `backend/src/main/scala/com/helio/services/oauth/ClientCredentialsTokens.scala`
- `backend/src/main/scala/com/helio/services/oauth/OAuthTokenClient.scala`
- `backend/src/main/scala/com/helio/services/sources/ClientCredentialsConnectorOps.scala`
- `backend/src/main/scala/com/helio/services/sources/ConnectorCompletionService.scala`
- `backend/src/main/scala/com/helio/services/sources/ConnectorEntityService.scala`
- `backend/src/main/scala/com/helio/services/sources/PinnedPoolSettingsCache.scala`
- `backend/src/test/scala/com/helio/api/ClientCredentialsReadApiSpec.scala`
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ClientCredentialsAddressRulesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ClientCredentialsConnectorRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ClientCredentialsRulesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectionTestFailureWireSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorAuthTypeSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorBrandRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/RestClientCredentialsDriverSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/RestRedactionRoundTripSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/RestSignInPrintingSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/RestTokenRedactionSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SecretDestinationSpec.scala`
- `backend/src/test/scala/com/helio/logging/UnreadableReplyFilterSpec.scala`
- `backend/src/test/scala/com/helio/services/oauth/ClientCredentialsTokensSpec.scala`
- `backend/src/test/scala/com/helio/services/oauth/OAuthTokenClientSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/ConnectorCompletionServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/OutboundHeadersNotQuotedSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/OutboundRepliesNotQuotedSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/ClientCredentialsApiHarness.scala`
- `backend/src/test/scala/com/helio/testsupport/CorsExposeApiBase.scala`
- `backend/src/test/scala/com/helio/testsupport/EchoSpellings.scala`
- `backend/src/test/scala/com/helio/testsupport/FakeOAuthServers.scala`
- `backend/src/test/scala/com/helio/testsupport/RawReplyServer.scala`
- `docs/secrets-inventory.md`
- `e2e/hel595-oauth-client-credentials.spec.ts`
- `frontend/src/features/connectors/clientCredentials.ts`
- `frontend/src/features/connectors/connectorBrands.ts`
- `frontend/src/features/connectors/connectorConfig.ts`
- `frontend/src/features/connectors/services/connectorCompletionService.ts`
- `frontend/src/features/connectors/types/connector.ts`
- `frontend/src/features/connectors/ui/ChangeSignInModal.conflict.test.tsx`
- `frontend/src/features/connectors/ui/ChangeSignInModal.tsx`
- `frontend/src/features/connectors/ui/ClientCredentialsConnector.test.tsx`
- `frontend/src/features/connectors/ui/ClientCredentialsDestinations.tsx`
- `frontend/src/features/connectors/ui/ClientCredentialsInputs.tsx`
- `frontend/src/features/connectors/ui/ConnectorCompletionPage.clientCredentials.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorCompletionPage.css`
- `frontend/src/features/connectors/ui/ConnectorCompletionPage.tsx`
- `frontend/src/features/connectors/ui/ConnectorCredentialField.tsx`
- `frontend/src/features/connectors/ui/ConnectorRow.tsx`
- `frontend/src/features/connectors/ui/CreateConnectorModal.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.tsx`
- `frontend/src/features/connectors/ui/InlineConnectorSetup.tsx`
- `helio-mcp/src/helioApi.ts`
- `helio-mcp/src/tools/connectorHandlers.test.ts`
- `helio-mcp/src/tools/connectorHandlers.ts`
- `helio-mcp/src/tools/connectorSchema.test.ts`
- `helio-mcp/src/tools/connectorSchema.ts`
- `helio-mcp/src/tools/read.ts`
- `helio-mcp/src/tools/write.ts`
- `helio-mcp/src/types.ts`
- `schemas/sources/connector-brand-response.schema.json`
- `schemas/sources/create-pending-connector-request.schema.json`
- `schemas/sources/pending-connector-auth-shape-response.schema.json`
- `shared-test-fixtures/connector-brands/brands.json`
- `shared-test-fixtures/connectors/client-credentials.json`
- `shared-test-fixtures/feature-flags/brands-off.json`
- `openspec/specs/connector-brands/spec.md`
- `openspec/specs/connector-spi/spec.md`
- `openspec/specs/connectors/connector-management/spec.md`
- `openspec/specs/connectors/pending-connector-handoff/spec.md`
- `openspec/specs/rest-api-connector/spec.md`
- `openspec/specs/rest-oauth2-client-credentials/spec.md`
