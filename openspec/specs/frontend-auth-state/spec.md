# frontend-auth-state Specification

## Purpose
Redux state and thunks for tracking authentication status and the current user in the frontend.

## Requirements

### Requirement: Auth slice tracks current user and status
The frontend Redux store SHALL include an `authSlice` with state shape `{ currentUser: User | null,
status: 'idle' | 'loading' | 'authenticated' | 'unauthenticated' | 'unavailable' }`. `'unavailable'` SHALL mean that the
session check ended without an answer from the server, so the app does not know whether the user is signed in. There
SHALL be no `token` field — the session credential lives exclusively in an `HttpOnly` cookie managed by the backend and
is never readable by frontend JavaScript. The slice SHALL expose actions `setAuth`, `clearAuth`, and async
thunks `rehydrateAuth` and `handleOAuthCallback`. The `User` type SHALL include
`avatarUrl: string | null` in addition to `id`, `email`, `displayName`, and `createdAt`.

#### Scenario: Initial state
- **WHEN** the Redux store is first created
- **THEN** `auth.status` is `'idle'` and `auth.currentUser` is `null`

#### Scenario: setAuth action
- **WHEN** `setAuth({ user })` is dispatched
- **THEN** `auth.currentUser` is set to `user` and `auth.status` is `'authenticated'`

#### Scenario: clearAuth action
- **WHEN** `clearAuth()` is dispatched
- **THEN** `auth.currentUser` is `null` and `auth.status` is `'unauthenticated'`

### Requirement: Login thunk
The frontend SHALL expose a `login(email, password)` async thunk that calls `POST /api/auth/login`
with `withCredentials: true`. On success (the backend sets the session cookie via `Set-Cookie`) it
SHALL dispatch `setAuth` with the returned user. On failure it SHALL return a rejected action with an
error message.

#### Scenario: Successful login
- **WHEN** `login({ email, password })` is dispatched with valid credentials
- **THEN** `POST /api/auth/login` is called with credentials included, `auth.status` transitions to
  `'authenticated'`, and `auth.currentUser` is populated
- **AND** the response body contains no `token` field

#### Scenario: Failed login
- **WHEN** `login({ email, password })` is dispatched with invalid credentials
- **THEN** the thunk rejects and `auth.status` remains `'unauthenticated'`

### Requirement: Register thunk
The frontend SHALL expose a `register(email, password, displayName?)` async thunk that calls `POST /api/auth/register`. On success it SHALL dispatch `setAuth` and transition to `authenticated`. On failure it SHALL return a rejected action with an error message.

#### Scenario: Successful registration
- **WHEN** `register({ email, password })` is dispatched with valid data
- **THEN** `POST /api/auth/register` is called, `auth.status` transitions to `'authenticated'`, and `auth.currentUser` is populated

#### Scenario: Duplicate email
- **WHEN** `register({ email, password })` is dispatched with an already-registered email
- **THEN** the thunk rejects with a message indicating the email is already in use

### Requirement: Logout thunk
The frontend SHALL expose a `logout()` async thunk that calls `POST /api/auth/logout` with
`withCredentials: true` (no token argument — the session cookie identifies the session). On
completion (success or failure) it SHALL dispatch `clearAuth`.

#### Scenario: Successful logout
- **WHEN** `logout()` is dispatched while authenticated
- **THEN** `POST /api/auth/logout` is called with credentials included, `clearAuth` is dispatched, and
  `auth.status` becomes `'unauthenticated'`

#### Scenario: Logout clears state even on network error
- **WHEN** `logout()` is dispatched and the network request fails
- **THEN** `clearAuth` is still dispatched and the local session state is cleared

### Requirement: Session rehydration on app load
The frontend SHALL expose a `rehydrateAuth()` async thunk. On app mount, the application SHALL
dispatch `rehydrateAuth()`, which SHALL call `GET /api/auth/me` with `withCredentials: true` (the
browser attaches the session cookie automatically; there is no client-side check for a stored token).
On a `200 OK` response it SHALL dispatch `setAuth`. On a `401` response, and on no other outcome, it SHALL dispatch
`clearAuth`, immediately and without a retry. On a `429`, `408` or `5xx` response, a network error or a timeout it SHALL
retry a bounded number of times with jittered backoff, waiting at least as long as a `Retry-After` header asks, and SHALL
stop within a bounded total time. When the retries are used up, or on any other failure, it SHALL set `auth.status` to
`'unavailable'` and SHALL NOT clear session state. A sign-in, a pending MFA challenge or a sign-out that happens while
the check is still running SHALL win: the check SHALL then change nothing. A sign-in that succeeds when no session has
been ended since the page loaded SHALL first discard all per-user client state, as a sign-out does. A rejected login,
registration or OAuth callback SHALL NOT change `auth.status` or `auth.currentUser`.

