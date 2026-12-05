## Purpose
Defines how the login page surfaces an OAuth failure via the error query parameter, without requiring user interaction and without persisting after a successful login.

## Requirements

### Requirement: Login page reads error query parameter
The `LoginPage` component SHALL read the `error` query parameter from the current URL on mount and
render a user-friendly message for it without requiring any user interaction: `oauth_failed` → "Google
sign-in failed. Please try again." (or equivalent); `google_email_unverified` → a message saying the
Google account's email address is not verified and must be verified with Google before trying again;
`email_registered_with_password` → a message saying an account with this email already exists and the
user should sign in with their email and password; `email_registered_with_other_google` → a message saying
the email is used by a different Google account and the user should sign in with the Google account they
used before (never mentioning a password). Each message SHALL be distinct from the others.
An unrecognised value SHALL render no message.

#### Scenario: Error message shown for oauth_failed
- **WHEN** the user is navigated to `/login?error=oauth_failed`
- **THEN** the login page renders the message "Google sign-in failed. Please try again." (or equivalent human-readable text)
- **AND** the email/password form is still visible and usable

#### Scenario: Unverified Google email message
- **WHEN** the user is navigated to `/login?error=google_email_unverified`
- **THEN** the login page renders the unverified-email message, not the generic Google failure message

#### Scenario: Password account message
- **WHEN** the user is navigated to `/login?error=email_registered_with_password`
- **THEN** the login page renders the sign-in-with-your-password message, not the generic Google failure
  message, and the email/password form is visible and usable

#### Scenario: Other Google account message
- **WHEN** the user is navigated to `/login?error=email_registered_with_other_google`
- **THEN** the login page renders the use-your-previous-Google-account message, distinct from the other
  three, and it does not mention a password

#### Scenario: No error message when no query param
- **WHEN** the user navigates to `/login` with no query parameters
- **THEN** no error message is displayed

#### Scenario: Error message absent after successful login
- **WHEN** the user successfully completes email/password login after arriving via `/login?error=oauth_failed`
- **THEN** they are redirected to `/home` and the error message is no longer visible
