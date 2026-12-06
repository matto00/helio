## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: openspec/changes/expose-retry-after-cors/{ticket,proposal,design,tasks}.md and specs/cors-error-handling/spec.md (untracked, HEAD 8fa37ce768466cb3a49e51a34503a2cbc5633a1a).

### What I verified (with evidence)

- **Emitter table is complete.** `grep -rn '`Retry-After`(' backend/src/main/scala` shows exactly four header emitters: `api/http/RateLimitDirective.scala:106`, `api/http/CsvUploadDirectives.scala:47`, `api/routes/ServiceResponse.scala:80,84` (TooManyRequests, ServiceUnavailable), `api/routes/pipelines/DraftPreviewRoutes.scala:70`. No `RawHeader("Retry-After"...)` anywhere. Every design table row maps to one of these; nothing is missing.
- **All emitters are inside the `cors(...)` scope.** `ApiRoutesTree.scala:87-90`: `handleRejections(corsRejectionHandler) { cors(corsSettings) { handleExceptions { handleRejections { ... health.routes ~ pathPrefix("api") { requireCsrfHeader { rateLimit(...) { confineScopedToken { concat(pathPrefix("auth") {...}, ...` . The general limiter (line 106), the auth routes (login lockout), DataSourceRoutes/DataSourcePreviewRoutes (CSV gate, lines 226/237), OutputRoutes (insight refresh, 270), ProductEventRoutes (354) are all below it. Only `corsRejectionHandler` is outside.
- **Settings change is one line.** `ApiRoutesServiceWiring.scala:310-312` builds `corsSettings` with origins + methods only; no exposed headers. No existing test references `Expose-Headers` (grep of backend/src, frontend/src, e2e: zero hits), so D1 cannot break an existing assertion.
- **Client header audit is complete.** Grep of `headers.get`, `headers[`, `.headers?.[`, `getResponseHeader`, `content-disposition`, `etag` in non-test `frontend/src` returns exactly the four reads in design.md (`runToUpdate.ts:53`, `draftPreviewClient.ts:111`, `pipelineRunFanout.ts:281`, `usePipelineRunEvents.ts:216`); every other `headers` hit is table column data.
- **D2 cannot pass vacuously as specified** (assembled `ApiRoutes(...).routes`, allowed Origin, asserting status + Retry-After + ACAO + ACEH, red-first, mutation). Sound.
- **Constructor seams (the claim I was asked to check) — partly false.** `ApiRoutes.scala:142-185`: `pipelineRunGuardRepo`, `pipelineRunGuardConfig` (carries `sourceFetchRateLimitPerWindow`), `productTelemetryConfig`, `rateLimitConfig`, `draftPreviewConfig`, `draftPreviewAfterNode`, `loginThrottleConfig`, `loginThrottleClock`, and `connector: RestApiConnectorDriver` (line 40) exist. But:
  - CSV upload gate: `ApiRoutesCoreWiring.scala:73` `new CsvUploadGate(CsvUploadGate.maxConcurrentFromEnv())` — env only (default 2), no constructor seam.
  - Insight refresh limiter: `ApiRoutesCoreWiring.scala:173-182` reads `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW` from env (default 6), no constructor seam. (`OutputRoutes.scala:181` applies the limiter before the body/service, so 7 POSTs to any output id reach it without seeding.)
  - HEL-1964 busy 503: design calls this "the likely" undrivable path, but an honest seam exists: `ApiRoutes(connector = new RestApiConnectorDriver(..., largeReadGate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)))` (`RestApiConnectorDriver.scala:39-60`), holding the permit exactly as `backend/src/test/scala/com/helio/api/routes/pipelines/SourceReadLimitRunRouteSpec.scala:39-50` does, yields 503 + `Retry-After: 10` from a real run/sample route. Meanwhile the fallback D2 offers ("reached via the assembled tree with a stubbed service") has no seam — ApiRoutes takes repos and a connector, not services — so it contradicts D2's own "no new production seam".

### Verdict: REFUTE

The design's core (D1, D3, D4, D5, the audit, the scope) is sound. The refutation is narrow: D2's seam claim is wrong in three places, and the one place it plans a weaker fallback is the one where the honest route exists, while the two paths that really lack a seam get no plan. Under the driver's binding "every path covered by its own test, red first", an executor following D2 literally would either ship an unnecessary weaker-claim test for the 503 or stall on the CSV gate.

### Change Requests

1. **design.md D2, seam list**: replace "etc." with the actual seam per path, and state plainly that the CSV upload gate (`ApiRoutesCoreWiring.scala:73`, env-only `CsvUploadGate.maxConcurrentFromEnv()`) and the insight refresh limiter (`ApiRoutesCoreWiring.scala:173`, env-only default 6) have NO constructor seam.
2. **design.md D2, HEL-1964 busy 503**: remove "the likely one" and the "stubbed service" fallback. Plan it through the assembled tree with the existing `connector` seam: pass a `RestApiConnectorDriver` with an injected `LargeReadGate(permits = 1, acquireTimeout = short)`, hold the permit, hit a route that reads a `maxResponseBytes`-above-default REST source (run or `/api/data-sources/:id/sample`), assert 503 + `Retry-After` + ACEH — modelled on `SourceReadLimitRunRouteSpec.scala:39-50`.
3. **design.md D2, insight refresh**: plan it as "default limit (6) through the assembled tree, POST until 429 within a bounded loop", noting the env dependency (the test must not assume a value if `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW` is set; a bounded loop asserting a 429 arrives within N attempts is robust).
4. **design.md D2, CSV upload gate**: give it a concrete plan within "no new production seam", e.g. hold the default 2 permits with two multipart requests whose `HttpEntity.Chunked` source never completes (invoked asynchronously via `Route.toFunction`), then a third multipart request gets 429; release the held streams in `finally`. If the executor finds this unworkable, the design must say what the alternative is and whether adding a constructor seam is permitted (it is currently forbidden), rather than leaving it to the generic fallback clause.
5. **design.md D2, pipeline-run guard**: note that `pipelineRunGuardRepo` defaults to `null`, which skips the guard entirely (`ApiRoutes.scala:135-141`), so the test must pass a real `PipelineRunGuardRepository` in addition to a small `pipelineRunGuardConfig`.
6. **tasks.md 2.1**: list the paths explicitly (general limiter, source fetch, draft-preview rate, draft-preview busy, product events, insight refresh, pipeline-run guard rate and concurrency, HEL-1964 503, login lockout, CSV gate) so "one test per path" has a checkable count.

### Non-blocking notes

- `LoginThrottle.scala:92`'s stale comment is correctly left to HEL-1989 and reported in the PR.
- D3's guard is correctly labelled a guard (green before and after) with a mutation; keep it.
- The spec delta's "a disallowed origin still receives no CORS headers" matches D3; fine.
