## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `dd543aa96af8f2d14bd05c47a383b4d28f0ed8c8` against base `8d6033168141bfa17d09b4e6875b48ca10e7442e`, resolved live with `resolve-review-base.sh`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (a 429 with `Retry-After` is retried after the given delay): met. `RestRateLimitRetrySpec` covers delta-seconds and HTTP-date values on unpaged reads and on page 2 of a paged read.
- AC2 (bounded, jittered backoff with a curated error on exhaustion): met. `maxRetries`, `maxWaitSeconds` and the paging budget each have a fail-fast clamp. The error texts follow D5 and contain no body.
- AC3 (the throttle paces requests on a mocked clock): met. Request starts are recorded as `0/500/1000/1500` and the first request is not delayed.
- AC4 and AC6 (non-429 statuses are terminal and backward-compatible): met. 500, 404 and 503-without-opt-in send one request and keep today's text. `maxRetries: 0` reproduces today's `HTTP 429: <prefix>` exactly.
- AC5 (ScalaTest with mocked HTTP): met. A real driver runs against a local stub with injected `RestRetryTiming`.
- Driver additions (a)-(e):
  - (a) A retry does not count against `maxRequests`; there is a test for this.
  - (a) Waits count against the 120 s budget. Page 3 fails at once with `Page 3: HTTP 429: the API asked to wait 50 s, more than the 20 s left in the paging time budget`.
  - (b) Interactive paths (`fetch(config, ctx)`, `inferSchema`, `testConnection`, `inferSchemaForConnector`) make one request each and keep today's text.
  - (c) `Retry-After: 99999999` and longer values saturate and fail with no sleep.
  - (d) The egress guard runs per attempt, because `issueOutcome` re-runs `guardedPoolSettings`. The `flip.test` re-resolution case confirms it.
  - (e) No `Thread.sleep` under `domain/connectors`. Live sleep uses `pekko.pattern.after`.
- The rule that no request starts after the deadline holds for retries. `RestRetrier.attempt` re-reads `timeLeft()` before every wait and after every wait. The `hit` flag reaches it as `Some(0)` (RestPagedFetch.scala:159-160). Covered by `RestRetrySpec` "send no further request when the deadline passes during a wait".
- Every REST-config surface carries `rateLimit`:
  - `RestApiConfigPayload.toDomain`/`fromDomain`
  - `DataSourceConfigCodec` (`jsonFormat13`)
  - the bare-url create (SourceService.scala:156-175)
  - infer/test, which validate and then drop it (SourceService.scala:399)
  - `ProposalRestApiConfig` plus `ProposalRateLimit.problem` at both validate and analyze
  - the assistant tool schema text
  - all three JSON schemas
  - helio-mcp: zod `.strict()`, `types.ts`, and all three forwarding sites
- Live HTTP seam, checked by me in the browser on the lane servers:
  - `POST /api/sources` with `rateLimit.retries` returned `400 {"message":"rateLimit.retries is not accepted"}`.
  - `POST /api/sources/infer` with `maxWaitSeconds: 0` returned `400 {"message":"rateLimit.maxWaitSeconds must be an integer from 1 to 120"}`.
- Standing constraints:
  - C1: honored. Timing is injected as the last driver constructor parameter, a fake sleep advances the fake clock, and there is no `Thread.sleep`.
  - C2: honored. `RestPagedFetch` defaults to `RestRetryTiming.monotonicMillis` (nanoTime); wall time is used only in `parseRetryAfterMillis`.
  - C3: honored. The throttle form names the throttle.
  - C4: honored for size. Each touched over-limit file is at or below its main line count: model 1058 -> 1004, DataSourceProtocol 843 -> 830, types.ts 1553 -> 1533, helioApi.ts 1664 -> 1625; the driver is now 373 lines. C4's lint clause: see Phase 2 CR1.
- Task items: all `[x]` match the diff.

### Phase 2: Code Review — FAIL
Gates, all run fresh by me in `WORKTREE_PATH` against the lane DB with `ANTHROPIC_API_KEY` empty:
- `sbt testFull` in 6 shards (`HELIO_TEST_SHARD_INDEX=0..5`, `COUNT=6`): 1012 + 1522 + 1915 + 2977 + 1660 + 1959 = 11,045 succeeded, 0 failed, all exit 0. The 5 cancels are the opt-in `HELIO_MEASURE` measurement tests.
- Targeted `testOnly` for connectors, source/pipeline protocols, the proposal and preview specs, and `services.sources`: 982 succeeded, 0 failed. Every new spec executed.
- Root jest (helio-mcp): 95 suites and 1047 tests passed, including `restRateLimitSeam.test.ts`.
- `npm run lint`: 0. `npm run format:check`: 0.
- `check:schemas`, `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:helio-mcp-types` and `check:no-credential-leak`: all 0.
- Frontend gates do not apply: no `frontend/**` file changed.

Moves in dd543aa96, compared line by line between the removed and added hunks:
- `QueryParams` (model.scala -> QueryParams.scala), `DeniedPipelineResponse` (DataSourceProtocol.scala -> DeniedPipelineResponse.scala), `toRowsEither` body (-> `RestRootSelector.rows`), `withCompleteChartAppearance` and its defaults (-> chartAppearance.ts), `RestPaginationInput` (-> restSourceInputs.ts) and `jsonResult` (-> tools/jsonResult.ts) are verbatim.
- The only differences are package/import headers, `export`, and the rename `toRowsEither` -> `rows` behind an unchanged delegating `toRowsEither`.
- `RestRootSelector` logs under `classOf[RestApiConnectorDriver]`, so the logger category is unchanged.
- The moves are behaviour-preserving. However, they left dead imports behind (CR1).