#### Scenario: Valid session cookie present
- **WHEN** `rehydrateAuth()` is dispatched and the browser holds a valid `helio_session` cookie
- **THEN** `GET /api/auth/me` is called, `auth.status` becomes `'authenticated'`, and `auth.currentUser`
  is populated

#### Scenario: No or invalid session cookie
- **WHEN** `rehydrateAuth()` is dispatched and the browser has no `helio_session` cookie, or it is
  expired/unrecognised
- **THEN** `GET /api/auth/me` returns `401`, `clearAuth` is dispatched, and `auth.status` becomes
  `'unauthenticated'` after that single request

#### Scenario: Rate limited, then answered
- **WHEN** `GET /api/auth/me` answers `429` with `Retry-After: 7` and then `200`
- **THEN** the second request is sent no sooner than 7 seconds after the first answer, `auth.status` stays `'loading'`
  until then, and it becomes `'authenticated'`

#### Scenario: Server or network failure, then answered
- **WHEN** `GET /api/auth/me` fails with a `5xx` or a network error and a retry answers `200`
- **THEN** `clearAuth` is never dispatched and `auth.status` becomes `'authenticated'`

#### Scenario: Every retry fails
- **WHEN** every attempt fails with a `429`, a `5xx` or a network error
- **THEN** the check stops, `auth.status` becomes `'unavailable'`, and session state and the signed-in hint are kept

#### Scenario: The user signs in while the check is retrying
- **WHEN** a login completes, or returns an MFA challenge, while the check waits to retry, and the retry answers `401`
- **THEN** the new session or the pending challenge is kept

#### Scenario: The user signs in and out while the check is retrying
- **WHEN** a user signs in and then signs out while the check waits to retry, and the retry answers `200`
- **THEN** `auth.status` stays `'unauthenticated'`

#### Scenario: Another user signs in over an unresolved check
- **WHEN** user A's page load has an unresolved session check and user B signs in on that tab
- **THEN** A's kept drafts, recent visits and other per-user state are discarded before B's app renders, and B is signed in

#### Scenario: A sign-in is rejected after the check confirmed the session
- **WHEN** the session check answers `200` and a login or OAuth callback in flight then fails
- **THEN** the user stays signed in

### Requirement: handleOAuthCallback thunk
The frontend SHALL expose a `handleOAuthCallback(code: string, state?: string)` async thunk that calls
`GET /api/auth/google/callback` with `withCredentials: true` and the provided `code`/optional `state`
query parameters. On `200 OK` (the backend sets the session cookie via `Set-Cookie`) it SHALL dispatch
`setAuth({ user })`. On failure it SHALL return a rejected action.

#### Scenario: Successful OAuth callback exchange
- **WHEN** `handleOAuthCallback({ code: "valid-code" })` is dispatched
- **THEN** `GET /api/auth/google/callback?code=valid-code` is called with credentials included
- **AND** on success `auth.status` becomes `'authenticated'` and `auth.currentUser` is populated with
  `avatarUrl`
- **AND** the response body contains no `token` field

#### Scenario: Failed OAuth callback exchange
- **WHEN** `handleOAuthCallback({ code: "expired-code" })` is dispatched and the backend returns an
  error
- **THEN** the thunk rejects and `auth.status` remains `'unauthenticated'`

### Requirement: User model includes avatarUrl
The `User` TypeScript interface SHALL include `avatarUrl: string | null`. This field SHALL be populated from Google profile data for OAuth users and SHALL be `null` for email/password users.

#### Scenario: Google user has avatarUrl populated
- **WHEN** a Google OAuth login completes successfully
- **THEN** `auth.currentUser.avatarUrl` is a non-null string containing the Google profile picture URL

#### Scenario: Email/password user has null avatarUrl
- **WHEN** an email/password login completes successfully
- **THEN** `auth.currentUser.avatarUrl` is `null`

### Requirement: No client-side persistence of the session credential
The frontend SHALL NOT store the session token in `sessionStorage`, `localStorage`, or any other
JavaScript-readable storage, and SHALL NOT set a manual `Authorization` header for session auth. The
shared Axios `httpClient` instance SHALL be configured with `withCredentials: true` so the browser
manages cookie attachment.

#### Scenario: Nothing written to sessionStorage on login
- **WHEN** `setAuth` is dispatched after a successful login, register, or OAuth callback
- **THEN** `sessionStorage.getItem('helio_auth_token')` (and any equivalent key) returns `null`

#### Scenario: No Authorization header set for session auth
- **WHEN** the user successfully logs in
- **THEN** subsequent HTTP requests via `httpClient` do NOT carry a manually-set
  `Authorization: Bearer` header for session identity (the session cookie is attached automatically by
  the browser via `withCredentials`)
