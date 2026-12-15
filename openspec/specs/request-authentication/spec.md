# request-authentication Specification

## Purpose
Credential requirements (session or PAT) that gate access to protected API routes.

## Requirements

### Requirement: Auth and health routes remain public
The `/api/auth/register`, `/api/auth/login`, and `/health` routes SHALL NOT require authentication.
`POST /api/auth/logout` requires a valid session (resolved the same way as other protected routes) to
identify which session to delete.

#### Scenario: Register is accessible without credentials
- **WHEN** a request is made to `POST /api/auth/register` without a session cookie or `Authorization`
  header
- **THEN** the request is processed normally (not rejected with 401)

#### Scenario: Login is accessible without credentials
- **WHEN** a request is made to `POST /api/auth/login` without a session cookie or `Authorization`
  header
- **THEN** the request is processed normally (not rejected with 401)

#### Scenario: Health check is accessible without credentials
- **WHEN** a request is made to `GET /health` without a session cookie or `Authorization` header
- **THEN** the server responds with `200 OK`

#### Scenario: Logout requires a valid session
- **WHEN** a request is made to `POST /api/auth/logout` without a valid session cookie
- **THEN** the server responds with `401 Unauthorized`

### Requirement: GET /api/auth/me returns the authenticated user
The system SHALL expose `GET /api/auth/me` that requires a valid session (cookie or PAT bearer, per
the "Protected routes require a valid session" requirement). On success it SHALL return `200 OK` with
the user object `{ id, email, displayName, tier, createdAt }`. If the credential is missing, invalid,
or expired it SHALL return `401 Unauthorized`.

#### Scenario: Valid session cookie returns current user
- **WHEN** a `GET /api/auth/me` request is made with a valid `helio_session` cookie
- **THEN** the system returns `200 OK` with `{ id, email, displayName, tier, createdAt }`
- **AND** the response SHALL NOT include the password hash

#### Scenario: Missing credentials returns 401
- **WHEN** a `GET /api/auth/me` request is made without a session cookie or `Authorization` header
- **THEN** the system returns `401 Unauthorized` with `{"error": "Unauthorized"}`

#### Scenario: Expired session cookie returns 401
- **WHEN** a `GET /api/auth/me` request is made with a `helio_session` cookie whose `expires_at` is in
  the past
- **THEN** the system returns `401 Unauthorized` with `{"error": "Unauthorized"}`

### Requirement: Protected routes require a valid session
All `/api/dashboards` and `/api/panels` routes SHALL require a valid session, resolved from either an
`HttpOnly` session cookie (`helio_session`, browser sessions) or an `Authorization: Bearer <token>`
header carrying a Personal Access Token (`helio_pat_...`, non-browser API clients). Raw session
tokens SHALL NOT be accepted via the `Authorization` header. The resolved credential MUST exist and
MUST NOT be expired/revoked. Requests that fail this check SHALL be rejected before the route handler
executes.

#### Scenario: Valid session cookie grants access
- **WHEN** a request includes a `helio_session` cookie whose value hashes to a row in `user_sessions`
  that is not expired
- **THEN** the route handler executes normally and returns the expected response

#### Scenario: Valid PAT bearer header grants access
- **WHEN** a request includes `Authorization: Bearer helio_pat_<valid-token>` where the token hash
  exists and is not revoked
- **THEN** the route handler executes normally and returns the expected response

#### Scenario: Raw session token via Authorization header is rejected
- **WHEN** a request includes `Authorization: Bearer <64-char-hex-session-token>` (not a
  `helio_pat_`-prefixed token) and no session cookie
- **THEN** the server responds with `401 Unauthorized`

#### Scenario: Missing credentials returns 401
- **WHEN** a request to a protected route has neither a `helio_session` cookie nor an `Authorization`
  header
- **THEN** the server responds with `401 Unauthorized`
- **THEN** the response body is `{"error": "Unauthorized"}`

#### Scenario: Unknown or expired session cookie returns 401
- **WHEN** a request includes a `helio_session` cookie whose value does not exist in `user_sessions`,
  or exists but `expires_at` is in the past
- **THEN** the server responds with `401 Unauthorized`
- **THEN** the response body is `{"error": "Unauthorized"}`

### Requirement: PATs may carry an optional pipeline-scoped allow-list
`POST /api/tokens` SHALL accept an optional `scopedPipelineIds` field (a non-empty array of pipeline
ids the caller owns or has editor access to — viewer-only access is insufficient, since a viewer
grantee can never trigger a run and a token scoped to such a pipeline could never succeed). When
absent (the default), the created token behaves exactly as an unscoped PAT does today — full account
access on every authenticated route. When present, the token SHALL be persisted with that allow-list
and is subject to the confinement rule in the `external-run-hooks` capability, enforced once, ahead
of every route branch, so no route family (including optional-auth/public read routes) can resolve a
scoped token to unscoped identity. `GET /api/tokens` SHALL surface `scopedPipelineIds` (when set)
alongside the existing metadata fields; it SHALL NOT be required to authenticate.

#### Scenario: Minting an unscoped token is unaffected
- **WHEN** `POST /api/tokens` is called with `{ "name": "..." }` and no `scopedPipelineIds`
- **THEN** the system returns `201 Created` with a token that authenticates every authenticated
  route exactly as before this change

#### Scenario: Minting a scoped token
- **WHEN** `POST /api/tokens` is called with `{ "name": "helio-news", "scopedPipelineIds":
  ["<owned-pipeline-id>"] }`
- **THEN** the system returns `201 Created` with a raw `helio_pat_...` token, and
  `GET /api/tokens` subsequently lists that token's `scopedPipelineIds`

#### Scenario: Scoping to a pipeline the caller cannot access
- **WHEN** `POST /api/tokens` is called with `scopedPipelineIds` containing a pipeline id the caller
  neither owns nor has been granted access to
- **THEN** the system returns `400 Bad Request` and does not create the token

#### Scenario: Scoping to a pipeline the caller can only view
- **WHEN** `POST /api/tokens` is called with `scopedPipelineIds` containing a pipeline id the caller
  has only viewer (not editor/owner) access to
- **THEN** the system returns `400 Bad Request` and does not create the token

#### Scenario: Scoping to an empty array is rejected
- **WHEN** `POST /api/tokens` is called with `scopedPipelineIds: []`
- **THEN** the system returns `400 Bad Request`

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
