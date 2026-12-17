# email-verification Specification

## Purpose
Proof that a password account controls its email address: hashed, single-use, 24-hour links confirmed by a button press, database-backed send limits, an app banner until verified, and one welcome email when an address is first verified or a Google account is created.

## Requirements

### Requirement: Accounts record whether their address is verified

The system SHALL store when a user's email address was verified. A Google account SHALL be verified from creation. A
password account SHALL start unverified, including every password account that existed before this capability; those
SHALL keep their tier and their ability to sign in, and no email SHALL be sent to them unless they ask for a link or a
password reset is requested for their address. A returning Google sign-in SHALL mark an unverified Google account
verified when the verified profile email equals the stored email, sending no email. Verification SHALL NOT change any
account's tier.

#### Scenario: Existing accounts after the migration

- **WHEN** the migration runs on a database with a password account on tier `beta` and a Google account
- **THEN** the password account is unverified and still `beta`, and the Google account is verified

#### Scenario: Google account created by an older backend

- **WHEN** a Google account has no verification time and its owner signs in again with the same verified email
- **THEN** the account is verified and no welcome email is sent

#### Scenario: An allowlisted password account never becomes owner

- **WHEN** an address on `HELIO_OWNER_EMAILS` registers with a password and then verifies the address
- **THEN** its tier is `free` before and after verification, and after a later password login

### Requirement: Verification link
The system SHALL issue a single-use verification link valid for 24 hours after a password sign-up and when an unverified
user asks for one. The stored token SHALL be a SHA-256 hash. The raw token SHALL appear only in the email and in the confirm request
body, never in a log line, audit row or response. The link SHALL be built from `HELIO_APP_URL` and never from a request header, and
SHALL carry the token in the URL fragment. Verification and welcome emails SHALL contain only fixed text and links built from
`HELIO_APP_URL`, and no user-supplied text. A link whose email the provider accepted SHALL replace the user's earlier live links.

#### Scenario: Sign-up sends one link
- **WHEN** a new password user registers with email configured
- **THEN** exactly one email is sent, to that address, containing `<HELIO_APP_URL>/verify-email#token=<token>`
- **AND** the stored row holds only the token's hash

#### Scenario: A forged Host header does not change the link
- **WHEN** registration arrives with a `Host` or `X-Forwarded-Host` header naming another site
- **THEN** the emailed link still starts with `HELIO_APP_URL`

#### Scenario: A hostile display name is not mailed
- **WHEN** someone registers a stranger's address with a display name containing text and a link
- **THEN** no part of that display name appears in the subject or body of any email sent to that address

#### Scenario: Sign-up survives an email failure
- **WHEN** the provider rejects the send, or email is not configured
- **THEN** registration still returns `201` with a session

### Requirement: Link tokens are bound to one purpose
Every emailed-link token SHALL carry a purpose with its own lifetime, and a token SHALL be accepted only for that purpose.

#### Scenario: A token of another purpose is refused
- **WHEN** a live `reset_password` token is submitted to the verification confirm endpoint
- **THEN** the response is `400 VERIFICATION_LINK_INVALID`, the address stays unverified and the token is not consumed

### Requirement: Confirming a link
`POST /api/auth/email-verification/confirm` with `{"token"}` SHALL verify the address of the account the token was issued to, once,
and SHALL need no session. It SHALL return `200 {"status":"verified"}`, or `400 {message, code}` with code
`VERIFICATION_LINK_EXPIRED` (past 24 hours or replaced by a newer link), `VERIFICATION_LINK_USED` or `VERIFICATION_LINK_INVALID`.
No response SHALL name an address or an account. No `GET` SHALL change verification state.

#### Scenario: The link works once
- **WHEN** a live link is confirmed and then confirmed again
- **THEN** the first returns `200` and the account is verified; the second returns `400 VERIFICATION_LINK_USED`

#### Scenario: Concurrent confirms
- **WHEN** two requests confirm the same live token at once
- **THEN** exactly one returns `200`

#### Scenario: Expired or replaced link
- **WHEN** a token past its 24 hours, or one replaced by a newer link, is confirmed
- **THEN** the response is `400 VERIFICATION_LINK_EXPIRED` and the account stays unverified

#### Scenario: Signed in as someone else
- **WHEN** a user signed in as account A confirms a token issued to account B
- **THEN** B is verified and A is unchanged

