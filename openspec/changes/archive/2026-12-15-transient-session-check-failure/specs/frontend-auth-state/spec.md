## MODIFIED Requirements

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
