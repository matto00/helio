## MODIFIED Requirements

### Requirement: Global 401 handling redirects to login
The frontend SHALL intercept all `401 Unauthorized` HTTP responses via an Axios response interceptor. On receiving a 401 the interceptor SHALL dispatch `clearAuth` and redirect the user to `/login`. The interceptor SHALL NOT redirect if the 401 came from `GET /api/auth/me` during rehydration (to avoid a loop), or from a call whose `401` is about a submitted credential or an unmatched path rather than the session: `POST /api/auth/login`, `/api/auth/mfa/*` and `/api/auth/google/start`.

#### Scenario: 401 from protected API call redirects to login
- **WHEN** any API call returns `401 Unauthorized` during normal app use
- **THEN** `clearAuth` is dispatched, the session is cleared, and the user is redirected to `/login`

#### Scenario: 401 during rehydration does not cause a redirect loop
- **WHEN** `GET /api/auth/me` returns `401` during initial rehydration
- **THEN** `clearAuth` is dispatched and the user is redirected to `/login` only once, without a navigation loop

#### Scenario: A wrong password is not an ended session
- **WHEN** `POST /api/auth/login` returns `401`
- **THEN** the form shows the error, and `clearAuth` is not dispatched
