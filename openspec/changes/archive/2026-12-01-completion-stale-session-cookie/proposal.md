## Why

A browser holding a stale `helio_session` cookie (expired or revoked session) cannot complete a pending Connector:
`POST /api/connectors/completion/lookup` answers `401` and the web client's global 401 interceptor sends the human
to `/login`. The out-of-band handoff (HEL-955) exists precisely for a human who need not be signed in, and the
completion token, not the session, is what authorizes it. The 401 comes from the backend's shared
`optionalAuthenticate` directive, which refuses a present-but-invalid credential before the completion route runs.

## What Changes

- The two completion routes (`POST /api/connectors/completion`, `POST /api/connectors/completion/lookup`) treat a
  present-but-unresolvable session cookie or PAT (unknown, expired, revoked) as "no session": the request proceeds
  anonymously and the completion token alone authorizes it.
- A valid session on those routes behaves as today (an authenticated non-owner is still refused).
- Every other route, including every other optional-auth route, keeps refusing an invalid credential with `401`.
- No frontend change, no cookie clearing, no migration.

## Non-goals

- Clearing or replacing the stale cookie (it stays; the next protected page still sends the user to `/login`).
- A valid session belonging to a different user (a "foreign" session) stays refused, by design (HEL-955 D5).
- Any change to the global 401 interceptor or to `optionalAuthenticate`'s semantics for other routes.

## Capabilities

### New Capabilities

### Modified Capabilities
- `connectors/connector-completion-token`: adds a requirement that a stale or invalid session credential does not
  block completion, while a valid one is still checked for ownership.

## Impact

- Backend: `AuthDirectives` (one new, narrowly used directive), `ApiRoutes` (completion routes mounted ahead of the
  `optionalAuthenticate` branch, path-gated). `ConnectorCompletionRoutes`/`ConnectorCompletionService` unchanged.
- Tests: a backend route spec over the real `ApiRoutes` tree and a Playwright e2e, both red on main.
