## Skeptic Report — final gate (round 3, skeptic-final-3.md)

I reviewed `85ad8ed1637970ecefbabf9961672cea305b2ea1` against base `d8260a94772ba6ca4579c0c0edfe515b79185792`. I resolved the base live with `resolve-review-base.sh`. It is the merge base, and `origin/main` has not moved past it.

The change ships. The round 2 request is fixed. The two items added to this round both work against the real server: the toast for a late create, and Sheets shipping off. I found no functional, contract or design defect that blocks.

Evidence root `E` = `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/skeptic3`

### What I verified (with evidence)

**Round 2 request (split the 474-line e2e spec).** It is fixed.
- The old spec is now `e2e/support/hel514Sheets.ts` (96 lines) and three specs of 123, 170 and 182 lines.
- No file this PR creates or grows is past 400 lines. The largest are:
  - `AddSourceModal.tsx`: 399 lines (318 at base).
  - `App.tsx`: 395 lines.
  - `googleSheetsSource.test.ts`: 386 lines.
  - `helio-mcp/README.md`: 584 lines, the same as at base, so it did not grow.
- I measured each changed file with `wc -l` against `git show <base>:<file>`.

**Rulings since the brief.**
- `git diff <base>...HEAD -- .github/workflows/cd-backend.yml` is empty. The env-vars row says the value stays unset in production.
- On the lane backend, Connect answered the real `503`. The panel then said "Google Sheets is not available yet." Focus moved into the panel (`.google-sheets-grant`), and Create stayed disabled (`E/unavailable-desk-dark.png`).
- Nothing was saved to session storage on the 503: `helio.googleSheets.return` was null.

**Client against the server's real answers.** I checked the code, then ran it live.
- I read the Scala code (`AuthProtocol.scala:73-78`, `GoogleSheetsOAuthRoutes.scala`):
  - The start route answers `authorizationUrl`.
  - The 503 body is `{message, code: "GOOGLE_SHEETS_UNAVAILABLE"}`.
  - The status route answers `{connected, scopes?, grantedAt?, updatedAt?}`.
  - The callback goes to `/home?googleSheets=<status>`.
  - `googleSheetsGrantService.ts` reads exactly these fields.
- With my own Chromium on port 5946, the lane DB `helio_hel514` (I checked the user row there and not in `helio`) and a throwaway user:
  - Connector from the Sheets empty state ("+ Create new Connector", Enter in Name). The real `GET /api/connectors` row is:
    - `config {authType: oauth2, oauthProvider: google_sheets, brand: google_sheets}`
    - base URL `https://sheets.googleapis.com/v4`
    - no credential field
    - the form selected the new connector.
  - The base URL field is `readOnly`, and the credential and advanced sections are hidden (`E/create-connector-desk-light.png`). The file name says light, but the capture is dark.
  - Only the grant status `GET` was stubbed, in-page by an XHR override. This is the D7 boundary, because a real grant needs Google.
  - Keyboard create, with every field valid and two Enters in Range:
    - Exactly one `POST /api/sources`.
    - The real backend created the source and answered `fetchError` "Google Sheets is not connected: connect your Google account, then try again".
    - The form showed it in one `role="alert"` banner, with focus on the "Source created, not yet read" group, Reconnect and Disconnect, and no Create (`E/unread-desk-dark.png`).
    - Reconnect then got the real 503 and showed the curated state.
  - Disconnect sent the real `DELETE` and got `204`. The panel went to Connect, focus moved to Connect, and Create was disabled.
  - Round trip:
    - Connect saved the return record. The start answer was stubbed with the real shape.
    - The browser went to accounts.google.com. Google rejected the stub request, and no credential was involved.
    - I then loaded the real callback target `/home?googleSheets=connected`.
    - It landed on `/sources` with one dialog. The Google Sheets tile was checked. The name, connector, link, tab `Q4 'data'` and range were restored, and the toast said "Google Sheets connected. Your form is back as you left it." (`E/return-desk-dark.png`).
    - The stored record was gone afterwards.

**Late create (new this round).**
- I delayed the real `POST /api/sources` by 6 s and switched to the REST API tile 300 ms after Create.
- The dialog stayed on REST API. A warning toast said `Created "Late sheet", but the sheet could not be read yet: Google Sheets is not connected: ...` with the real server text.
- The source is in the list.
- The code (`GoogleSheetsSourceForm.tsx:175-188`) calls no `onClose`, `onCreated` or selection once the form has unmounted.
- My first try was not a valid test of this. The response came back before my click, because tool latency was higher than the 2.5 s delay. I re-ran it with a longer delay, and the result above is from that run.

