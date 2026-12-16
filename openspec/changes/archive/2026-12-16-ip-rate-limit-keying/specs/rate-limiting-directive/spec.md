## REMOVED Requirements

### Requirement: A request this directive cannot key on a session or PAT is not rate-limited by it
**Reason**: HEL-837 limits these requests per client address.
**Migration**: See the capability `client-ip-rate-limiting`.

## ADDED Requirements

### Requirement: A request without a resolving credential is counted per client address
The general `/api` directive SHALL hand a request with no credential, or with one that does not resolve, to the per-address limit of
`client-ip-rate-limiting`, and SHALL NOT use a shared key for such requests. Directives with a route-specific limit inside the
authenticated tree SHALL keep counting only resolved principals.

#### Scenario: Invalid cookie from two addresses
- **WHEN** two addresses each send requests with an unresolvable session cookie and the first exhausts its budget
- **THEN** the first gets `429` and the second is still served

#### Scenario: An exempt route without a credential
- **WHEN** a credential-less `POST /api/pipelines/:id/draft-preview` arrives
- **THEN** it is counted against the per-address budget
