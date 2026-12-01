## ADDED Requirements

### Requirement: A stale session credential does not block completion

On the completion lookup and completion submit operations, a session cookie or Personal Access Token that is present
but does not resolve to a valid session or token (unknown, expired or revoked) SHALL be treated as no authenticated
session: the request SHALL be evaluated exactly as an unauthenticated completion request, authorized by the
completion token alone. A credential that does resolve SHALL still be checked against the Connector's owner. This
leniency SHALL apply to those two operations only; every other route SHALL keep refusing a present-but-invalid
credential with `401 Unauthorized`.

#### Scenario: A stale session cookie does not prevent the lookup
- **WHEN** a lookup request carries a valid completion token and a `helio_session` cookie that is unknown or expired
- **THEN** the response is the pending Connector's auth shape, exactly as for a request with no cookie

#### Scenario: A stale session cookie does not prevent completion
- **WHEN** a completion request carries a valid completion token, a non-empty credential and a `helio_session`
  cookie that is unknown or expired
- **THEN** the credential is accepted and the completion is recorded as anonymous

#### Scenario: A stale session cookie does not turn a token refusal into a 401
- **WHEN** a lookup or completion request carries an invalid completion token and a stale `helio_session` cookie
- **THEN** the response is the same curated refusal an unauthenticated caller receives

#### Scenario: A valid session is still checked for ownership
- **WHEN** a completion request carries a valid completion token and a valid session of a user who does not own the
  token's Connector
- **THEN** the request is refused and no credential is bound

#### Scenario: Other routes still refuse a stale session cookie
- **WHEN** a request to any route other than the completion lookup or submit carries an unknown or expired
  `helio_session` cookie
- **THEN** the server responds with `401 Unauthorized` exactly as before

#### Scenario: The completion page opened with a stale cookie shows the form
- **WHEN** a browser holding a stale `helio_session` cookie opens a valid completion link
- **THEN** the completion form renders and can be submitted, and the browser is not redirected to the sign-in page
