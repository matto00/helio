## Why

When Twitch access ends, sources and runs tell the user to reconnect but not where, and while `twitchSource` is off a connected user cannot
disconnect in the app. Both must be fixed before the flag goes on for users (HEL-2283).

## What Changes

- The Twitch messages that ask for a connection name one place, the source's page under Sources, in words that are true for the source's
  owner and for anyone else who meets them.
- A Twitch source's page offers Reconnect (or Connect) when the source needs it, and returns the user to that page afterwards.
- Settings gets a "Connected accounts" section, shown only to a user who has a Twitch connection. It holds Disconnect whether or not the
  flag is on, and says first what happens to existing sources.
- `GET /api/twitch/oauth` answers while the flag is off, so the app can tell whether there is something to disconnect. It also returns the
  connected channel's id, so the page can tell a wrong account from a renamed one.
- While the flag is off, the page of an existing Twitch source says so and links a connected user to Settings.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `twitch-oauth-grant`: reconnecting from a source's page, disconnecting from Settings, status while the flag is off.
- `twitch-source-connector`: the messages name the place; what stays available while the flag is off.

## Impact

- Backend: `TwitchMessages`, `TwitchOAuthRoutes` (status), `TwitchGrantStatusResponse`, `SourceTwitchOps` (create refusals). No migration.
- Frontend: `sources/twitch/`, `sources/oauthGrant/returnRecord.ts`, `useOAuthReturn`, `SourceDetailPanel`, `SettingsPage`.
- Contract: `schemas/auth/twitch-grant-status-response.schema.json` gains `broadcasterId`; the shared Twitch wire fixture; the API skill page;
  `docs/feature-flags.md`.

## Non-goals

- The same two gaps in Google Sheets (reported to the driver).
- Any change to token refresh, validation, revoking or what is stored.
- Links or buttons to reconnect on pipeline or dashboard pages.
