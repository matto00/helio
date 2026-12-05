## MODIFIED Requirements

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
