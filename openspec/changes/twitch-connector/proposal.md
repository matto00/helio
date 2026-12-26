## Why

Streamers are Helio's first launch audience (HEL-917, owner decision 2026-12-24), and Helio cannot read Twitch. This change lets a user
sign in with Twitch and use their own channel's live state, follower count and newest followers as data sources.

## What Changes

- A Twitch grant per user: start, callback, status and disconnect routes; state and PKCE; tokens encrypted; one refresh at a time per
  grant across backend instances; hourly token validation, as Twitch's rules ask.
- A new source kind `twitch` with three datasets (`current_stream`, `channel_totals`, `recent_followers`), each with a fixed schema. An
  offline channel is one row with `live = false` and zero viewers.
- A `twitchSource` flag, off for every tier, gating the tile, connecting, create, config edit and every read.
- An "Add source" tile named "Twitch" with a generic icon, and a form that connects the account and picks a dataset.
- Migration V171: two grant tables and the `twitch` source type.
- Small behaviour-preserving extractions from the Google Sheets code (the state store; the frontend grant hook, panel and return record)
  so that both sign-ins share them.

## Capabilities

### New Capabilities

- `twitch-oauth-grant`: connecting, refreshing, validating and disconnecting a user's Twitch account.
- `twitch-source-connector`: creating and reading a `twitch` source, its datasets, errors, limits and flag.

### Modified Capabilities

- `connector-registry`: the registry lists the `twitch` kind on the `http` transport.
- `connector-brands`: a flagged `twitch` brand with a generic icon.

## Impact

Backend: a new Twitch package (services, routes, persistence), connector registry, driver, engine and sample read arms, feature flags,
three optional settings, one migration. Frontend: sources feature and the return landing. Schemas, e2e, docs. No new dependency.

## Non-goals

Chat data, EventSub, YouTube, Kick, seconds-level schedules (HEL-2258), a starter dashboard (HEL-2260), an MCP create tool, reading a
channel other than the user's own, any write to Twitch, production settings or turning the flag on. Not here either: deleting a pipeline's saved
rows with the pipeline (HEL-2265, on main), or with a single step, Output or source (HEL-2272). `twitchSource` must not be on in a release
without HEL-2265 (design D8).
