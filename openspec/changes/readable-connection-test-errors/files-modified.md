- `backend/src/main/scala/com/helio/domain/connectors/ConnectionTestFailure.scala` — new pure builder of the readable test message (status, hint, JSON message, transport reason), redaction, log excerpt, 15 s `TestDeadline`
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` — `issueTest` builds the message, races the deadline, writes the one warn log line (host, connector id, status/exception, content type, redacted excerpt)
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` — passes the connector id and an injectable `connectionTestDeadline` (default 15 s) to `issueTest`
- `backend/src/main/scala/com/helio/services/sources/ConnectionTest.scala` — `restUserFacing`, the last guard of a REST test message
- `backend/src/main/scala/com/helio/services/sources/SourceInferTestOps.scala` — applies `restUserFacing` to both REST branches of `testRest` (SQL untouched)
- `backend/src/main/scala/com/helio/domain/connectors/RemoteErrorText.scala`, `RestResponseReads.scala` — comments only: `HTTP <code>: <body>` is fetch-only now
- `backend/src/test/scala/com/helio/api/routes/sources/DataSourceRoutesConnectionTestErrorsSpec.scala` — route-level spec against real local fixture servers (301/500/401/echo/hung/refused/TLS/477/DNS)
- `backend/src/test/scala/com/helio/domain/connectors/ConnectionTestFailureSpec.scala` — unit spec: every branch, redaction, guard, deadline vs configured request-timeout
- `backend/src/test/scala/com/helio/domain/connectors/ConnectionTestFailureWireSpec.scala` — classifier against real Pekko exceptions, the log line, the late-response case
- `backend/src/test/scala/com/helio/domain/connectors/RestApiConnectorDriverErrorCapSpec.scala`, `RestApiConnectorDriverSpec.scala`, `RestRateLimitRetrySpec.scala`, `backend/src/test/scala/com/helio/services/assistant/AssistantToolExecutorRemoteErrorCapSpec.scala` — existing specs that asserted the old connection-test text (`HTTP <code>: <body>`, `Request failed`) now assert the readable message; fetch-path assertions are unchanged
- `frontend/src/features/sources/services/connectionTestErrorText.ts` (+ `.test.ts`) — the one helper for test-failure text
- `frontend/src/features/sources/ui/TestConnectionAffordance.tsx` (+ test), `frontend/src/features/connectors/ui/ConnectorsPage.tsx` (+ `ConnectorsPage.testConnection.test.tsx`), `frontend/src/features/sources/ui/AddSourceModal.restApi.test.tsx` — both UI paths use the helper; the folded toast keeps the connector name in front
- `frontend/src/features/sources/services/connectionTestErrorText.test.ts` — helper tests
- `frontend/src/features/sources/ui/TestConnectionAffordance.test.tsx` — inline path tests
- `frontend/src/features/connectors/ui/ConnectorsPage.testConnection.test.tsx` — folded toast path tests
- `.claude/skills/helio-api-contract/SKILL.md` — the test-message contract
- `openspec/changes/readable-connection-test-errors/` — change artifacts, red evidence (`red-*.txt`), `mutations.txt`

## Notes for the PR

- Possible over-redaction (design Risks, skeptic note 6): redaction is by value, so a word in an upstream's JSON message that equals a header value part or a query value of 4+ characters is replaced by `[redacted]` (seen in the route test: a query value `json` blanked the word `json`; a `Bearer`/`Basic` scheme word counts as a header part). Accepted: the floor is 4 characters.
- The shared fallback text changes on the SQL form too: `Connection test failed.` is now `The connection test failed.` (SQL messages themselves are untouched).
- The folded-menu toast is `Connection to "<connector>" failed: <the same message as inline>`, so a toast that outlives the menu still names its connector (skeptic note 4).
- Design claim corrected by evidence: `599` is a registered Pekko status ("Network connect timeout error"), so the unregistered-code test uses 477.
- Design claim corrected by evidence: the route testkit does not apply the server's `request-timeout`; "200 not 503" in production rests on `ConnectionTestFailureSpec` (deadline < configured request-timeout) plus the route test showing the deadline answer is a `200`.
- Hook: the pre-commit hook stops at root `eslint .` on gitignored `scripts/concertino/**/*.cjs` (CON-313, 24 errors, not this diff); the other steps were run by hand and commits were made with `git commit -n`.
