# e2e-rate-limit-reset-hook Specification

## Purpose
Let e2e tests clear the signed-in caller's own general rate-limit bucket through a test-only route, so they need not sleep out the window, while guaranteeing the route cannot be reached in production.

## Requirements

### Requirement: A test-only hook resets the caller's own general rate-limit bucket
The backend SHALL expose a rate-limit reset route only when it was started with the e2e test-hook flag enabled and
SHALL NOT expose it on Cloud Run. When exposed, the route SHALL require an authenticated session, SHALL reset only the
general `/api` limiter's bucket keyed by the calling principal, and SHALL leave every other principal's bucket and
every other limiter (source-fetch, draft-preview, product-events, insight-refresh, pipeline-run guard, login lockout)
unchanged. The route itself SHALL NOT be refused by the general `/api` limiter. The production default (flag unset)
SHALL be that the route does not exist.

#### Scenario: Absent in a production-configured backend
- **WHEN** the backend is built with the flag unset and a signed-in user calls the reset route
- **THEN** the response is the same `404` an unknown route gets, and that user's exhausted bucket still answers `429`

#### Scenario: Absent on Cloud Run even when the flag leaks
- **WHEN** the flag is set and the Cloud Run service marker (`K_SERVICE`) is present
- **THEN** the route is absent (`404`) and nothing is reset

#### Scenario: Resets only the caller
- **WHEN** the flag is enabled off Cloud Run, users A and B have both exhausted their general bucket, and A calls reset
- **THEN** A's next `/api` request is admitted, B's is still refused with `429`, and no other limiter's state changed

#### Scenario: Unauthenticated caller
- **WHEN** the flag is enabled and a caller with no session calls the reset route
- **THEN** it is refused and nothing is reset

#### Scenario: PAT caller is refused
- **WHEN** the flag is enabled and a caller authenticated by a personal access token (scoped or not) calls the route
- **THEN** it answers `403` and no bucket is reset

#### Scenario: Only the exact flag value enables the hook
- **WHEN** the flag is set to any value other than exactly `true` (for example `TRUE` or `1`)
- **THEN** the route is absent (`404`)

#### Scenario: A disabled backend still counts the request
- **WHEN** the hook is disabled and a signed-in user calls the reset route
- **THEN** the request is charged to that user's general bucket like any other `/api` request before its `404`

#### Scenario: No deploy configuration enables the hook
- **WHEN** the repository's deploy configuration (production workflow files, `infra/`, the backend `Dockerfile`) is
  checked in CI
- **THEN** the check fails if any of it sets the e2e test-hook flag, and a self-test proves the check fails on a
  planted mention

### Requirement: e2e specs reset the window instead of sleeping through it
An e2e spec that previously waited out the per-user `/api` rate window with a fixed sleep SHALL call the reset hook
instead and SHALL keep every assertion and request-budget check it had. Where the sleep also carried a timing premise
other than the rate window (for example a minimum time on screen), that part of the wait SHALL stay. Under CI an absent hook SHALL fail the test; in
a local lane whose backend lacks the hook the spec SHALL fall back to the original wait.

#### Scenario: Hook present in CI
- **WHEN** a migrated spec runs in the CI e2e job
- **THEN** it resets the window rather than sleeping 62 s, and its assertions are unchanged

#### Scenario: A dwell premise is kept
- **WHEN** a spec's sleep also kept a card on screen for more than 30 s
- **THEN** a dwell just over 30 s remains before the reset, and only the rest of the wait is removed

#### Scenario: Hook missing in CI
- **WHEN** the reset route answers `404` while `CI` is set
- **THEN** the test fails naming the missing hook rather than silently sleeping
