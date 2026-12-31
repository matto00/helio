## Main code: a busy Google, and the limit on the check of a refused token

- `backend/src/main/scala/com/helio/domain/connectors/GoogleSheetsMessages.scala` — new text `TooManyRequests`; `isUpstream` holds it, so a direct read answers `503`
- `backend/src/main/scala/com/helio/domain/connectors/RestSignIn.scala` — `429` and `500` to `599` end in a fixed text
- `backend/src/main/scala/com/helio/infrastructure/persistence/googlesheets/GoogleSheetsGrantRepository.scala` — `claimRefusalCheck`, one conditional `UPDATE`
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsTokenProvider.scala` — a refused token is refreshed only when the claim succeeds
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorTokenSource.scala` — comment only

## Main code: disconnect ends the access at Google

- `backend/src/main/scala/com/helio/services/googlesheets/GoogleTokenClient.scala` — `revoke`: address beside the token endpoint, form body, 5 seconds, own pool, never fails
- `backend/src/main/scala/com/helio/services/googlesheets/GoogleSheetsGrantService.scala` — `disconnect` removes the grant, then revokes its refresh token
- `backend/src/main/scala/com/helio/api/GoogleSheetsWiring.scala` — the service gets the credential repository
- `backend/src/main/scala/com/helio/api/routes/googlesheets/GoogleSheetsOAuthRoutes.scala` — `204`, or `200` with `endedAtGoogle` false
- `backend/src/main/scala/com/helio/api/protocols/auth/AuthProtocol.scala` — `GoogleSheetsDisconnectResponse`
- `schemas/auth/google-sheets-disconnect-response.schema.json` — its contract
- `frontend/src/features/sources/googleSheets/googleSheetsDisconnectText.ts` — both new texts and the Settings effect
- `frontend/src/features/sources/googleSheets/googleSheetsGrantService.ts` — reads whether Google confirmed
- `frontend/src/features/sources/googleSheets/googleSheetsGrantApi.ts` — turns an unconfirmed answer into the notice
- `frontend/src/features/sources/googleSheets/GoogleSheetsGrantPanel.tsx` — the sentence beside Disconnect in Add source
- `frontend/src/features/sources/oauthGrant/useOAuthGrant.ts` — `notice`
- `frontend/src/features/sources/oauthGrant/OAuthGrantPanel.tsx` — `disconnectNote` and the notice
- `frontend/src/features/settings/ui/useConnectedAccount.ts` — passes the notice through
- `frontend/src/features/settings/ui/ConnectedAccountRow.tsx` — the notice in the focused status paragraph
- `frontend/src/features/settings/ui/connectedAccountProviders.ts` — the Google Sheets effect text

## Docs

- `backend/src/main/scala/com/helio/domain/connectors/GOOGLE-SHEETS.md` — the two statuses, the retry of a `429`, the 10-minute limit, disconnect
- `.claude/skills/helio-api-contract/SKILL.md` — the same, what `updatedAt` means, the two answers of `DELETE`

## Tests

- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsGrantFixture.scala` — `ageGrant`, the stub's `revokeImpl`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadFixture.scala` — stub modes `409`, `429`, `503`; injected retry timing; expected request counts
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadMessageSpec.scala` — `429`, `500`, `503` on every surface; the quoting case now uses `409`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsRefusalSpec.scala` — busy text on infer, test and create; log lines; the 10-minute limit; grants aged
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsTokenProviderSpec.scala` — two instances start one refresh
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleTokenClientSpec.scala` — the revoke against a local server
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsOAuthStartSpec.scala` — disconnect through the route
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsGrantConcurrencySpec.scala` — a grant replaced while disconnecting
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsRedactionSpec.scala` — the unconfirmed answer
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsDriverReadSpec.scala` — redaction proof moves to `409`
- `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsMessagesSpec.scala` — the second `503` text
- `backend/src/test/scala/com/helio/services/sources/GoogleSheetsRefreshSpec.scala` — a `500` on refresh is now the unavailable text
- `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala` — redaction proof moves to `409`; grant aged in the `401` test
- `frontend/src/features/sources/googleSheets/googleSheetsGrantService.test.ts` — the two answers
- `frontend/src/features/sources/googleSheets/useGoogleSheetsGrant.test.tsx` — the notice
- `frontend/src/features/sources/googleSheets/GoogleSheetsGrantPanel.test.tsx` — the sentence and the notice
- `frontend/src/features/settings/ui/ConnectedAccountsSection.test.tsx` — the effect text and the unconfirmed status
- `frontend/src/features/sources/googleSheets/GoogleSheetsSourceForm.test.tsx` — the stubbed disconnect answers `true`

## Change folder

- `openspec/changes/google-sheets-before-switch-on/red-run.txt` — raw red run, a busy Google and the limit
- `openspec/changes/google-sheets-before-switch-on/red-run-disconnect.txt` — raw red run, disconnect (backend)
- `openspec/changes/google-sheets-before-switch-on/red-run-disconnect-frontend.txt` — raw red run, disconnect (Jest)
- `openspec/changes/google-sheets-before-switch-on/removed-tests.json` — one replaced test
- `openspec/changes/google-sheets-before-switch-on/mutation-check-kept.txt` — the red run `removed-tests.json` names

## New user-facing text (owner's list)

- "Google Sheets is getting too many requests right now; try again in a few minutes"
- "Google Sheets is unavailable right now; try again shortly" (existing text, now also for Google's `5xx` to a read)
- "If you disconnect, other Helio accounts that use the same Google account lose access to Google Sheets too and must reconnect."
- "Helio deleted its copy of the access, but Google did not confirm that it ended. You can remove Helio in your Google Account, among the apps connected to it."

## Files shared with other branches (read with git, 2026-12-31)

- `.claude/skills/helio-api-contract/SKILL.md` — HEL-2330 and HEL-2258
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadMessageSpec.scala` — HEL-2258
