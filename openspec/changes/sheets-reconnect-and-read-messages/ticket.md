# HEL-2293: Google Sheets: offer reconnect on the source's page, and let users disconnect while the feature is off

This run delivers two tickets in one PR: HEL-2293 and HEL-2313. The text is a copy of both Linear tickets (2026-12-29 02:35 PST, no comments on either).

## Description

HEL-2283 fixes two gaps in the Twitch sign-in. Google Sheets has the same two. Fix them before `googleSheets` goes on for users.

* Reconnect appears only in Add source, right after a create whose first read failed. The page of an existing source doesn't offer it.
* Disconnect is hidden while the flag is off, so a user who connected while it was on can't disconnect in the app.

Reuse what HEL-2283 built: the reconnect on the source's page and Settings > Connected accounts. HEL-2266 (runs don't show the reconnect message for Sheets) touches the same messages, so do the two together or one after the other.

(Medium, Follow-up. origin_kind: followup, origin_ticket: HEL-2283)

## Acceptance criteria (HEL-2293)

1. A user can reconnect Google Sheets from a source that needs it, and disconnect whether or not the flag is on, checked in both themes at 1280 and 390 px.

## HEL-2313: Google Sheets: a run hides why a sheet can't be read (no access, deleted, wrong tab, duplicate column)

(Medium, Follow-up, Bug. origin_kind: followup, origin_ticket: HEL-2266)

HEL-2266 makes runs show the fixed Google Sheets messages, such as "reconnect". Four cases still say only "Pipeline execution failed", because their texts quote Google or the sheet, and a run may not show those:

* no access to the sheet (403)
* the sheet was deleted (404)
* the tab or range is wrong (400)
* two columns have the same header name

## Acceptance criteria (HEL-2313)

2. A run, a dry run and a step preview show a fixed text for each case that says what to do.
3. No text contains Google's reply, a token, a sheet name, a column name or an address. An editor of a shared pipeline sees these texts too.
4. The HTTP status of each is chosen on purpose.
5. The texts live in `GoogleSheetsMessages`, so the tests from HEL-2266 cover them.

Fix it before `googleSheets` is turned on for users.

## Driver constraints for this run

- The `googleSheets` flag stays off in this PR. With it off nothing but disconnecting may work: connecting, reconnecting and reading stay refused by the server, tested at the route.
- Reuse HEL-2283's components; where they are Twitch-only make them take a provider instead of copying them. HEL-2275's Connector sign-in keeps working.
- Never offer a user a button that would connect or replace somebody else's account.
- "Checked in both themes at 1280 and 390 px" is a look by the evaluator and the reviewer, with screenshots, not browser tests.
- No live Google account exists: fixture servers only, and the PR says so. No migration. No production setting.

## Comment on HEL-2293 by the driver, 2026-12-29 (on Linear; driver rulings, not the owner's)

1. Status while the flag is off: `GET /api/google-sheets/oauth` may answer 200 with `googleSheets` off. It tells the signed-in caller only whether their own account is connected. It returns no token and doesn't call Google. The app can't offer Disconnect without it, and HEL-2283 did the same for Twitch. Connect, callback, create, edit and reads stay refused by the server while the flag is off.
2. "Checked in both themes at 1280 and 390 px" is met by the reviewers' screenshots. It doesn't ask for browser tests.
3. No live Google account is used. The fixture servers stand in for Google, and the PR says so.
4. When Reconnect appears: the page offers Connect when there is no connection. When Google Sheets reads as connected but the account can't open the sheet, Reconnect appears after a Preview or Refresh on that page fails, as in HEL-2283. A button that is always there, or a test read when the page opens, is out of scope.
5. HEL-2313's four texts answer 422 and replace Google's raw reply on the source's page too. The repeated-header text names cell positions, not names.
