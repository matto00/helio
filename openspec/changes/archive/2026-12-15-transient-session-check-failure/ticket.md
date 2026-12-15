# HEL-1577: Any failed /api/auth/me on load (429, 5xx, network) signs the user out and redirects to /login

## Description

`rehydrateAuth` (`frontend/src/features/auth/state/authSlice.ts`) calls `GET /api/auth/me` on load and dispatches
`clearAuth()` in a bare `catch`. Its own comment says "200 = authenticated, 401 = not logged in", but every failure is
treated as signed out: a `429` from the `/api` rate limiter (HEL-495), a `5xx` during a deploy, or a network blip. The
route guard then redirects to `/login` although the session is still valid.

Steps to reproduce: log in; send 125 `GET /api/dashboards` in under a minute with that cookie (120 x 200, then 429);
load any dashboard URL in the same window. Observed: `429 /api/auth/me`, then `/login`. Expected: a `429`, `5xx` or
network error keeps the user signed in (or "unknown") and retries with backoff, honouring `Retry-After`. Only a `401`
clears auth and redirects.

## Acceptance criteria

- [ ] `rehydrateAuth` clears auth only on `401`. On `429` it retries after `Retry-After` (bounded), and on `5xx` or
      network errors it retries with backoff, without redirecting to `/login`.
- [ ] While the session check has not resolved, the app shows its existing loading state, not the login form.
- [ ] Unit tests cover `401` (signed out), `429` (retry, stays signed in), `5xx`/network (retry, stays signed in), `200`.
- [ ] Any other caller that maps a non-`401` failure to a sign-out gets the same treatment, or is listed in the PR as
      checked and fine.

## Driver brief additions

- When every retry fails the app must not spin forever and must not show the login form to someone whose session may be
  valid; the choice is recorded in design.md.
- `Retry-After` must be readable cross-site (check the exposed CORS headers, do not assume).
- A logged-out visitor (401) reaches the login form as fast as today (measured).
- StrictMode double dispatch and several tabs retrying together must not create a request storm against 120/min.
- `scripts/landing-captures` pacing is left alone (HEL-1591).
- UI states checked at 390 and 1280 px in light and dark.
