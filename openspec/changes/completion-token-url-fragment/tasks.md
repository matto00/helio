## 1. Red first (commit before any implementation)

- [x] 1.1 Add `shared-test-fixtures/connectors/completion-url.json` (token containing `+`, `/`, `=`; `completionUrl` with `#token=` and the `encodeURIComponent` form)
- [x] 1.2 helio-mcp seam test (run from the repo root) driving the real `createPendingConnector` with a stubbed HTTP client: asserts the minted `completionUrl` equals the fixture and contains no `?`
- [x] 1.3 Frontend `ConnectorCompletionPage.test.tsx` cases: fixture URL → lookup called with the exact fixture token; location afterwards has empty search and hash; legacy `?token=` still works and is stripped; no-token message asserts the new reopen-guidance text itself
- [x] 1.4 e2e `hel1010-completion-token-transport.spec.ts`: fragment link → no request to any host carries the token in its URL, address bar stripped; legacy query link still completes and is stripped
- [x] 1.4a e2e positive control: assert the document request (`resourceType() === "document"`, pathname `/connectors/complete`) was recorded; in the legacy test exclude only that document request by identity. Poll the stripped address bar (`toHaveURL`/`expect.poll`). State in the spec comment and PR that Playwright strips fragments from `request.url()`, so the e2e proves no token in any path/query, while non-transmission of the fragment itself is a browser guarantee
- [x] 1.4b Optional: derive the e2e fragment URL from the seam fixture's format with the live minted token swapped in
- [x] 1.5 Run each on main code, record the red output as `.txt` in this change dir, and commit it

## 2. Implementation

- [x] 2.1 helio-mcp `helioApi.ts` mint `#token=` (one expression + doc comment only; HEL-547 edits elsewhere in the file) and `connectorHandlers.test.ts` fixture string (`types.ts` needed no edit: it never named `?token=`)
- [x] 2.2 `ConnectorCompletionPage.tsx`: fragment-first, query-fallback read into state; replace-navigate to `/connectors/complete`; reopen guidance; header comment
- [x] 2.3 `schemas/sources/completion-token-response.schema.json` description text (run whatever schema-drift check the hook runs)

## 3. Verification

- [x] 3.1 Full spec files green: helio-mcp seam + connectorHandlers tests, ConnectorCompletionPage test, both completion e2e specs (hel1010, hel1923)
- [x] 3.2 Mutations, each run red then restored, recorded as .txt: (a) mint `?token=` again; (b) remove the strip; (c) remove the legacy query fallback; (d) parse the hash without decoding / with a naive split; (e) read the token from `location` on every render instead of capturing it in state (the form must then lose the token after the strip, and the lookup/submit test goes red)
- [x] 3.3 Lint, typecheck, format, pre-commit hook pass

## Standing Constraints

- [x] Cycle 2 (skeptic-final-1): adopt a token arriving after mount, keyed form reset, regression tests, e2e step, spec scenario
