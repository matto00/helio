# google-oauth-callback-page Specification

## Purpose
Frontend `/auth/callback` page: exchanges the Google OAuth authorization code with the backend and
routes the browser onward.

## Requirements

### Requirement: OAuth callback route exists outside protected routes
The frontend SHALL expose a `/auth/callback` route that is publicly accessible (not wrapped by `ProtectedRoute`). This route SHALL render the `OAuthCallbackPage` component.

#### Scenario: Callback route is reachable without authentication
- **WHEN** an unauthenticated browser navigates to `/auth/callback?code=abc123`
- **THEN** the `OAuthCallbackPage` component is rendered (not redirected to `/login`)

### Requirement: OAuthCallbackPage exchanges code with backend
When `OAuthCallbackPage` mounts and a `code` query parameter is present, the component SHALL call
`GET /api/auth/google/callback` with the `code` (and `state` if present) forwarded as query
parameters via the axios http client. When the `200 OK` response carries `{ expiresAt, user }` the
component SHALL dispatch auth state and navigate to `/home`; when it carries
`{ mfaRequired: true, challengeToken }` the component SHALL store the challenge (per
`mfa-login-verification-ui`) and navigate to `/login/verify` instead.

#### Scenario: Successful code exchange
- **WHEN** the browser lands on `/auth/callback?code=valid-code` for an account without MFA
- **THEN** the component calls `GET /api/auth/google/callback?code=valid-code` via axios
- **AND** on a `200 OK` response dispatches `setAuth({ token, user })` and navigates to `/home`

#### Scenario: Exchange resolves to an MFA challenge
- **WHEN** the browser lands on `/auth/callback?code=valid-code` for an MFA-enabled account
- **THEN** the component navigates to `/login/verify` without dispatching `setAuth`

#### Scenario: Code is exchanged only once per mount
- **WHEN** the component mounts in React 18 StrictMode (which double-invokes effects)
- **THEN** `GET /api/auth/google/callback` is called exactly once for a given code value

### Requirement: OAuthCallbackPage handles OAuth error parameter
If the browser lands on `/auth/callback?error=<value>` (Google issued an error instead of a code), the component SHALL immediately navigate to `/login?error=oauth_failed` without calling the backend.

#### Scenario: Google returns error on callback
- **WHEN** the browser lands on `/auth/callback?error=access_denied`
- **THEN** no backend call is made and the user is navigated to `/login?error=oauth_failed`

### Requirement: OAuthCallbackPage handles backend exchange failure
If the `GET /api/auth/google/callback` call returns a non-2xx response, the component SHALL navigate to
the login page with an `error` query parameter chosen from the response body's `code`:
`GOOGLE_EMAIL_UNVERIFIED` → `/login?error=google_email_unverified`, `EMAIL_REGISTERED_WITH_PASSWORD` →
`/login?error=email_registered_with_password`, `EMAIL_REGISTERED_WITH_OTHER_GOOGLE` →
`/login?error=email_registered_with_other_google`, and any other failure (no body, no `code`, an unknown
`code`, a network error) → `/login?error=oauth_failed`.

#### Scenario: Backend returns error during exchange
- **WHEN** `GET /api/auth/google/callback?code=…` returns a 4xx or 5xx response with no recognised `code`
- **THEN** the user is navigated to `/login?error=oauth_failed`

#### Scenario: Backend refuses an unverified Google email
- **WHEN** the callback returns `403` with `code: "GOOGLE_EMAIL_UNVERIFIED"`
- **THEN** the user is navigated to `/login?error=google_email_unverified`

#### Scenario: Backend refuses because a password account holds the email
- **WHEN** the callback returns `409` with `code: "EMAIL_REGISTERED_WITH_PASSWORD"`
- **THEN** the user is navigated to `/login?error=email_registered_with_password`

#### Scenario: Backend refuses because a different Google account holds the email
- **WHEN** the callback returns `409` with `code: "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"`
- **THEN** the user is navigated to `/login?error=email_registered_with_other_google`

### Requirement: OAuthCallbackPage displays a loading indicator
While the code exchange is in progress, the component SHALL render a visible loading state (e.g. "Signing in…" text) and SHALL NOT render an error or redirect prematurely.

#### Scenario: Loading state while exchange is pending
- **WHEN** the component is mounted and the backend call is in flight
- **THEN** a loading indicator is visible and the user has not been redirected
