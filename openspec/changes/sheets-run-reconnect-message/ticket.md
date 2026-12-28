# HEL-2266: A run on a revoked Google Sheets connection only says "Pipeline execution failed"

## Description

When Google Sheets access has been revoked, a pipeline run should tell the user to connect again. It shows "Pipeline execution failed" instead, because a run keeps a source's error text only when `SourceReadLimits.isLimitError` recognises it. The Sheets texts in `GoogleSheetsConnectorTokenSource` (for example "Google Sheets access was revoked: connect your ...") are not registered there; only the "turned off" text is.

A scheduled run is where a user is most likely to meet this. Found by reading the code on main (aa1568811); nobody has reproduced it with a run yet, so start with a failing test.

HEL-2257 (Twitch) solves the same problem for its own messages; follow its pattern.

origin_kind: followup, origin_ticket: HEL-2257

## Acceptance criteria

- A run, a dry run and a step preview show the reconnect message, and every other fixed Sheets message that tells the user what to do.
- The HTTP status of a direct request for each of those messages is chosen on purpose, because registering a text changes it from 502 to 422.
- Fix it before `googleSheets` is turned on for users.

## Driver constraints

- Red first: reproduce with a failing test before implementation.
- One place holds every Sheets text; a test fails when a Sheets text is not registered.
- Every registered text is fixed and holds nothing from Google's reply, no token, no sheet name, no address, and nothing private about the owner's account (an editor of a shared pipeline sees it).
- No feature flag changed, nothing of HEL-2293 built (reconnect on the source's page, disconnect while the flag is off), no migration.
- Keep the edit to `SourceReadLimits.scala` as small as possible (HEL-2284 edits that file).
- Google Sheets has no live account here: fakes only, and say so.
- Local only until the driver gives a CI slot.
