## Why

On page load the app treats any failed `GET /api/auth/me` as "signed out": a rate-limit `429`, a `5xx` during a deploy
or a network blip sends a user with a valid session to the login form. The server adds to it: when the session lookup
itself fails (a database error), the auth directive answers `401`, which looks exactly like an expired session.

## What Changes

- `rehydrateAuth` clears auth only on `401`. A `429`, `5xx`, timeout or network error is retried with bounded, jittered
  backoff that honours `Retry-After`.
- While the check is unresolved, protected routes keep the existing loading state, with a short line of text once it
  takes longer than a few seconds.
- New auth status `unavailable`: when every retry fails, protected routes show an error state with a Retry button.
- A sign-in or sign-out during the retries wins over the check, a rejected sign-in no longer hides a valid session, and a
  sign-in over an unresolved check first discards the earlier user's client state.
- Backend: a session or token lookup that FAILS (not "not found") answers `503` instead of `401`, so a database blip no
  longer signs users out of the web app or makes the MCP server treat a token as revoked.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `frontend-auth-state`: retry rules and the `unavailable` status.
- `frontend-protected-routes`: the delayed-loading text and the error state.
- `frontend-auth-ui`: a wrong password is not treated as an ended session.
- `marketing-landing-page`: the signed-in hint is dropped on a `401` answer, not on a failed check.
- `pipeline-draft-mode-ui`: when a kept draft is removed.
- `request-authentication`: a failed credential lookup is `503`.

## Non-goals

- Retrying any request other than the session check.
- Gating `/login` and `/register` on the session check.
- Changing the rate limits, or the pacing in `scripts/landing-captures` (HEL-1591).
