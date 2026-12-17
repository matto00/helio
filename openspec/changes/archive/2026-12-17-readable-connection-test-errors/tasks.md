## 1. Red evidence

- [x] 1.1 Probe unchanged code against real local servers (D7 cases); record the Pekko exception class/message per transport case; stop each server by exact PID (probe output: `red-1-transport-probe.txt`; the fixture servers are bound inside the specs and unbound in `afterAll`, no external PID)
- [x] 1.2 Write the route-level red spec (D7) and the frontend tests for the three UI paths; commit the verbatim red runs as `.txt` (`red-2-route-spec-unchanged-code.txt`, `red-3-frontend-unchanged-code.txt`)

## 2. Backend

- [x] 2.1 Add `ConnectionTestFailure` (`forStatus`, `forException`, `excerpt`, `redact`, `TestDeadline`) beside `RemoteErrorText` (D1-D3a, D4a)
- [x] 2.2 Use it in `RestRequestIssuer.issueTest`: non-2xx, transport failures, the 15 s deadline, the D5 warn log with host and connector id
- [x] 2.3 Add `ConnectionTest.restUserFacing` and apply it to both branches of `SourceInferTestOps.testRest` only (D4)
- [x] 2.4 Update existing specs that assert the old test-path text, only where they cover `issueTest`

## 3. Frontend

- [x] 3.1 Add `connectionTestErrorText` in `features/sources/services/` and use it in `TestConnectionAffordance` and `ConnectorsPage.handleTestConnectionFromMenu` (D6)

## 4. Docs

- [x] 4.1 Add one sentence on the test message and deadline to `.claude/skills/helio-api-contract/SKILL.md`
- [x] 4.2 Check `ConnectorDriver.scala`'s fetch-error-envelope doc and any comment citing `HTTP <code>: <body>` for the test path; keep them true

## 5. Tests

- [x] 5.1 Unit spec for `ConnectionTestFailure`: status classes, unregistered status (477; 599 is registered in Pekko), Location host, JSON paths, `<`/`>` drop, bounds, cause-chain walk, connect-timeout guard, deadline below configured request-timeout
- [x] 5.2 Route-level spec (D7) green: 301, 500, 401 nested JSON, echo of bare bearer token / API-key header / query value (raw and encoded) in JSON and HTML, hung (200 not 503), refused, TLS; DNS labelled as regression guard
- [x] 5.3 Guard spec: every D2/D3/D3a output and curated REST message passes unchanged; markup or over-long text becomes the generic message
- [x] 5.4 Log spec: host, connector id, code, content type, bounded redacted excerpt; never a header or credential
- [x] 5.5 Mutation of each branch turns a test red; record the mutations (`mutations.txt`)
- [x] 5.6 Frontend tests: inline, folded toast and Add Source paths render the same text for `ok = false` and for a thrown request
- [x] 5.7 UI check in the running app, both themes, 390 and 1280 px, `/connectors` and the Add Source modal (performed by the evaluator, see the UI check section of `evaluation-1.md`)