### Requirement: Requesting another link
`POST /api/auth/email-verification/send` SHALL send a link to the signed-in user's own stored address and SHALL take no address. It SHALL
require a session (a Personal Access Token caller gets `403`). It SHALL answer `204` when the provider accepts the email, `409
ALREADY_VERIFIED` for a verified user, `429` with `Retry-After` within 60 seconds of the last link or after 5 links in 24 hours,
`503` when email is unavailable, and `502` when the provider rejects the email or has not answered within 12 seconds. A rejected send
SHALL NOT count against the limit. When the outcome is unknown the new link SHALL stay valid and count, and the message SHALL say the email
may still arrive. Neither case SHALL invalidate an earlier link. The limits SHALL hold across backend instances and restarts.

#### Scenario: Second request within a minute
- **WHEN** an unverified user requests a link twice within 60 seconds
- **THEN** the second response is `429` with `Retry-After` and no email is sent

#### Scenario: Provider never answers
- **WHEN** the provider has not answered within the deadline
- **THEN** the response is `502`, not `503`, and if the email does arrive its link verifies the address

#### Scenario: Provider rejection keeps the earlier link
- **WHEN** a resend is rejected by the provider
- **THEN** the response is `502`, an immediate retry is not rate-limited, and the earlier link still verifies

### Requirement: User payload carries the verification state
Every response that returns the user object SHALL include `emailVerification`: `verified`, `link_pending` (a live link exists), `no_link`,
or `unavailable` (this server cannot send email, whatever links exist).

#### Scenario: State after sign-up
- **WHEN** a password user registers with email configured
- **THEN** the returned user has `emailVerification: "link_pending"`; with email unconfigured it is `unavailable`

### Requirement: Verification banner
While the signed-in user is unverified the app shell SHALL show a banner naming the address, without covering content or making the
document scroll, and the rest of the app SHALL stay usable. It SHALL offer a send action when email is available, and SHALL say that this
server cannot send email when it is not. It SHALL NOT claim that an email was delivered. It MAY be dismissed until the next load. It SHALL
NOT appear for a verified user, on public pages, or when the server omits the state.

#### Scenario: Sending a link from the banner
- **WHEN** the user presses the send action
- **THEN** the outcome (sent, wait time, or failure) is shown and announced in the banner

### Requirement: Verification page
`/verify-email` SHALL work signed in or out, SHALL remove the token from the address bar on load, SHALL verify only when the user presses the
button, and SHALL be served with `Referrer-Policy: no-referrer`, with that as the rendered page's effective policy, installed PWA included. It SHALL show distinct verified, expired, already-used and invalid states; the
last three SHALL offer a way to get a new link (sign in first when signed out).

#### Scenario: Opening the link changes nothing
- **WHEN** the link is opened and no button is pressed
- **THEN** no confirm request is sent and the account stays unverified

#### Scenario: No referrer leaves the page
- **WHEN** the rendered page makes a same-origin request
- **THEN** the request carries no `Referer` header

#### Scenario: Expired link while signed in
- **WHEN** a signed-in unverified user submits an expired link
- **THEN** the page says the link has expired and offers to send a new one

### Requirement: One welcome email
The system SHALL send one welcome email with a link into the app when an address first becomes verified, by a confirmed link or by the
creation of a Google account. It SHALL be best effort, and SHALL NOT be sent for accounts that were already verified or when confirmation is refused.

#### Scenario: Welcome follows verification once
- **WHEN** a link is confirmed and then submitted again
- **THEN** exactly one welcome email was sent

#### Scenario: Google sign-up
- **WHEN** a new user signs in with Google for the first time and then again
- **THEN** one welcome email and no verification email are sent

### Requirement: Reset requests for unverified accounts send the verification link

A password reset requested for an unverified password account SHALL send that account's verification link under the same
limits (60 seconds, 5 per 24 hours), and no other email. After a signed-out user verifies, `/verify-email` SHALL offer a
way to request the password reset.

#### Scenario: Forgotten password on an unverified account

- **WHEN** a reset is requested for an unverified password account
- **THEN** one email with a `/verify-email#token=` link is sent, saying the address must be confirmed before the
  password can be reset

#### Scenario: After verifying signed out

- **WHEN** the signed-out user verifies the address
- **THEN** the page offers both signing in and resetting the password
