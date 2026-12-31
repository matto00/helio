### Backend

- [x] 1.1 Commit the red run of 2.1 to 2.3 first (raw runner output as `.txt` in this folder), before any main code
- [x] 1.2 `GoogleSheetsMessages`: add `TooManyRequests` (design D1), to `Exact` and to `isUpstream`; correct the header comment
- [x] 1.3 `RestSignIn.scala`: map `429` and `500` to `599` in `sheetsRefusal`; correct the class comment
- [x] 1.4 `GoogleSheetsGrantRepository.claimRefusalCheck` (design D2), one conditional `UPDATE`
- [x] 1.5 `GoogleSheetsTokenProvider.refreshIfStillStored`: claim after the token comparison, refresh only on `true`; correct the comments, `ConnectorTokenSource.refused` too
- [x] 1.6 `GOOGLE-SHEETS.md` (item 6) and `.claude/skills/helio-api-contract/SKILL.md`: the two statuses, the retry of a `429` before its text, the limit of the check, what `updatedAt` means
- [x] 1.7 Commit the red run of 3.1 to 3.3 (point 2, raw output as `.txt` in this folder) before its main code
- [x] 1.8 `GoogleTokenClient.revoke` and the derived `revokeEndpoint` (design D3), the test stub's `revokeImpl`
- [x] 1.9 `GoogleSheetsGrantService.disconnect` (design D3) and the route's two answers, with the schema in `schemas/auth/`
- [x] 1.10 `GOOGLE-SHEETS.md` and the contract skill (`DELETE`: ends the access at Google, the two answers, other Helio accounts); state the 10-minute window of 1.5 in the skill

### Frontend

- [x] 1.11 `useOAuthGrant` `notice`, `useConnectedAccount`, `ConnectedAccountRow`, `OAuthGrantPanel` `disconnectNote` and notice (design D4)
- [x] 1.12 `googleSheetsGrantService.ts` and `googleSheetsGrantApi.ts`: read the answer; both texts in one file; the Settings effect text and the panel wording

### Tests

- [x] 2.1 `GoogleSheetsReadMessageSpec`: `429`, `500` and `503` on every surface with `503`, `Retry-After`, the stored run error and nothing leaked; for `429` with an injected `RestRetryTiming` whose sleep is fake, and an expected request count per surface (4 on dry run, step preview and run, 1 on preview and refresh); the at-most-one rule stays for every other cause; replace the 500 case of "keep a refusal that quotes Google out of a run" by a status with no fixed text (`409`)
- [x] 2.2 `GoogleSheetsRefusalSpec`: Google keeps refusing refreshed tokens (one refresh, then the next after 10 minutes, aged by SQL), the same after a failed and a thrown check; the log line for `429` and `500`; infer, connection test and create for `429`
- [x] 2.3 Two `GoogleSheetsTokenProvider` instances over one database: one after the other with a FAILING refresh, and overlapping with the refresh held open, start one refresh (both red first; with a working refresh the sequential case is green today, so don't claim it as red)
- [x] 2.4 Move the quoting `500` of `GoogleSheetsDriverReadSpec` (`/broken`) and `GoogleSheetsSourceFlowSpec` (`broken`) to `409`, `[redacted]` assertions unchanged
- [x] 2.5 Age by SQL the grants of `GoogleSheetsRefusalSpec`, of `GoogleSheetsSourceFlowSpec`'s 401 test, and the RECONNECTED grant in "leave a grant that replaced the refused token alone"; update `GoogleSheetsRefreshSpec`'s failed refresh and `GoogleSheetsMessagesSpec`
- [x] 2.6 Mutations, each shown red and reverted: drop the token comparison, drop the 10-minute condition, drop the claim, drop `429` from the map, drop `TooManyRequests` from `isUpstream`
- [x] 2.7 Run the changed specs and every other Google Sheets spec
- [x] 3.1 `GoogleTokenClientSpec` against its local server: `200`; `400 invalid_token`; other `400`; `500`; a refused connection; a reply that never ends and one that never starts, inside a shortened limit; the token is in the body and not in the address; nothing of token or reply in the log
- [x] 3.2 `GoogleSheetsOAuthStartSpec` (or a new sibling if it passes 400 lines): `204` and one revoke with the removed grant's refresh token; `200 {"endedAtGoogle": false}` when Google fails or hangs, rows gone, also before Google answers; no grant asks Google nothing; a token that can't be decrypted; a database failure asks Google nothing; the flag off; another user's grant untouched
- [x] 3.3 `GoogleSheetsGrantConcurrencySpec`: a reconnect between the read and the removal ends with no rows and the revoke of the token removed; extend `GoogleSheetsRedactionSpec` with the unconfirmed answer; a schema check of the body as the neighbouring specs do
- [x] 3.4 Jest, extending the existing files: the service's two answers, `useGoogleSheetsGrant`, the panel (note with and without Reconnect, notice, none for Twitch), Settings (effect text, the unconfirmed text in the focused status paragraph, a plain disconnect without it)
- [x] 3.5 Mutations, each shown red and reverted: revoke before removal, no deadline, treat every answer as confirmed, revoke the access token instead, skip the retry of a replaced grant, drop the notice in `useConnectedAccount`
- [x] 3.6 After main is merged: the changed specs, then one full backend suite through the lock, lint, type check and format
