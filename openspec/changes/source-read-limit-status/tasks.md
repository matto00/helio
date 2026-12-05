## Standing Constraints

- [C1] Owner ruling 2026-12-05 (`busy-503`): a busy source-read refusal (instance read pool or per-account slots) answers 503 with `Retry-After`; every other source read-limit refusal answers 422 on every source-reading route. Curated message text is unchanged by the mapping.

## 1. Red first

- [x] 1.1 Read `CONTRIBUTING.md`, `MISTAKES.md`, the driver brief (`/home/matt/Development/helio/.concertino/scratch/HEL-1964/driver-brief.md`) and design.md.
- [x] 1.2 Re-grep `frontend/src` and `helio-mcp/src` for status/message dependence on these routes (502/422/503, "Request failed", "Pagination did not finish"); record findings in `files-modified.md` notes.
- [x] 1.3 Write unit specs: `SourceReadLimits.isBusyError` (with/without `Page n: `), `isLimitError` for the new body-limit and `maxRequests` prefixes, `bodyTooLargeMessage` (below and at the ceiling), `SourceReadRefusal` mapping (422 / 503 + retry-after / `None`).
- [x] 1.4 Write one route-level spec per source-reading route pinning status AND exact message, using the refusal design D9a names for that route (one whose output this PR changes, so the test is red before implementation; a deliberately-green case is labelled a guard in `mutations.txt`): `GET /api/data-sources/:id/sample` (config limit 422; busy 503 with `Retry-After`), `GET /api/sources/:id/preview` (body over limit; stored out-of-range `maxResponseBytes`), `POST /api/sources/:id/refresh`, `POST /api/sources/infer` REST and SQL, `POST /api/pipelines/analyze-proposal`, a pipeline dry run, `GET /api/pipelines/:id/steps/:stepId/preview` (primary limit; secondary-source limit via join/union/lookup; `maxRequests`; body over limit), `POST /api/pipelines/:id/preview`, `POST /api/pipelines/:id/run` (real: config limit 422; busy 503 with `Retry-After`), the hook trigger route (422), `POST /api/pipelines/apply-proposal` and `POST /api/proposals/apply`, each with an existing-`sourceId` REST root refused at run time (422 + curated message; inline roots keep the 201 blocked shape), draft save with a run (busy -> `run.code` 503 + `retryAfterSeconds`). SQL infer uses a real over-buffer query (design D9), never a stub needing a HEL-1943 file. Plus a run's `errorLog` carrying the body-limit and `maxRequests` messages. Plus a unit spec: a size `EntityStreamException` ("Request too large"), Content-Length and chunked, maps to the curated body message while any other `EntityStreamException` keeps "Request failed".
- [x] 1.5 Update the existing oversized-body assertions (`RestApiConnectorDriverErrorCapSpec` "report Request failed for 8388609 bytes ...", `RestApiConnectorDriverPaginationSpec` "fail naming page 2 when its body exceeds the per-response limit") to the curated message.
- [x] 1.6 Run the specs, commit the red run as `.txt` evidence under the change dir (no implementation yet).

## 2. Implementation

- [x] 2.1 `SourceReadLimits`: `isBusyError`, `BusyRetryAfterSeconds`, `BodyTooLargePrefix` + `bodyTooLargeMessage`, `MaxRequestsPrefix` + `maxRequestsMessage` (byte-identical to today's text); extend `isLimitError`; `SourceReadLimitException(message, busy = false)`.
- [x] 2.2 `RestResponseReads` / `RestRequestIssuer`: map only a body-size failure (`EntityStreamException` with summary "Request too large", defensively `EntityStreamSizeException`, and the new `ResponseBodyTooLargeException` from `countWithinLimit`) to `bodyTooLargeMessage(limit)`; `RestPagedFetch` uses `maxRequestsMessage`; `bodyLimit` uses `StoredBodyLimitPrefix` (byte-identical) and `isLimitError` matches it (design D6a).
- [x] 2.3 `EngineSourceLoadOps`: construct `SourceReadLimitException` with `busy = isBusyError(err)`.
- [x] 2.4 `ServiceError.ServiceUnavailable` + `ServiceResponse` 503 with `Retry-After`.
- [x] 2.5 `services/SourceReadRefusal.scala`; apply at sample, source preview, refresh, infer (REST/SQL), `PipelineProposalAnalyze` infer sites, `executionFailureError` (cause-chain aware). Keep the sample's limit arm ahead of the exact-class IAE arm.
- [x] 2.5a `DraftSaveService.runAfter`: `ServiceUnavailable` -> `DraftRunNotStarted(503, Some(retryAfterSeconds), message)` (design D5a). Grep every other `ServiceError` match with a default arm and record each as handled or intentionally defaulting in `files-modified.md`.
- [x] 2.6 Do NOT edit ReadOnlySqlGuard, ReadOnlySqlLexer, SqlReadOnlyTxn, SqlConnectionProbe, SqlConnectorDriver.
- [x] 2.7 Update any frontend/helio-mcp client and test found in 1.2 (if none, state so).

## 3. Contracts and docs

- [x] 3.1 CLAUDE.md: "Per-source read limits" bullet (status classes, body-limit message, `maxRequests`), the sample-route bullet ("`502` when the live source cannot be read" -> upstream only; 422/503 for limits), and any other route bullet stating a status for these refusals.
- [x] 3.2 Confirm no `schemas/` file lists these statuses (record the grep).

## 4. Verification

- [x] 4.1 Mutation proof: for each new assertion family, a named mutation (e.g. revert a site to `BadGateway`, drop busy flag, drop a prefix from `isLimitError`) turns it red; record in `mutations.txt`.
- [x] 4.2 Full affected spec files green; `sbt testFull` in shards under the timeout; frontend lint/typecheck/jest if frontend touched.
- [x] 4.3 (done by the evaluator, evaluation-1.md Phase 3) Live check on the lane backend (lane DB `helio_hel1964`): a REST source with a small `maxResponseBytes` against a larger body; sample, preview and step preview answer 422 with the curated message.
- [x] 4.4 No file created or grown past ~400 lines.
