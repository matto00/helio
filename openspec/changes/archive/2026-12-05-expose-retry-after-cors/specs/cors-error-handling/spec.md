## ADDED Requirements

### Requirement: Retry-After is exposed to allowed cross-origin callers

The backend SHALL list `Retry-After` in `Access-Control-Expose-Headers` on every actual (non-preflight) response to a request from an allowed CORS origin, so browser JavaScript on that origin can read the `Retry-After` header of a `429` or `503` refusal. This SHALL hold for every refusal path that sends `Retry-After`: the general `/api` rate limit, each per-route rate limit, the pipeline-run guard, the draft-preview busy gate, a source read refused as busy, the propose-time source-fetch budget, the login lockout and the CSV upload gate.

Exposing headers SHALL NOT change the allowed origins, allowed methods, allowed request headers or credentials support. A request from a disallowed origin SHALL still receive no CORS headers.

#### Scenario: Rate-limited request from an allowed origin can read Retry-After
- **WHEN** a request carrying an allowed `Origin` is refused with `429` and a `Retry-After` header
- **THEN** the response's `Access-Control-Expose-Headers` includes `Retry-After`
- **AND** the response's `Access-Control-Allow-Origin` is that origin

#### Scenario: Busy source read from an allowed origin can read Retry-After
- **WHEN** a request carrying an allowed `Origin` is refused with `503` and a `Retry-After` header because a source read was busy
- **THEN** the response's `Access-Control-Expose-Headers` includes `Retry-After`

#### Scenario: Allowed origins and methods are unchanged
- **WHEN** a preflight request arrives from an allowed origin, or any request arrives from a disallowed origin
- **THEN** the allowed origins and allowed methods answered are exactly those before this change
- **AND** a disallowed origin still receives `403` with no `Access-Control-Allow-Origin` or `Access-Control-Expose-Headers` header
