## Context

See `ticket.md` and `proposal.md`. Checked on fc4b7531a:

- `TwitchConnectionNotice` (source page) and `TwitchAccountSection` (Settings) are Twitch-only. HEL-2275 added options to `OAuthGrantPanel` for Connector sign-ins and touched neither.
- Sources are owner-only (RLS), so only the owner opens a source's page, and a Connector is looked up as the owner's. The grant a read uses is the Connector owner's. An editor of a shared
  pipeline meets the texts in a run, dry run or step preview and has no source page and no button (HEL-2283's rule, kept).
- A Sheets grant has no "reconnect needed" state and no account name. After `invalid_grant` its row is deleted, so "revoked" and "never connected" look the same to the status route.
- After a `401` to a token that still looks valid, the status says `connected` until that token expires (up to an hour). HEL-2266 named this for HEL-2293.
- `GET /api/google-sheets/oauth` is `403 FEATURE_OFF` while the flag is off; `DELETE` is not gated.
- Google's `400`, `403` and `404` reach a direct read as `502` "HTTP 403: <Google's reply>" and a run as "Pipeline execution failed". So does `The header row has a duplicate column '<name>'`.

## Goals / Non-Goals

Goals: the acceptance criteria. Non-goals: see `proposal.md`.

## Decisions

### D1. The texts

All in `GoogleSheetsMessages`, matched whole. `WhereToConnect` becomes `on the source's page, under Sources`, HEL-2283's words.

| Name | Text | Cause |
| --- | --- | --- |
| `Reconnect` | Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets on the source's page, under Sources | as before |
| `NotConnected` | Google Sheets is not connected. The source's owner can connect Google Sheets on the source's page, under Sources | as before |
| `NoAccess` | The Google account of the source's owner can't open this sheet. The source's owner can share the sheet with that account, or preview the source under Sources and reconnect Google Sheets with an account that can open it | Google `403` |
| `NotFound` | Google Sheets can't find this sheet; it may have been deleted. The source's owner can restore it in Google Drive, or choose another sheet in the source's settings, under Sources | Google `404` |
| `WrongRange` | Google Sheets can't read this tab and range. The source's owner can check both in the source's settings, under Sources. An Excel file has to be saved as a Google Sheet first | Google `400` |
| `headerCellsRepeat(a, b)` | The header cells `a` and `b` have the same name. Each column needs its own name | `RestRowShape` |

- A text cannot know who reads it. So every step is put to "the source's owner", as HEL-2283 and `Reconnect` do: true for the owner, and an editor of a shared pipeline learns whom to ask and is told to do nothing themselves.
  `NoAccess` also says whose account it is, because an editor would read "the connected Google account" as their own.
- `NoAccess` is true for both ways to get there: the sheet was never shared, or the owner reconnected with another Google account. It names `preview` because D4 shows Reconnect after a failed read.
- `WrongRange` names Excel files because Google answers `400` for one too, and the tab and range are then right. The Edit settings form of a Sheets source changes the sheet, tab and range (HEL-2227).
- `a` and `b` are positions counted as in the existing `The header cell N is empty`; never the name. A name used three times reports its first two places.
- The four hold nothing from the reply, so one text serves every surface. **The source's page shows the same texts** in Preview, Refresh and a create's `fetchError`; the raw `HTTP 403: {...}` told
  the owner nothing they could act on. Preview and runs keep the `Source "<name>": ` prefix they already add; the editor sees that name in the pipeline anyway.
- `infer` and a connection test have no source yet; they answer the same texts. No page shows them for Sheets.

### D2. The status is 422 for all four

Someone has to change the sheet, its sharing or the source's settings, and a retry cannot help: the reason `Reconnect` is `422`. Not `403` or `404`: the frontend reads those as "you may not see this Helio
resource" and "it does not exist" (`classifyRequestError`). Not `502` or `503`: Google answered, and `Retry-After` would be untrue.

### D3. From Google's status to a text, and the check after a 401

The mark of `RestSignIn` rides on the request; the issuer sets it from the status, never from the reply. It also keeps the LAST status it saw. In `RestSignInRepeat`, for an `oauth2` Connector whose
result is a `Left`: last status `401` ends in `Reconnect` as today, `403` in `NoAccess`, `404` in `NotFound`, `400` in `WrongRange`; any other leaves the error alone. So a refusal after a retried `503` gets its
own text, and a `200` whose rows are wrong keeps its row text. The read stays one request. Client-credentials and authorization-code reads are untouched (`refused` keeps its meaning).

After a `401` the token source is told: `ConnectorTokenSource` gains `refused(owner, provider, token)`, a no-op by default. The Sheets one, if the grant still holds exactly that access token, runs the
provider's existing refresh once. Google's `invalid_grant` deletes the grant as it does today. A refresh that works stores the new token; any other failure leaves the grant alone. The read's answer is
`Reconnect` in every case.

- **The read does not wait for it.** `RestSignInRepeat` runs inside the read's scope, which holds the server's one large-read permit, the owner's slot and the rows claim, so a wait there would hold up other sources. The check
  starts and the read is answered at once; a failure of the check is one log line. So a revoked grant stops reading as connected when Google has answered that one token request, normally within a second. If Google cannot be reached, the
  next refused read checks again, and the stored token's own expiry (at most an hour) ends it in any case.
- **One check at a time per user, per server.** Reads refused while a user's check runs join it and start nothing. A read refused after it finds another token, or no grant, and starts nothing either. Two backends may each run one; the row
  lock keeps that safe.
- The page may ask the status before the check is done and still read `connected`. The read's text then says "reconnect Google Sheets", so D4 offers Reconnect all the same.

HEL-2266 rejected "refresh and REPEAT the read" as a second token path. This repeats nothing and adds no path: it is the refresh the next read would do, an hour earlier, under the same row lock.

**The log.** Google's reply leaves the answer, so the server log must still tell the cases apart. The mapping writes one `WARN` per refused Sheets read: the Connector's id and Google's status (`400`, `401`, `403`, `404`). A repeated
header is not a status: where the row shape refuses a reply, one `WARN` with the fixed text (positions only). Neither line holds the source's or sheet's name, the spreadsheet id, the tab, a column name, the reply, a token or an address. A
connection test writes the same line. Its own older line (`logFailure`) quotes the start of the reply, and Google's `400` repeats the tab name there, so for an `oauth2` Connector that line leaves the excerpt out. Other Connectors keep it.
A run also logs its curated error with the `Source "<name>": ` prefix, as today; the leak check on the source's name therefore looks at the new lines only.

### D3a. Reconnect lets the user choose the account

`NoAccess` and D4 ask the owner to reconnect with an account that can open the sheet, but `start` sends `prompt=consent`, which asks for consent and not for an account. It becomes `prompt=select_account consent` (Google takes a
space-separated list), for every connect. Twitch sends `force_verify` for the same reason. Scope, offline access, PKCE and state do not change. Not verifiable without a live account; the PR says so.

### D4. The source's page

`TwitchConnectionNotice` becomes the shared `oauthGrant/GrantConnectionNotice`, which takes a provider description: its grant API, its flag, its product name, `problemFor(details, readFailed)`, the off text's
"still connected" sentence and how to save the return record. Twitch passes what it has today and its behaviour does not change: `TwitchConnectionNotice.test.tsx` passes with no edit to an expectation. The layout and styles
are HEL-2283's (the block class gets a neutral name).

A `rest_api` source on a Sheets Connector (`isSheetsConnector`, the way the server decides; the Connector list is loaded if it is idle) shows, in the same place as Twitch:

| Flag | Grant | Shown |
| --- | --- | --- |
| on | connected, no failed read on this page | nothing |
| on | loading, or the Connector list is loading or failed | nothing |
| on | none | "Google Sheets is not connected, so this source can't be read. Connect Google Sheets to read it again." + **Connect Google Sheets** |
| on | connected, and the last read on this page answered a text that says to "reconnect Google Sheets" | "If the connected Google account can't open this sheet, reconnect Google Sheets with an account that can. Helio keeps one Google account, so all your Google Sheets sources then use it." + **Reconnect Google Sheets** |
| on | status failed | "Could not check your Google Sheets connection." + **Retry** |
| on | start answered `503` | "Google Sheets is not available yet." |
| off | any | "Google Sheets is turned off for your account, so this source can't be read. The source and its saved data are kept." |
| off | connected | the same, then "Google Sheets is still connected. You can disconnect it in Settings." (link to `/settings#connected-accounts`) |

While off there is never a Connect or Reconnect button.

Reconnect is offered only where it can help: after `Reconnect` or `NoAccess`, and not after a wrong tab, a deleted sheet, a repeated header or an outage. All of these but the outage answer `422`, so the page looks for the words
"reconnect Google Sheets" in the server's text: it offers the button exactly when the text beside it tells the owner to press it. A backend assertion pins that these two texts hold the words and no other text does (`NotConnected` says "connect", and
its grant row is gone), and a comment at both ends names the other. The grant's STATE still comes from the status route only. `sourceReadFailures` therefore carries the failed read's message, and reports a read that worked, which takes the row away.
A settings save that clears the preview takes it away too, and a first read that fails during a save does not bring it: only Preview and Refresh on this page count.

