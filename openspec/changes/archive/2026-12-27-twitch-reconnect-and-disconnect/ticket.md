# HEL-2283: Twitch: say where to reconnect, and let users disconnect while the feature is off

## Description

Two gaps in the Twitch sign-in from HEL-2257. Fix them before `twitchSource` goes on for users.

- When Twitch access has ended, an existing source and its runs say "Reconnect your Twitch account", but not where. The only place today is
  Add source, then Twitch. Offer the reconnect on the source's own page, and name the place in the message.
- With the flag off, the Disconnect button is hidden, although the API still allows it. A user who connected Twitch while it was on should
  always be able to disconnect in the app.

## Acceptance criteria

- A user can reconnect from a source that needs it, and the message names that place.
- A connected user can disconnect in the app whether or not `twitchSource` is on.
- Checked in both themes at 1280 and 390 px.

## Constraints from the driver's brief

- Only the account that owns the connection can renew it. Anyone else who meets the message gets text that is true for them and no dead button.
- After the return from Twitch the user is back on the source they started from, through a fixed, checked in-app place, never a free URL
  from the request.
- Flag off: a connected user can disconnect; nobody can connect, reconnect or add a Twitch source; a user who never connected sees nothing
  new. The design says what the page of an existing Twitch source shows then.
- Disconnect still revokes and deletes as HEL-2257 built it, and says before the click what happens to existing sources.
- One source for the message text; the same place is named everywhere (runs, source page, API, assistant).
- Tests use the fake Twitch server only. No migration. Google Sheets has the same gaps: reported, not fixed here.
- Follow-up of HEL-2257.
