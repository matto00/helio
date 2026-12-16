## MODIFIED Requirements

### Requirement: Returning users skip the landing page
The app SHALL store a non-sensitive "signed in" hint in `localStorage` whenever auth status becomes authenticated
(login, registration, OAuth callback, MFA verification or session rehydration). It SHALL remove the hint whenever auth
status becomes unauthenticated (logout, a session check answered `401`, or any other `401`). A session check that gets no
answer SHALL keep the hint. The hint SHALL contain no credential,
token or user identifier. When the hint is present, the landing page SHALL redirect to `/home` before first paint.
When it is absent, the landing page SHALL render normally.

#### Scenario: Signed-in user visits the root
- **WHEN** a user who has signed in on this browser visits `/`
- **THEN** they are redirected to `/home` and see the app home

#### Scenario: Stale hint
- **WHEN** the hint is present but the session has expired
- **THEN** the user is redirected to `/home`, the app's session check answers `401`, the hint is removed and the user
  lands on `/login`

#### Scenario: Temporary failure keeps the hint
- **WHEN** the hint is present and the app's session check fails without a `401`
- **THEN** the hint is kept

#### Scenario: Logout clears the hint
- **WHEN** the user logs out and then visits `/`
- **THEN** the landing page renders
