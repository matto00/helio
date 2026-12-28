## Why

A run, a dry run or a step preview over a Google Sheets source whose access was revoked says only "Pipeline execution failed". The fixed Sheets texts are not
known to `SourceReadLimits.isLimitError`, so the run replaces them. The user is not told that they have to reconnect.

## What Changes

- One object, `GoogleSheetsMessages`, holds every fixed text a Sheets read can end with; `isLimitError` recognises them all through it.
- Runs (manual, dry, scheduled), step previews, run history and Home show these texts, with the source's name in front.
- A direct request (preview, refresh, infer, sample) answers `422` for the texts someone has to act on and `503` with `Retry-After` for "unavailable right now".
  Both were `502`. The wrong-shape texts of a header row are shared with plain REST sources that use `rowShape: header_row`, so those move too.
- The two connect texts say who can reconnect and where, because an editor of a shared pipeline now sees them.
- A read that Google refuses with `401` (access revoked while the stored access token still looks valid, up to an hour) ends in the same reconnect text instead
  of `HTTP 401: <Google's reply>`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `google-sheets-source`: the fixed read messages, where they show and which status they answer; `401` from Google reads as revoked access.

## Impact

Backend only: `domain/connectors` (new `GoogleSheetsMessages`, `GoogleSheetsRequestGuard`, `RestConnectorResolver`, `RestRequestComposer`, `RestSignIn`, `RestRowShape`),
`services/googlesheets/GoogleSheetsConnectorTokenSource`, two short edits in `SourceReadLimits`. Fixture strings in one frontend and one helio-mcp test, the API
contract skill and the connectors' `GOOGLE-SHEETS.md`. No migration, no flag change, no new route.
