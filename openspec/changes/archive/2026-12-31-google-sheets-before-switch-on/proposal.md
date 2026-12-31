## Why

Google Sheets is still off for everyone. Before it goes on, three gaps found by HEL-2293 have to close: a busy Google is not
named, disconnecting leaves Helio listed in the user's Google account, and refused reads refresh without a limit.

## What Changes

- A read that Google answers with `429` or a `5xx` ends in a fixed text that says so and that trying again helps, on
  every surface, a run and its stored error included. Today a run says "Pipeline execution failed".
- **API**: a direct read of a Sheets source then answers `503` with `Retry-After` (today `502` with Google's reply).
- A refused read (`401`) can start a refresh of the stored token at most once in 10 minutes per user, whatever the
  outcome of that refresh and however many backend instances run. Today every refused read starts one.
- Disconnect ends the access at Google too. Helio's own copy goes first and always; Google then has 5 seconds. When Google
  does not confirm, the user is told so and where to remove Helio.
- **API**: `DELETE /api/google-sheets/oauth` answers `204` as today, and `200 {"endedAtGoogle": false}` when Google did not
  confirm.
- One sentence beside both Disconnect buttons: other Helio accounts on the same Google account lose access too.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `google-sheets-source`: the `429`/`5xx` texts and status; the time limit on the check of a refused token.
- `google-sheets-oauth-grant`: disconnect ends the access at Google; what the user is told.

## Non-goals

- Switching the `googleSheets` flag on.
- Changing the retry of a `429`. The engine's reads (run, dry run, sample, step and Output previews) already send up to 4
  requests under the default rate-limit settings; preview, refresh, infer, connection test and create send one. The new
  text appears when the last of them is refused.
- Reads that end without an HTTP answer from Google (connection failure, time limit).
- A new control or a changed layout. A migration.
- Ending the old access on a reconnect: it would end the new one too when the Google account is the same.
- Trying again later when Google did not confirm: Helio no longer holds the token.

## Impact

- Backend: `GoogleSheetsMessages`, `RestSignIn.scala`, `GoogleSheetsTokenProvider`, `GoogleSheetsGrantRepository`.
- Backend, disconnect: `GoogleSheetsGrantService`, `GoogleTokenClient`, `GoogleSheetsOAuthRoutes`, `GoogleSheetsWiring`.
- Frontend: the Google Sheets grant service, API and panel, `oauthGrant/`, Settings > Connected accounts.
- Contract: a new schema in `schemas/auth/`.
- Docs: `GOOGLE-SHEETS.md`, the API contract skill.
- Callers of the API see `503` where they saw `502` for a busy or failing Google. The flag is off for every tier, so
  nobody is affected today.
