## Why

In prod the frontend and backend are on different origins. `Retry-After` is not a CORS-safelisted response header and the backend's CORS settings expose no headers, so browser JavaScript never sees `Retry-After` on any 429/503. The pipeline-run guard wording on Home (HEL-1578) and the draft-preview backoff silently fall back to defaults in prod.

## What Changes

- The backend CORS settings expose `Retry-After` to allowed cross-origin callers (`Access-Control-Expose-Headers: Retry-After` on actual responses).
- Allowed origins, allowed methods, allowed request headers and credentials support are unchanged.
- Backend tests prove, per refusal path that sends `Retry-After` (general `/api` limiter, the per-route limiters, pipeline-run guard, draft-preview busy, source read busy 503, login lockout, CSV upload gate), that an allowed-origin caller sees `Retry-After` listed in `Access-Control-Expose-Headers`.
- An audit of every response header the web client reads, each marked safelisted or exposed (design.md).

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `cors-error-handling`: adds a requirement that non-safelisted response headers the web client reads (`Retry-After`) are exposed to allowed origins.

## Impact

- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` (one settings line).
- New backend spec file(s) under `backend/src/test/scala/com/helio/api/`.
- No frontend change, no schema change, no migration.
