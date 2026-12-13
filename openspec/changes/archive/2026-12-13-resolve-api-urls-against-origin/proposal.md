## Why

In production the SPA (Firebase Hosting) and the API (Cloud Run) are different origins, and Hosting has no `/api` rewrite, so any browser request to a root-relative `/api/...` URL gets the SPA's HTML shell instead of the API (HEL-2104 proved this for upload images). The pipeline run-status stream (`pipelineRunFanout.ts`, `usePipelineRunEvents.ts`) and the latest-run reconcile fetch build root-relative URLs, so live run-status updates very likely never arrive in production. Other bare `/api` URLs may exist.

## What Changes

- One shared API-URL builder in `frontend/src/services/` joins `API_BASE_URL` and an `/api/...` path; the upload-image builder (HEL-2104) and every raw `fetch`/navigation that targets the API use it (or `httpClient`, whose axios `baseURL` already is `API_BASE_URL`).
- Fix the run-events stream fetch and the `runs/latest` reconcile fetch in `pipelineRunFanout.ts`, the run-events fetch in `usePipelineRunEvents.ts`, and every other site the sweep finds.
- `API_BASE_URL` is normalised once at its definition: trailing slashes stripped (MCP_ORIGIN precedent).
- A repo-wide sweep inventory (in design.md) lists every frontend `/api` string literal used as a browser URL outside the allowed builders, each fixed or justified.
- A lint guard (zero-warnings ESLint) fails on a new root-relative `/api` browser URL outside the allowed builders, proved red by mutation.

## Capabilities

### New Capabilities
- `api-origin-url-resolution`: every browser request or URL the web client builds for the Helio API targets the configured API origin, never a root-relative `/api` path resolved against the SPA host; enforced by a lint guard.

### Modified Capabilities

## Impact

- Frontend only: `frontend/src/config/env.ts`, `frontend/src/services/` (new/extended builder), `pipelineRunFanout.ts`, `usePipelineRunEvents.ts`, any other swept site, `eslint.config.cjs` (guard), new unit tests. No backend, schema or migration change. Backend CORS must already admit the frontend origin on the SSE and latest-run routes (verified, not changed, unless the check finds a gap).
- Dev and e2e: `API_BASE_URL` is empty, so URLs stay root-relative and behaviour is unchanged.
