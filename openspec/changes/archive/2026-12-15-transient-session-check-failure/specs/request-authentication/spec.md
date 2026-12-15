## ADDED Requirements

### Requirement: A failed credential lookup is not reported as an invalid credential
When the server cannot look up a presented session cookie or Personal Access Token because the lookup itself fails (for
example a database error), it SHALL answer `503 Service Unavailable` with a fixed message and SHALL NOT run the route
handler. It SHALL NOT answer `401`, which is reserved for a credential that is missing, unknown, expired or revoked. The
failure SHALL be logged without the credential or its hash. This SHALL hold on every route that resolves a caller,
including routes with optional authentication and the connector completion routes.

#### Scenario: The session lookup fails
- **WHEN** a request carries a `helio_session` cookie and the session lookup fails
- **THEN** the server answers `503`, the route handler does not run, and the body contains no exception text

#### Scenario: The token lookup fails
- **WHEN** a request carries a `helio_pat_` bearer token and the token lookup fails
- **THEN** the server answers `503`, not `401`

#### Scenario: An unknown session is still refused
- **WHEN** a request carries a `helio_session` cookie that matches no valid session
- **THEN** the server answers `401 Unauthorized`
