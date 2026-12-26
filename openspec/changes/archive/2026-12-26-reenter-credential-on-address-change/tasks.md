## Standing Constraints
- [C1] Public text (code, comments, tests, commits, reports, everything under `openspec/`) uses neutral words: "ask for the credential again when a Connector moves to another address".
- [C2] Never read, search or print a secrets file or an environment dump. `.claude/settings.local.json` counts as one. A refused call is parked and reported.
- [C3] Local fakes only, on port 0 on loopback, with made-up credentials. Lane database `helio_hel2274` for every run that touches a database.
- [C4] Red first: the failing run is saved whole by the runner and committed as `.txt` before the implementation.
- [C5] A file this change creates or grows stays under about 400 lines.

## 1. Red
- [x] 1.1 Backend spec with two local fakes and a real source read: after a base-URL-only update to the second fake, the second fake never receives the stored credential. Same for port and scheme changes at service level
- [x] 1.2 Route specs for every scenario in `specs/connectors/connector-management/spec.md`
- [x] 1.3 Frontend tests for every scenario in `specs/connectors-page-ui/spec.md`
- [x] 1.4 Run them, save the raw output under `red-run/`, commit

## 2. Backend
- [x] 2.1 `SecretDestination.sameOrigin` with its unit spec, identical to HEL-595's, and `describe` for messages
- [x] 2.2 The locked `PATCH` write in its own file: only named fields written, D2's table decided on the locked row, one test per rule and one for each overlap (pending and `none`; token and `none`)
- [x] 2.3 `PUT .../credential` with `baseUrl`, one transaction, `409` when the row changed
- [x] 2.4 `403` for a personal access token (D5)
- [x] 2.5 Concurrency tests: rename against move, a credential-only `PUT` that overlaps a move (`409`), and a read during a move; a failing write keeps address and credential

## 3. Frontend
- [x] 3.1 `connectorOrigin.ts`, request type and the edit form (D6), with tests for a Connector with no `authType`, a rename from a form opened before a move, and a second Save after a failed `PUT`
- [x] 3.2 One short Playwright spec: move with the credential, light and dark, desktop and 390 px

- [x] 3.3 The completion page names the address (D8): lookup response, its JSON schema, the page, tests red first, desktop and 390 px in both themes. Included: the exact key-set test in `ConnectorCompletionLookupApiSpec` (stays an exact set; its base URL gets user info, a path and a query), the two texts that say "ONLY" (the schema's description, the comment on `PendingConnectorAuthShapeResponse`), an entry for the lookup in the helio-api-contract skill, and the pending row of `neighbours.md`
- [x] 3.4 The edit form gets the field stack of the Add connector form (`--space-4`), and its hint and pending message are tied to their inputs

## 4. Neighbours and docs
- [x] 4.1 Confirm each row of D7 with a citation or a test; write `neighbours.md`
- [x] 4.2 Update `.claude/skills/helio-api-contract/SKILL.md` and `domain/connectors/README.md`

## 5. Verification
- [x] 5.1 Mutations: drop the origin check, the token check, the pending check and the locked re-check; each turns a test red
- [x] 5.2 Lint, typecheck, format, jest, the connector and source backend specs, the Playwright spec

## 6. The address the person saw
- [x] 6.1 Red first: route cases (another expected address: `409`, nothing written; the stored one: `200`; a token that would move: `403`) and jest cases (both dialogs send it; the store changing under the dialog; the `409`)
- [x] 6.2 `expectedBaseUrl` on `PUT .../credential`, last in the request and in `rotateCredential` (what a request without it gets is decided in section 7)
- [x] 6.3 The form sends the address it shows, "Replace credential" names it, a `409` reads the list again, its message wraps
- [x] 6.4 Mutation: ignore `expectedBaseUrl`, and show it red

## 7. The request names its address
- [x] 7.1 Red first: a request with neither `expectedBaseUrl` nor `baseUrl` is refused (session and token), the edit sequences of D3, and the form's message after a conflict
- [x] 7.2 `PUT .../credential` with neither field is `400`, nothing written; an absent, `oauth2` or pending Connector keeps its answer; every client in the repository sends a field
- [x] 7.3 After a conflict the form says that the address changed and names it
- [x] 7.4 Mutation: accept the missing field, and show it red
