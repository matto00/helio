## ADDED Requirements

### Requirement: The PAT liveness check reads an endpoint that lists no tokens
helio-mcp SHALL decide whether a PAT is still accepted (at the consent callback and at the `/mcp` liveness gate) by
calling `GET /api/auth/me` with the PAT as a bearer credential, and SHALL NOT call any `/api/tokens` route for this
check. The response body SHALL NOT be read or logged. The status mapping SHALL be unchanged: `200` is live, `401` is
rejected, `429`/`5xx`/network error/timeout is unknown, and any other `4xx` (for example a scoped PAT's `403`) is
refused.

#### Scenario: Live PAT
- **WHEN** the backend answers `GET /api/auth/me` with `200` for the connector's PAT
- **THEN** the callback issues a code and the liveness gate serves `/mcp`

#### Scenario: Revoked PAT is detected through the new probe
- **WHEN** the connector's PAT has been revoked in Settings and its liveness entry is stale
- **THEN** `GET /api/auth/me` answers `401` and the next `/mcp` request gets `401` with `error="invalid_token"`

#### Scenario: The probe never touches token management
- **WHEN** helio-mcp checks a PAT's liveness
- **THEN** no request is sent to any `/api/tokens` path
