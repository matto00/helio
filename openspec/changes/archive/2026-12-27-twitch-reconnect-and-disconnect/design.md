## Context

HEL-2257 (on main, `twitchSource` off for every tier) built the grant, its three routes and a panel (`OAuthGrantPanel`) that is shown only
inside Add source > Twitch. Facts checked on eafddcf19:

- `TwitchMessages` is the one source of the read texts. Three of them ask for a connection and name no place: `NotConnected`, `Reconnect`
  and `wrongAccount`. The first two are also create's `400` text (`SourceTwitchOps`).
- `GET /api/twitch/oauth` answers `403 FEATURE_OFF` while the flag is off; `DELETE` is not gated.
- Sources are owner-only (RLS, V35): only the owner can open a source's page. Another user meets a Twitch message through a pipeline shared
  with them (run, dry run, step preview).
- A grant that Twitch has revoked still reads `connected: true` until a read or the hourly check finds out.
- Google Sheets offers Connect and Disconnect only in Add source, Reconnect only there after a create whose first read failed, and hides
  them with its flag off. It has both gaps; that is reported, not fixed.

## Goals / Non-Goals

Goals: the ticket's acceptance criteria and driver constraints. Non-goals: see proposal.md.

## Decisions

### D1. One place, named in one object
The place is **the source's page, under Sources**. `TwitchMessages` keeps every text:

| Name | Text |
| --- | --- |
| `Reconnect` | `Twitch access was revoked or expired. The source's owner can reconnect Twitch on the source's page, under Sources` |
| `NotConnected` | `Twitch is not connected. The source's owner can connect Twitch on the source's page, under Sources` |
| `wrongAccount(c)` | `This source reads the Twitch channel <c>, but another Twitch account is connected. The source's owner can reconnect Twitch as <c> on the source's page, under Sources` |

Saying "the source's owner" keeps the text true for the owner and for an editor of a shared pipeline, who has no source page and no button.
Create has no source yet, so its two `400` texts are their own constants in the same object: `ConnectToCreate` = `Twitch is not connected.
Connect Twitch in Add source, under Twitch` and `ReconnectToCreate` = `Twitch access was revoked or expired. Reconnect Twitch in Add source,
under Twitch`. The place clause is one private constant, so the three read texts cannot drift apart. `isMessage` keeps recognising all of
them (the wrong-account text by its fixed prefix), so runs and previews still show them as written, with the same statuses.

### D2. Status answers while the flag is off, and names the channel id
`GET /api/twitch/oauth` no longer checks the flag. It reads the caller's own row, calls nobody and holds no token. Without it the app cannot
know that there is something to disconnect. `start`, the callback, create, infer, test and config edit stay `403` / refused. The response gains
an optional `broadcasterId`, present whenever a grant row exists, because the server refuses a wrong account by id and a login can be renamed
on Twitch: comparing logins in the browser would ask a user who only renamed their channel to reconnect.

Rejected: a `twitchConnected` field on `/me` (a query on every page load for everyone).

### D3. The source's page
A `twitch` source's panel renders `TwitchConnectionNotice` between the header and the schema, reading the grant with the existing
`useOAuthGrant`. It is keyed by source id. `TWITCH_DISCONNECT_EFFECT` is D5's text.

| Flag | Grant | Shown |
| --- | --- | --- |
| on | usable, same `broadcasterId` as the source | nothing |
| on | loading | nothing |
| on | reconnect needed | "Twitch access for `<login>` was revoked or expired, so this source can't be read. Reconnect Twitch to read it again." + **Reconnect Twitch** |
| on | none | "Twitch is not connected, so this source can't be read. Connect Twitch as `<channel>` to read it again." + **Connect Twitch** |
| on | usable, or reconnect needed, for another account | "This source reads the Twitch channel `<channel>`, but `<login>` is connected. Reconnect Twitch as `<channel>` to read it. Helio keeps one Twitch account, so sources that read `<login>` then stop working." + **Reconnect Twitch**. For a reconnect-needed grant of another account: "Twitch access was revoked or expired, so this source can't be read. Reconnect Twitch as `<channel>` to read it again." |
| on | status failed | "Could not check your Twitch connection." + **Retry** |
| off | any | "Twitch is turned off for your account, so this source can't be read. The source and its saved data are kept." |
| off | a grant exists | the same, then "Your Twitch account `<login>` is still connected. You can disconnect it in Settings." with a link to `/settings#connected-accounts`. When that grant needs a reconnect the first sentence is "Helio still has your Twitch account `<login>` on record." |

While off there is never a Connect or Reconnect button. A failed status read while off shows only the off text.

