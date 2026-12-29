## Why

A Google Sheets user whose access ended has no Reconnect on the source's page, and one who connected while the feature was on cannot disconnect
once it is off. A run over a sheet that Google refuses, or whose header repeats a name, says only "Pipeline execution failed" (HEL-2313).

## What Changes

- The page of a Google Sheets source says when the source can't be read because of the Google connection, and offers Connect or Reconnect there. The
  user comes back to that page. It is HEL-2283's Twitch notice, made to take a provider.
- Settings > Connected accounts lists Google Sheets beside Twitch, with Disconnect, whether or not `googleSheets` is on.
- `GET /api/google-sheets/oauth` answers the caller's own yes or no while the flag is off, as Twitch's does since HEL-2283. Everything else stays refused.
- Four new fixed texts (no access, not found, wrong tab or range, repeated header) replace Google's reply and the column name on every read: run, dry
  run, step preview, source preview, refresh, infer and a create's `fetchError`. Each answers `422`. A connection test, which reads
  Google's status and never the rows, says the first three.
- Connecting Google Sheets always lets the user choose the Google account (`prompt=select_account consent`).
- One log line per refused read keeps the causes apart, now that Google's reply is gone from the answers.
- The two connect texts name the source's page instead of Add source.
- When Google answers a read with `401`, Helio checks the connection at once, so a revoked one stops reading as connected and the page offers Connect.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `google-sheets-source`: the four fixed texts and their status; where the connect texts point; the check after a `401`; the repeated header text.
- `google-sheets-oauth-grant`: reconnect from the source's page, disconnect in Settings, status while the flag is off, the account choice at Google.
- `google-sheets-source-ui`: a return to the source's page opens no Add source modal.
- `twitch-oauth-grant`: Settings > Connected accounts has a row per provider.
- `google-sheets-feature-flag`: the status route is no longer refused while off.

## Impact

Backend: `domain/connectors` (`GoogleSheetsMessages`, `RestSignIn`, `RestRowShape`, `ConnectorTokenSource`), `services/googlesheets`, `GoogleSheetsOAuthRoutes`.
Frontend: `features/sources/oauthGrant` (new shared notice), `features/sources/{twitch,googleSheets,ui,hooks}`, `features/settings`. Docs: the API contract skill,
`docs/feature-flags.md`, `GOOGLE-SHEETS.md`. A plain REST source with `rowShape: header_row` gets the repeated-header text and its `422` too. No migration, no flag
change, no new route, no response shape change.

Non-goals: turning the flag on; revoking the token at Google on disconnect; Google's `429` and `5xx`; showing which Google account is connected (the grant does not
ask for it).
