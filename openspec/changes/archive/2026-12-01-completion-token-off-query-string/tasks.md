## 1. Red first

- [x] 1.1 Write the Tests group's specs (4.1-4.4) against the current code, run them, and commit the red output as .txt under the change dir before any implementation

## 2. Backend and contract

- [x] 2.1 Add `CompletionLookupRequest(token)` protocol + JSON format; verify it compiles and round-trips in the seam spec
- [x] 2.2 Replace the GET handler in `ConnectorCompletionRoutes` with `POST /api/connectors/completion/lookup` (body `{token}`), service untouched; add the path-scoped `handleRejections` (design D4a) on lookup and submit; update class/route doc comments; verify 4.1 and 4.2 pass
- [x] 2.3 Add `schemas/sources/completion-lookup-request.schema.json` and `shared-test-fixtures/connectors/completion-lookup-request.json`; update `pending-connector-auth-shape-response.schema.json`'s description to the POST lookup; verify schema-drift check passes
- [x] 2.4 Update `PublicRouteOwnerIdLeakApiSpec` GET cases to the POST lookup; verify the spec passes

## 3. Frontend

- [x] 3.1 `getPendingConnectorAuthShape` posts `{token}` to `/api/connectors/completion/lookup`, no params; update doc comments in service and page; verify 4.3 passes
- [x] 3.2 Add `<meta name="referrer" content="strict-origin">` to `frontend/app.html` immediately after `<meta charset>`; verify 4.4 passes

## 4. Tests and guards

- [x] 4.1 `CompletionTokenNoLogSinkSpec` (design D4): root ListAppender, every logger at ALL, `pekko.loglevel=DEBUG`, classic-bus sentinel drain + DEBUG positive control, over the real ApiRoutes; body group: no log event and no response body contains a body token (truncated-JSON and non-JSON bodies on both paths); query probes (own tokens): never honoured, removed GET not 200
- [x] 4.2 Lookup refusal spec: unknown / expired / consumed / superseded / never-existed byte-identical status+body; 200 body keys exactly the auth shape (a Connector with defaultHeaders set shows none); seam fixture accepted
- [x] 4.3 Jest seam test: the client request equals the shared fixture (POST, URL without query, body); page test still renders the field
- [x] 4.4 e2e `hel1010-completion-token-transport.spec.ts` (design D5): no backend-bound request URL or Referer contains the token; field renders; cleanup by exact id
- [x] 4.5 Mutations M1-M6 (design D4/D4a/D5): apply each, record red, revert; record M3-without-override and M3c as green controls; commit transcripts as .txt
- [x] 4.6 Run full affected spec files (backend shards, frontend jest, the e2e) green; lint/typecheck/format clean
