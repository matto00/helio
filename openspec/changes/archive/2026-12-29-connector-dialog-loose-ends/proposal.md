## Why

HEL-2275 and HEL-2274 left eight small points in and around the Connector's edit and "Replace credential" dialogs. One of
them tells the user a Connector was "updated" while the credential they typed was dropped. All eight were checked on main
(bb2a5dafc) and all eight still exist.

## What Changes

- The edit dialog of an OAuth 2.0 sign-in Connector shows the redirect address with Copy, pending or not.
- "Sign in" in the edit dialog keeps an unsaved name: it is there, still unsaved, when the browser comes back.
- A failed session lookup on a sign-in callback is logged under the right callback (REST sign-in, Google Sheets, Twitch).
- `CONTRIBUTING.md`'s list for a new user-owned table names the seed row of the dev-data teardown self-test.
- The dialogs name a numeric host as it is written, as the server does, not as the browser rewrites it.
- A credential typed for a move is stored even when the Connector was meanwhile moved to that very address.
- A pending Connector's edit form offers no "Replace credential" or "Change sign-in settings", and shows no mask.
- The "Replace credential" dialog spaces its message like the edit form does.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `connectors-page-ui`: the edit form's credential question, pending Connectors, how an address is named.
- `rest-oauth2-authorization-code`: the redirect address in the edit form, and an unsaved name across a sign-in.

## Impact

`frontend/src/features/connectors/`, `store/store.ts` (one import), `AuthDirectives.scala` and its three callers,
`CONTRIBUTING.md`. No API, schema, migration, flag or setting change.

## Non-goals

- Any change to what the server accepts: a moved Connector still needs its credential again.
- Keeping other unsaved fields (base URL, headers, credentials) across a sign-in: they can hold secrets.
- New layout or controls.