Mutation evidence M1-M10:
- Each named test fails for the reason the mutation targets:
  - M4: memoising the guard lets the `flip.test` retry through.
  - M6: `timeLeft = None` lets page 3 retry instead of failing fast, and lets the throttle sleep past the budget.
  - M9: `fetchFirstPage` retrying breaks the one-request interactive test.
  - M8: the body echo breaks the curated-text assertions.
- Caveat: each header's "in com.helio.domain.connectors.RestRateLimitRetrySpec" names the spec, not the mutated production file (RestRetry.scala, RestPagedFetch.scala, RestApiConnectorDriver.scala). See the suggestions below.
- I did not re-execute the mutations, because my role forbids code edits. The conclusions above come from reading each mutation against the code and the test.

Body, URL and header values never reach messages or logs:
- A retryable response's entity is discarded unread (`issueOutcome`, RestRequestIssuer.scala:119-121).
- The WARN lines carry only status, attempt, delay and the reason. An unparseable `Retry-After` is logged without its value.

Issues:
1. **Unused imports introduced by this PR (the [mechanical] dead-code rule; fix-in-PR).** The dd543aa96 moves took the only uses of three imports out of their files and left the imports behind:
   - `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala:10`: `import com.helio.services.pipelines.EvaluatedPipeline` has no remaining use. Its only use was `DeniedPipelineResponse.fromDomain`, now in DeniedPipelineResponse.scala.
   - `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala:5`: `CostReasonResponse` in `{CostReasonResponse, PipelineAnalyzeProtocol}` is now referenced only in the comment at line 629.
   - `backend/src/main/scala/com/helio/domain/model/model.scala:3`: `import com.helio.domain.json.CuratedDecode.{curatedDecodeError}` has zero uses left (5 occurrences on main, 4 of them in the moved `QueryParams` block; now only the import line remains).
   - The build has no `-Wunused` flag and `check:scala-quality` does not scan for this, so no gate catches it. These are still lint-class findings this PR causes.

### Phase 3: UI Review — PASS
Triggered by `schemas/**`. No frontend file changed, and no frontend code reads the REST source `rateLimit`/`pagination` config (grep of `frontend/src` finds only unrelated panel-pagination hits).

- Started lane servers with `start-servers.sh` (6029/8936); `assert-phase.sh servers` printed `PASS`.
- Registered a lane-DB user and loaded `/sources`: 0 console errors.
- Checked the live 400 seam described in Phase 1.
- Stopped the servers with `stop-servers.sh`, which printed `STOPPED`.
- No screenshots are cited as load-bearing evidence.

### Overall: FAIL

### Change Requests
1. Remove the three dead imports left by the dd543aa96 moves:
   - `DataSourceProtocol.scala:10`: delete `import com.helio.services.pipelines.EvaluatedPipeline`.
   - `DataSourceProtocol.scala:5`: narrow to `import com.helio.api.protocols.pipelines.PipelineAnalyzeProtocol`.
   - `model.scala:3`: delete `import com.helio.domain.json.CuratedDecode.{curatedDecodeError}`.
   - Re-run `Test/compile` and the connectors/sources shards.
   - Optionally grep every file this PR touched for any other import whose only use moved out.

### Non-blocking Suggestions
- **The throttle can exceed `maxWaitSeconds`.** RestRetry.scala:459-466: when `minIntervalMs` is larger than the retry delay, a retry waits the throttle remainder. That wait is not counted in `waited` and is not checked against `maxWaitSeconds`. So `{minIntervalMs: 60000, maxWaitSeconds: 1}` can wait about 60 s before a retry, although the spec says a request waits no more than `maxWaitSeconds` across its retries. The config is contradictory, but the code should resolve it in one stated direction: either fail fast with the "retry wait allows" text, or say in spec/design that throttle waits are exempt.
- **The saturated `Retry-After` message shows the wrong number.** RestRetry.scala:409 and 495: a delta-seconds value longer than 12 digits saturates to `Long.MaxValue / 4`, so the message reads "asked to wait 2305843009213693.9 s" instead of the value the API sent. Either keep the raw digit string for the message or phrase it as "more than <bound>".
- **The backoff clamp uses `c`, not `c/2`.** RestRetry.scala:490-502: the no-`Retry-After` path compares `c` (not the pre-jitter base `c/2`) against the allowance, and jitter room is `allowance - c`. This is safe (the delay never exceeds `c`) but stricter than D4 states. Either align the code or the design wording.
- **Mutation evidence headers name the wrong file.** `evidence/mutation-M1..M9.txt` headers say "in com.helio.domain.connectors.RestRateLimitRetrySpec"; they should name the mutated production file. M8 has no literal replaced/with diff.
- **One stale doc comment.** `helio-mcp/src/tools/pipelinesHandlers.ts:58` lists the rest_api config keys without `rateLimit`.
- **Lines packed to hold line counts.** `SourceService.scala:156` (one long nested `flatMap`/`map` tuple line) and `:175` (`pagination = pagination, rateLimit = rateLimit`) pack code onto existing lines to keep the count unchanged. A small helper returning `(pagination, rateLimit)` would read better.
- **The `Thread.sleep` source scan can pass vacuously.** `RestRateLimitRetrySpec` "never block a thread with Thread.sleep" uses a relative path; if the directory resolved empty, the test would pass without checking anything. Add an assertion that at least one `.scala` file was scanned.

Follow-ups named here, not filed: none beyond the suggestions above.