**Ticket ACs and fold-ins.**

| Item | Evidence |
| --- | --- |
| End to end from the UI, with the grant handoff | Live run above, up to Google's own page |
| MCP tool | `googleSheetsSource.ts`. Connector rows are mapped by field, the connector is created with a literal empty credential, the envelope is passed through, and the grant note comes from the status route, never from the `fetchError` text. helio-mcp jest: 131 suites, 1362 tests pass (`E/jest-mcp.txt`) |
| Tile through the brand registry | `ConnectorBrandRegistry.scala`, `connectorBrands.ts`, `brandForms.ts`. The tile renders last in the picker |
| Jest for the form | `GoogleSheetsSourceForm*.test.tsx` and 30 related suites: 278 tests pass (`E/jest-frontend.txt`) |
| Backward compatible | `ConnectorAuthShape.brand` is optional, and the parse/write round-trip spec passes. PATCH carries the stored brand |
| Fold-in 1 | `CreateConnectorModal`, `InlineConnectorSetup` and `ConnectorSelectField` take a brand, with no brand-id branch. `ConnectorBrandRules` validates the brand |
| Fold-in 2 | Generic `sheet` icon. The logo check is recorded in `leftovers.md` |
| Fold-in 3 | Live run above |
| Fold-in 4 | Superseded by the ruling. Verified above |
| Fold-in 5 | (b) is fixed (`EditConnectorModal`). (a), (c) and (d) are in `leftovers.md` |
| Fold-in 6 | Tests only. I found no deploy |

**Constraints.**
- `RestRowShape.scala` is not in the diff.
- No added code branches on `fetchError` wording. The only matches are tests that assert the text is shown, or that it is not parsed.
- Every line the diff removes from `main` is outside the change dir. Each one is a replaced line in this branch's own files or docs; no file is deleted. The HEL-2203 bound text in the api-contract skill is still there, word for word.

**Gates I ran myself.**

| Gate | Result |
| --- | --- |
| Playwright, 2 workers: the 3 `hel514-google-sheets-*` specs and `hel2181-add-source-brand-tiles`, lane DB | 19 of 19 pass (`E/e2e.txt`) |
| Frontend jest, 3 workers, Sheets, connectors, AddSourceModal, return and session suites | 30 suites, 278 tests pass |
| helio-mcp jest (root config) | 131 suites, 1362 tests pass |
| `npm --prefix frontend run typecheck` | exit 0 (`E/typecheck.txt`) |
| sbt: `ConnectorAuthShapeSpec`, `ConnectorBrandRegistrySpec`, `ConnectorBrandRoutesSpec`, `GoogleSheetsConnectorRoutesSpec`, `GoogleSheetsOAuthCallbackSpec`, `CredentialSurfaceEnumerationSpec` | 67 tests pass (`E/sbt.txt`) |

I did not run the full backend suite or the full e2e suite. For the rest I relied on evaluation-8 and evaluation-9. Their pasted shard totals are unambiguous, and PR CI is the full check.

**Design.**
- I looked at desktop 1280 and phone 390, in dark and light (`E/connected-desk-light.png`, `E/errors-phone-light.png` and the dark captures above).
- Every new rule uses tokens (`--space-2`, `--text-sm`, `--app-text-muted`).
- The form reuses the shared pieces: `FormField`/`TextField`, `InlineError`, `add-source-modal__*` buttons and `ConnectorSelectField`.
- Field errors are marked and linked with `aria-invalid` and `aria-describedby`.
- The tile matches its neighbours in both themes. Nothing overflows at 390 px.

### Verdict: CONFIRM

### Non-blocking notes

- **Focus is lost after creating a connector from the empty state.** The empty-state "+ Create new Connector" button is replaced by the picker, so focus falls to `<body>`. The REST tile has the same structure on `main`, so this predates the PR.
- **The connector note reads oddly while connected.** It says "read with your Google Sheets account, once you connect it" even when the grant is connected.
- **Validation order is not field order.** Submitting with no connector and a bad spreadsheet value shows the spreadsheet error first, then "A Connector is required." on the next submit, although the Connector field sits above Spreadsheet. "A Connector is required." is also plain text at the foot of the form, with no live region. This matches the REST form's existing pattern.
- **The pinned base URL does not look read-only.** In the Add connector modal it is `readOnly` but styled like an editable field.
- **The modal keeps the name after a late create.** It is shared across tiles, so "Late sheet" stays in the name field and a second source with that name can be created. The driver ruled this out of scope.
- **Two files sit at the size limit.** `AddSourceModal.tsx` (399 lines) and `App.tsx` (395) will need a split on their next growth.
