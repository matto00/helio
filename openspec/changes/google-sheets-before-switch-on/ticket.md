# HEL-2331: Google Sheets, before it is switched on: say when Google is busy, disconnect at Google too, and limit repeated sign-in checks

## Description

Before `googleSheets` goes on for users, a run says when Google is busy, disconnecting also ends the access at Google, and repeated sign-in checks are limited.

**Why:** Three points `reported` by the HEL-2293 lane. The owner chose all three on 2026-12-29.

1. **Google is busy.** When Google answers 429 or a 5xx, a run says only "Pipeline execution failed".
2. **Disconnect.** Disconnect deletes Helio's stored tokens but doesn't revoke them, so Helio still shows as connected in the user's Google account.
3. **Repeated sign-in checks.** If Google kept refusing freshly refreshed tokens, every refused read would start one more refresh, one at a time. The REST sign-in (HEL-2275) allows one per 10 minutes.

## Done when

- When Google answers 429 or a 5xx, a run shows a fixed text that says what happened and that trying again later helps. (fails today)
- Disconnect revokes the tokens at Google too. When Google can't be reached, it still removes Helio's own copy and says so. (fails today)
- Refused reads can't start an unlimited number of refreshes. (fails today)
- Each point has a test against the fixture servers.

## Must not

- Put Google's reply, a token, a sheet name or an address in any text.

## Agent notes (not binding)

The new text belongs in the style of `GoogleSheetsMessages`. The REST sign-in's limit is a pattern to copy.

## Owner's answer on point 2 (2026-12-30, by form, word for word)

"End it and say so (Recommended)". The option read: "Disconnect ends the access at Google. One extra sentence beside the
Disconnect button says that other Helio accounts using the same Google account must reconnect."

Driver decision: no migration for point 3; the 10-minute window is stated in the pull request and the API reference.

## Owner's answer on the replaced test and the texts (2026-12-31, by form, passed on by the driver)

"HEL-2331: replace test", described as: "The old sign-in test expects a new check after every refused read. The new one expects
a 10-minute wait." And "The new texts", for the texts of this change as written.
