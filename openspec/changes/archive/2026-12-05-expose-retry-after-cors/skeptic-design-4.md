## Skeptic Report — design gate (round 4, skeptic-design-4.md)

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/expose-retry-after-cors/HEL-1990`. HEAD `8fa37ce768466cb3a49e51a34503a2cbc5633a1a`. Only the change directory is untracked, so this is a planning-only tree.
- **Round-3 CR1 (each test proves its own emitter answered):** addressed in design.md D2 and tasks.md 2.1.
  - Every row now asserts a distinguishing `message`.
  - Rows 1, 2 and 5 use a count discriminator: the general budget is strictly larger, a non-429 at N, and the 429 at exactly N+1.
  - Row 1 runs on its own `ApiRoutes` instance.
  - Row 6's failure message names `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW`.
  - I checked the messages against the source:
    - `Draft preview busy`: `DraftPreviewRoutes.scala:70-71`.
    - `Insight refresh rate limit exceeded`: `ApiRoutesCoreWiring.scala:199`.
    - `Pipeline-run rate limit exceeded` and `Pipeline-run concurrency limit exceeded`: `PipelineRunExecutor.scala:152,194`.
    - `Too many CSV uploads are in progress; retry shortly`: `CsvUploadDirectives.scala:48`.
    - `Source fetch rate limit exceeded: this proposal needs a live fetch...`: `SourceFetchBudget.scala:21-24`.
    - The 503 comes through `SourceReadRefusal.scala:14`.
- **Round-3 CR2 (missing emitter):** row 12 was added for `SourceFetchBudget.charge`. Task 1.1's grep now also searches for `ServiceError.TooManyRequests(` and `ServiceError.ServiceUnavailable(` producers.
- **Every emitter is covered (my own grep of `backend/src/main/scala`):**
  - Header emitters (`` `Retry-After`( `` call sites):
    - `RateLimitDirective.scala:106`: rows 1, 2, 3, 5 and 6.
    - `DraftPreviewRoutes.scala:70`: row 4.
    - `CsvUploadDirectives.scala:47`: row 11.
    - `ServiceResponse.scala:80,84`: service errors.
  - `TooManyRequests` producers:
    - `PipelineRunExecutor:152` and `:194`: rows 7 and 8.
    - `LoginThrottle:38`: row 10.
    - `SourceFetchBudget:20`: row 12.
  - `ServiceUnavailable` producer: `SourceReadRefusal:14`, row 9.
  - `DraftSaveService:210-211` maps both errors to a body `retryAfterSeconds` field, not a header, as the design says.
  - A case-insensitive grep for a raw `retry-after` header found no other emitter.
- **Everything sits inside the `cors` scope:** `ApiRoutesTree.scala:86-88` has `handleRejections(corsRejectionHandler) { cors(corsSettings) { ... } }`. The only handler outside it is the CORS rejection handler (`http/TopLevelErrorHandlers.scala`).
- **Every seam exists with no visibility change:**
  - These are `ApiRoutes` constructor params (`ApiRoutes.scala:136-151`): `pipelineRunGuardRepo` (default null), `pipelineRunGuardConfig`, `productTelemetryConfig`, `rateLimitConfig`, `draftPreviewConfig` (which has `maxInFlightPerPrincipal`), `draftPreviewAfterNode`, `loginThrottleConfig`, `loginThrottleClock`, `connector`, and `dataSourceUrlResolveHost`/`dataSourceUrlIsBlocked`.
  - `core` is a `private val`, and `csvUploadGate` (`ApiRoutesCoreWiring.scala:73`) and the insight limiter are `private[api]`. The design correctly routes around both instead of widening them.
- **Row 12 can be driven without Claude:** `PipelineProposalRoutes` exposes `POST /api/pipelines/validate-proposal`. `ApiRoutesPipelineWiring.scala:267-268` builds `proposalSourceFetchBudget` over the shared `sourceFetchLimiter` with `pipelineRunGuardConfig.sourceFetchRateLimitPerWindow`. `SourceService.dryRunRestSchema` calls `beforeFetch()` (the charge) before any fetch. A small budget therefore yields the 429 without needing the fetch to succeed.
- **Row 11 is drivable:** the CSV permit is taken before the entity is read, and a refused request never buffers its body (`CsvUploadDirectives.scala:30-43`). Holding permits with never-completing chunked bodies is a sound approach.
- **D1 is feasible:** pekko-http-cors 1.1.0 (`build.sbt:301`) `CorsSettings` has `withExposedHeaders` (checked in the jar). The current settings set only origins and methods (`ApiRoutesServiceWiring.scala:310-312`). D3's method list matches line 312 exactly.
- **No test can pass vacuously:**
  - Task 2.1 requires every per-path test to be red only on the expose-headers assertion before D1, so the status, `Retry-After`, ACAO and own-emitter assertions are proven green against the real path.
  - Task 3.2 requires a mutation run, and C1 forbids a test that wraps a route in its own `cors`.

### Verdict: CONFIRM

### Non-blocking notes

- Row 12: name the concrete route in the test. `POST /api/pipelines/validate-proposal` is the simplest. Row 12 also shares `sourceFetchLimiter` with row 2. Its message discriminates it, but it needs its own `ApiRoutes` instance or principal so row 2's count discriminator stays exact.
- Row 8: "in-flight runs held/seeded" is the least specified row. Seeding non-terminal `pipeline_runs` rows for the owner through the existing repository is the straightforward way to do it; state which method the test uses.
- The spec delta's path list does not name the propose-time source-fetch budget explicitly. "each per-route rate limit" arguably covers it, since it draws on the same source-fetch bucket, but adding it would make the delta match design row 12.
- D3 does not pin credentials. A one-line `Access-Control-Allow-Credentials: true` assertion on the allowed-origin preflight would cover the driver's "credentials stay exactly as they are" clause.