A revoked grant can still read as usable when the page opens. So the notice reads the status again whenever a preview, or a refresh of the
source, on that page ends in an error; the button then appears next to the error. A start that answers `503` shows the panel's existing
"Twitch is not available yet." An answer without `broadcasterId` (an older backend) never claims a wrong account.

There is no Disconnect on this page. It has one home (D5), plus the existing one in Add source while the flag is on.

### D4. Coming back to the source
Reconnect saves a return record before leaving, in the existing per-user, 15-minute, single-use sessionStorage record. A third shape,
`sourcePage`, holds only the source's id and name. **No path is stored**: the Twitch reader (only that one; Sheets keeps its two shapes) reads this shape before the
path check, accepts the id only if it is a UUID and builds
`/sources/<id>` itself. A malformed record reads as nothing saved. The callback's redirect stays `/home?twitch=<status>`; no address comes from a
request. `useOAuthReturn` then shows the outcome and goes to that page, for a failure as well as a success. Success says "Twitch connected.
Preview `<name>` to check it."; it makes no promise that the source reads, because the user may have picked another account, which D3's
notice then says. The other two shapes, and Sheets, are unchanged.

### D5. Settings > Connected accounts
A new `SettingsSection` (`id="connected-accounts"`, "Connected accounts", placed after Personal access tokens, description "Accounts on other services that Helio reads for you.") with one row, "Twitch". It ignores the flag.

- Shown only when a grant row exists (usable or reconnect needed), or its status could not be read (then "Could not check your Twitch
  connection." + Retry; a `403`, which only an older backend sends, shows nothing). A user who never connected sees nothing: no section, no placeholder while loading.
- Text: "Connected as `<login>`." or "Access for `<login>` was revoked or expired." Then, always visible before the button, what
  disconnecting does (`TWITCH_DISCONNECT_EFFECT`): "Disconnecting removes Helio's access to your Twitch account. Your Twitch sources stay, but
  they can't be read until you connect Twitch again. Rows already saved stay until you delete the pipeline or dataset that holds them." With the
  flag off it adds: "Twitch is turned off for your account, so you can't connect again until it is back on."
- **Disconnect** opens the shared `ConfirmInline` ("Disconnect Twitch?"), as revoking an access token does here, because with the flag off
  it cannot be undone by the user. It ignores the second click of a double click. Focus goes to Confirm, back to Disconnect on
  Cancel, and after success to the row's "Twitch is disconnected.", which follows the DELETE's own success (a failed status read after it does not hide it) and
  stays until the page is left. A failure shows the existing
  "Could not disconnect Twitch. Try again." and keeps the button.
- No Connect or Reconnect here. With the flag on, a grant that needs a reconnect adds "You can reconnect on the page of a Twitch source, or in Add source." (the user may have no Twitch source left).
- The hash link scrolls to the section once it exists (`useScrollToHashSection`, which gains no new behaviour, only a second use).

The Add source form shows the first two sentences of the same effect text while a grant is connected, because its Disconnect sits there too.
Its privacy note is unchanged.

`DELETE /api/twitch/oauth` is untouched: one transaction removes the grant and both credentials, then Twitch is asked to revoke.

### D6. Where Twitch differs from Google Sheets
Reused: `useOAuthGrant`, `OAuthGrantPanel`'s wording and look (it always draws Disconnect while connected and a "Checking" text, which D3 does not
show, so the notice draws its own button or the panel gains an opt-in that leaves Sheets as it is), the return record and hook, the wording
pattern. Different: Twitch has a stored "reconnect needed" state and a channel per source, so its page can say exactly what is wrong; a Sheets
source reads through a Connector and has neither.

### D7. Tests
Backend specs run against `FakeTwitch`. Browser specs never reach Twitch: the lane backend has placeholder settings, the grant is a row
inserted in the lane database for the test's own user (with `access_credential_id` NULL, so the real `DELETE` has no token to revoke with), so is the
source, `POST /api/twitch/oauth/start` is stubbed because the e2e backend answers it `503`, no preview is sent over a usable grant without a stub, and the consent page is fulfilled in the browser by a stub that lands on
`/home?twitch=<status>`. The real `DELETE` is exercised with the flag off, and the test then checks that the grant row is gone.

## Risks / Trade-offs

- `GET /api/twitch/oauth` runs once per visit to Settings, for every user: one primary-key read.
- A failed run stored before this change keeps its old text.
- HEL-606, HEL-542 and HEL-2271 each add lines to `SourceDetailPanel.tsx` (352 lines). This change adds one element and one import there; the merge
  from main must keep the file at or under 400 lines.

## Migration Plan

None: no database change. Rollback is a revert.

## Open Questions

None.