Rejected: a Reconnect that is always there for a connected source (a new, permanent element HEL-2283 does not have: the owner's choice), and a test read when the page opens (a Google request nobody asked for).

Return: the Sheets reader accepts the `sourcePage` record (HEL-2283 left it out on purpose). The toast says "Google Sheets connected. Preview `<name>` to check it." Failures use the existing texts and return to the page as well.

### D5. Settings > Connected accounts

One section, one row per provider: `ConnectedAccountsSection` calls both grants and shows a row for each that exists (or whose status could not be read); with neither there is no section. A row is
`ConnectedAccountRow`, today's Twitch markup and focus handling with the provider's texts. Twitch's texts and behaviour do not change (`TwitchAccountSection.test.tsx` keeps its expectations; imports may change). Sheets says:

- "Google Sheets is connected."
- "Disconnecting removes Helio's access to your Google Sheets. Your Google Sheets sources stay, but they can't be read until you connect Google Sheets again. Rows already saved stay until you delete the pipeline or dataset that holds them."
- flag off: "Google Sheets is turned off for your account, so you can't connect again until it is back on."
- Disconnect, "Disconnect Google Sheets?", then "Google Sheets is disconnected."; failure "Could not disconnect Google Sheets. Try again."; status failure "Could not check your Google Sheets connection." + Retry.

As for Twitch, a `403` to the status (only an older backend sends it) counts as no grant, so a frontend that is live before the backend shows no error to every user.
Settings asks one more status per visit. A failed status of one provider shows only that provider's row.

### D6. The status route while off

`GET /api/google-sheets/oauth` no longer refuses, as Twitch's does not. Settled by the driver on the ticket. It reads the caller's own row (`service.status(user.id)`, under RLS) and calls nobody. Start, callback, Connector and source writes and
every read keep the check.

| Caller | Flag off | Flag on (unchanged) |
| --- | --- | --- |
| signed out | `401` | `401` |
| signed in, own grant | `200 {"connected": true}` and nothing else | `200` with `scopes`, `grantedAt`, `updatedAt` |
| signed in, no grant | `200 {"connected": false}` | the same |
| personal access token | as its user signed in: that user's own yes or no | the same |

While off the answer is the yes or no only (Twitch's also carries the login and scopes; Settings needs neither here). An access token is accepted by this route today with the flag on, by Twitch's status with the flag off, and helio-mcp reads
it; start stays session-only.

### D7. Tests

Backend: `GoogleSheetsMessagesSpec` (texts, statuses, count, and the duplicate text leaves the exempt list); `GoogleSheetsReadMessageSpec` (each new cause on every surface, an editor of a shared pipeline, the leak checks with a planted token, sheet id, tab
name, column name and Google's words, one request per read; the status after a `401`; the log lines of the four cases, captured, distinct and leak-free); `FeatureFlagSheetsRoutesSpec` (D6's whole table while off, the body compared exactly; another user's grant not shown; start, callback, create, infer,
preview still refused). `GoogleSheetsRedactionSpec` and the driver specs that expect `HTTP 403` move to a status that still quotes (`500`) without losing the redaction proof. Pure or existing-fixture specs, except that the new cases are in `GoogleSheetsRefusalSpec`, split out for file length, which starts one more embedded database.
Frontend: jest for the notice, the Settings rows, the return record and landing, with the Twitch suites as the guard of the refactor.
Browser: no new test. The round trip, focus and touch behaviour live in the shared components, which HEL-2283's browser spec drives; that spec and the modal guard of Settings (request budget) are run once locally. The look in both themes at 1280 and 390 px is the reviewers', with screenshots.

## Risks / Trade-offs

- Google also answers `403` when the Sheets API is off for Helio's own Cloud project; the text then blames the sheet. `docs/feature-flags.md` already lists enabling the API before the flag goes on; it gains a line on this symptom.
- `502` becomes `422` for these causes on direct reads, also for a plain REST `header_row` source with a repeated name. No Helio client acts on that `502`.
- A run stored before this keeps its old text.
- HEL-2276 and HEL-2258 are in flight near `SourceDetailPanel` and source checks; edits there stay at a line or two.

## Migration Plan

No database change. Rollback is a revert.

## Open Questions

None. The driver settled the status answer, the look by screenshots and when Reconnect appears (`ticket.md`).
