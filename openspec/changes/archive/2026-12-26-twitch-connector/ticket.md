# HEL-2257: Twitch connector: sign in with Twitch and read live stream, channel and follower data

## Description

Priority High; no labels; no comments. Blocks HEL-2260 (starter dashboard). Part of epic HEL-917. First piece of the Twitch-first launch
slice of HEL-917 (owner decision, 2026-12-24). YouTube, Kick, chat data and the OBS overlay come after launch.

Scope:

- A Twitch connector: the user signs in with Twitch and grants read access to their own channel. Tokens are stored encrypted, refreshed on
  expiry, and can be disconnected.
- A Twitch source with a small set of datasets, for example:
  - current stream: live or offline, viewer count, title, category, start time
  - channel totals: follower count
  - recent followers
- An offline channel is a normal result (one row saying offline, zero viewers), not an error and not an empty source.
- A branded tile that follows Twitch's logo rules, as the other connector tiles do.
- A new `twitchSource` feature flag, off for every tier.

## Acceptance criteria

- A user connects Twitch, picks a dataset, and gets rows with a correct schema.
- An expired token refreshes without the user noticing. A revoked grant gives a clear "reconnect" message.
- Tokens never appear in a response, a log or an error.
- A Twitch rate-limit answer is retried within bounds, then reported in plain words.
- With the flag off there is no tile, no create, and no read. Existing sources and their data are kept.
- Tests run against a local fake of the Twitch API, never the real service.

## Owner action

Before this can be turned on in production, register an app in the Twitch developer console and add its client ID and secret. Building and
testing do not need it.

## Out of scope

Chat data and top chatters (Twitch EventSub), YouTube, Kick, seconds-level schedules, the starter dashboard.

## Notes for the lane

Claims to verify against main: the Google Sheets grant code (`services/googlesheets/`, `GoogleSheetsOAuthRoutes`, state and PKCE handling) is
the closest pattern for user sign-in; the connectors README has "How to add a connector". Check current Twitch API docs for scopes, rate
limits and token rules before the design. A new provider grant needs a migration (ask the driver for the number), an entry in
`docs/secrets-inventory.md` and `docs/user-reference-inventory.md`, and teardown.

## Driver rulings (2026-12-25, coordinator session, not the owner)

- V171 is reserved; its source type list includes `webhook` (HEL-604's V170 merges first). Re-check origin/main right before the merge.
- Token validation: each check is claimed in the database so two instances never validate one token twice; checks are spread out, no burst at
  boot; a network failure or 5xx keeps the grant; only Twitch's documented invalid-token answer, after one refresh attempt, means
  "reconnect needed"; nothing happens with no client id or no grant; also validate on read; state the volume for 1,000 users.
- Tile: a generic icon with the name "Twitch". "Follows Twitch's logo rules" is met by not using the logo.
- Followers: newest 100, display name and follow date only; the form says these are other people's names; a test proves that deleting the Helio
  account removes the grant and the stored rows.
  Correction found at the design gate: Helio has no account deletion, and the database refuses to delete a user who owns a pipeline
  (`pipelines.owner_id` is NO ACTION; HEL-562 owns that design). Design D8 states the two cases that can be proven; the driver agreed.
  The driver confirmed HEL-562 is the account-deletion ticket. Deleting a pipeline's saved rows with it is HEL-2265, not this ticket: the second case is
  tested once HEL-2265 is on main, and `twitchSource` must stay off until then.
- Refresh: single flight, held across the call and the write of the new token, bounded wait; a process death between the two ends at
  "reconnect", never in a loop.
- Every Twitch fact in the design cites its page and read date; an unverifiable fact is written down as such.
