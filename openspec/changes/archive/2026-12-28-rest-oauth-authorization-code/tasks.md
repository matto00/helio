## Standing Constraints

- [C1] Reports, commits and the PR describe this change only; a weakness in code already released goes to the orchestrator, never into the repository.
- [C2] Red first: the failing run is saved whole by the runner as `.txt` under `red-run/` and committed before the implementation, plus one mutation per security rule.
- [C3] No real provider is contacted; fakes bind port 0 on loopback and take their port as an argument.
- [C4] No file is created or grown past about 400 lines.
- [C5] Twitch and Google Sheets specs stay unedited and pass; neither feature's behaviour changes.
- [C6] Each full suite runs once per code version, through `gate-run.sh`; new checks use the cheapest test that sees the fault, and new browser test time stays under 45 s.

## 1. Red run

- [x] 1.1 A fake provider in `testsupport` (token endpoint with single-use refresh tokens, delays, lost replies, echoing and malformed answers) beside the HEL-595 fakes, and a fake API
- [x] 1.2 Failing specs for D1 to D10, saved per C2

## 2. Backend: settings and storage

- [x] 2.1 `ConnectorAuthType.OAuth2AuthorizationCode`, `AuthorizationCodeSettings` and its rules, reusing HEL-595's field validators; `ConnectorAuthShape` read and write; brand registry (D1)
- [x] 2.2 V177 with RLS, indexes and explicit grants; `RlsPolicyGuardSpec` list; user-reference inventory; migration checked under a role without BYPASSRLS (D3)
- [x] 2.3 The binding value `bound_to`; the state store on the shared value helper; the grant repository (D3)
- [x] 2.4 Create, PATCH, re-key, change to `none` and delete: `ConnectorSignInWrites` and the HEL-595 rules over both settings types, with states, grant and tokens removed in the same transaction (D8)

## 3. Backend: signing in and reading

- [x] 3.1 `HELIO_API_URL`: parsing shared with `HELIO_APP_URL`, the "not set up" behaviour, `cd-backend.yml`, `infra/deploy-backend.sh`, `scripts/e2e-backend.sh`, env-vars skill (D2)
- [x] 3.2 `OAuthTokenClient.exchange` and `refresh`, with their outcomes; the existing `fetch` unchanged (D5)
- [x] 3.3 Start, callback, disconnect and redirect address: service, routes, wiring (D4)
- [x] 3.4 The token source: lease, waiting, store retry, lost reply, mismatch re-read; resolver, composer, redaction, `Main` wiring (D3, D6)
- [x] 3.5 `RestSignInRepeat`: the refusal is awaited and says whether to repeat; `refused_at` set and cleared; the connection test's limit covers this type (D6)
- [x] 3.6 Messages (D7)
- [x] 3.7 `ConnectorMeta.signIn`, `ConnectorSummary.needsSignIn` (D10)
- [x] 3.8 The agent path: pending create, re-mint match, lookup fields (D9)
- [x] 3.9 Splits, so that no file passes about 400 lines: `ApiRoutesTree.scala` (394), `Main.scala` (389), `ApiRoutesPipelineWiring.scala` (387), `ConnectorRepository.scala` (361) and `ConnectorEntityService.scala` (357) get their new code in new files, and are split where even the wiring lines would push them over

## 4. Frontend and MCP

- [x] 4.1 Types, config builder, `ConnectorCredentialField` with the redirect address and the "not set up" text, create modal, inline setup, brand lists and fixture (D11)
- [x] 4.2 The sign-in section, `EditConnectorModal`, re-key dialog, `ConnectorRow` (D11); `EditConnectorModal.tsx` is at 343 lines, so the section is its own file
- [x] 4.3 The `signIn` status on the Connectors page, `signed_out` included: its text still shows after the user signs in again (D4)
- [x] 4.4 The completion page: three origins, redirect address, the text after the secret (D9)
- [x] 4.5 MCP: `create_connector` schema, handler and texts; `needsSignIn` derived from `signIn` in the list and the context (D9, D10)

## 5. Contract and docs

- [x] 5.1 `schemas/`, schema-drift check, one client-server seam fixture for the block, `signIn`, the lookup and the status codes
- [x] 5.2 helio-api-contract skill, connectors README, `docs/secrets-inventory.md`, `docs/deployment.md` where it lists settings

## 6. Tests

- [x] 6.1 Each row of D4's attack table, both directions of login fixation, and the callback's headers and target
- [x] 6.2 D3's mismatch: settings changed between start and callback; a stale Connector row ("changed"); a grant left from other settings ("sign in again")
- [x] 6.3 Sign in and read over real sockets; renewal before expiry; two token sources on one database with single-use refresh tokens; lost reply; no refresh token; no lifetime
- [x] 6.4 401: each of D6's five cases with request counts; two reads refused together, the second's refusal forced between the first's expiry and its store, on two token sources as in 6.3; two sources on one Connector; a revoked token without a refresh token; `refused_at` cleared by a success
- [x] 6.5 Disconnect, re-key, delete (with the store forced between the locks) and user deletion, during a renewal and at rest, leave no grant, state or credential row
- [x] 6.6 "Sign in again" in create, preview, connection test, dry run, manual and scheduled run
- [x] 6.7 Leak spec: responses, run errors, stored errors, MCP text and captured logs at DEBUG hold no secret, code, verifier or token, echoing fakes included
- [x] 6.8 A shared pipeline run by another user reads with the owner's sign-in; that user cannot see, start or end it
- [x] 6.9 The agent path end to end, and each row of D9's table
- [x] 6.10 A server without `HELIO_API_URL`: it starts, warns once, refuses, and still reads with an earlier sign-in; the two deploy files name the same address
- [x] 6.11 Mutations: state's user check, single use, `bound_to` on state and on grant, session rule, reserved parameters, https of the authorization URL, generation check, lease, invalid_grant versus other errors, the 10-minute limit, token move by a personal access token, the completion page's missing-origin rule
- [x] 6.12 Jest for forms, section, row, status and completion page; a browser test only if a cheaper one cannot see the fault
- [x] 6.13 App check in both themes at 1280 and 390 px
