## Standing Constraints

- [C1] Reports, commits and the PR describe this change only; a finding about code outside it goes to the orchestrator, not into the repository.
- [C2] Red first: the failing test run is saved verbatim as `.txt` under `red-run/` before the implementation, plus one mutation per security rule.
- [C3] No real OAuth provider is called; fakes bind port 0 on loopback.
- [C4] No file is created or grown past about 400 lines.

## 1. Red run

- [x] 1.1 Fake token endpoint (port 0; scripted replies; records requests) and a fake API, in `testsupport`
- [x] 1.2 Failing specs for D1 to D7, saved per C2

## 2. Backend: shape and rules

- [x] 2.1 `ConnectorAuthType.OAuth2ClientCredentials`, `ClientCredentialsSettings`, `ConnectorAuthShape` read and write (D1)
- [x] 2.2 `ClientCredentialsRules` and `SecretDestination`, wired into create (D1, D5)
- [x] 2.3 PATCH rules with the locked-row re-check; auth-type change rules; HEL-2228 retirement on `none` (D5)
- [x] 2.4 Rotation with optional `baseUrl` and `clientCredentials`, one transaction, in its own persistence class (D5)
- [x] 2.5 Pending create, lookup and completion (D7)

## 3. Backend: tokens and reads

- [x] 3.1 `OAuthTokenClient` (D2) and `OAuthTokenMessages` (D6)
- [x] 3.2 `ClientCredentialsTokens` cache (D3)
- [x] 3.3 Resolver, composer and redaction; `Main` wiring (D4)
- [x] 3.4 401 mark, drop and one repeat for unpaged, paged and test reads; the test's 15 s covers the token fetch (D4)
- [x] 3.5 `isLimitError` and `isBusyError` (D6)

## 4. Frontend and MCP

- [x] 4.1 `ConnectorCredentialField`, shared config builder, create modal, inline setup, brand lists and fixture (D8)
- [x] 4.2 Edit and replace-credential modals, `ConnectorRow` (D8)
- [x] 4.3 Completion page (D7)
- [x] 4.4 MCP `create_connector` schema, handler and description (D7)

## 5. Contract and docs

- [x] 5.1 `schemas/sources` (brand enum, pending request, lookup response), schema-drift check, a client-server seam fixture for the block
- [x] 5.2 helio-api-contract skill (the two new rotation fields, the `400` and `409` rules), connectors README "Where auth lives", `docs/secrets-inventory.md`

## 6. Tests

- [x] 6.1 Leak spec: create, list, read, preview, refresh, test, run error, stored run error, audit rows and captured logs hold neither secret nor token, including echoing fakes
- [x] 6.2 Races: single flight; edit and rotation during a fetch; PATCH and secret-only rotation against a concurrent re-key or change to `none` (`409`); lookup, then PATCH to `none`, then submit on a pending Connector
- [x] 6.3 Existing auth types and Google Sheets specs pass unedited, except the brand list
- [x] 6.4 Mutations: origin check, block check, version key, reply text in a message, 401 retry bound, unknown-key refusal (create and pending), pending auth-type refusal, absent `authType` refusal, locked-row re-check
- [x] 6.5 Jest for forms and completion page; a fast e2e for create, edit and the error text; app check in both themes at desktop and 390 px
