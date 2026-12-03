## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `f98db045a057ed1352303a243458b9a063254f08`. The diff base was resolved live with `resolve-review-base.sh` and came back as `8d6033168`, the merge base. `origin/main` has since moved to `933101537`; see the notes below.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/rest-429-backoff-throttle/HEL-597`.

- **AC1: a 429 with `Retry-After` is retried and succeeds.**
  - In `RestRetry.scala:136-166` (`afterRetryable`), the delay is the parsed `Retry-After` plus jitter. `attempt` then calls `issueOnce` again.
  - The end-to-end proof is `RestRateLimitPreviewSpec`. It runs a real `PipelineRunService` run and a step preview against a real Pekko HTTP stub on an embedded Postgres. `/ratelimited` answers 429 with `Retry-After: 1` and then 200. Result: `rowCount 2`, two requests, and recorded sleeps of `Vector(1000)`.
  - I re-ran it myself and it passed. The WARN line `retry 1 of 3 after 1000 ms (the API asked to wait)` was visible.
  - `RestRateLimitRetrySpec` covers the paged page-2 and unpaged cases.

- **AC2: backoff is bounded and jittered, and exhaustion gives a curated error.**
  - The checks for `maxRetries`, for `maxWaitSeconds` (cumulative `waited`), for the paging `budgetLeft` and for the throttle remainder all fail fast without sleeping.
  - Jitter is capped to the remaining room.
  - The exhausted message is `HTTP 429: still rate limited after N retries`. A retryable body is discarded unread in `RestRequestIssuer.issueOutcome`, so no body can reach the message.
  - Tests cover: exhaustion; a hostile `99999999`; a saturated 26-digit value; the `maxWaitSeconds` boundary; cumulative waits; and page 3 failing fast at 20 s left.

- **AC3: the throttle is verified with a mocked clock.** The `minIntervalMs: 500` test checks the start gaps of 8 requests on the fake clock, and that the first request is not delayed. A throttle that would cross the deadline fails with the C3 text.

- **AC4 and AC6: non-429 statuses keep their behaviour.**
  - The `retryable` predicate is false for everything except 429, and 503 only with the opt-in. With `maxRetries: 0` it is false everywhere.
  - Non-retryable statuses still go through `RestResponseReads.errorText`, unchanged.
  - Tests pin `HTTP 500: boom`, `HTTP 404: gone`, `HTTP 503: down` and `HTTP 429: slow down` at `maxRetries: 0`.
  - `issuePage` keeps its signature and behaviour: it delegates with `_ => false`, so the `Retryable` arm is unreachable.

- **AC5: ScalaTest coverage exists with mocked HTTP.** I ran 9 suites myself on the lane DB with an empty `ANTHROPIC_API_KEY`: `RestRateLimitRetrySpec`, `RestRetrySpec`, `RestRateLimitPreviewSpec`, `RestApiConnectorDriverPaginationSpec`, `RestPagedFetchDeadlineSpec`, `RestPagingEarlyStopSpec`, `ProposalRestRateLimitCarryoverSpec`, `RestRateLimitConfigSpec` and `ProposalRestApiConfigSpec`. Result: `Tests: succeeded 127, failed 0`. The output shows the tests actually executed, not a cached no-op.

- **Driver additions:**
  - **(a) Budget interaction.**
    - A retry does not count against `maxRequests`; there is a test of 4 pages under `maxRequests: 2`.
    - Waits count against the 120 s budget, because `timeLeft` runs on the injected clock.
    - A wait at or beyond the time left fails fast. The deadline is re-checked after every wait and before every attempt (`RestRetry.scala:117-124`).
  - **(b) Interactive paths.**
    - Every caller of the 3-arg `fetch(config, maxRows, ctx)` is in `InProcessPipelineEngine.scala:824` (grep confirmed).
    - Preview (`SourceService:471`, 2-arg `fetch`), infer, test and `inferSchemaForConnector` still call `issuePage` directly with no retry.
    - The test pins one request and today's text for each of them.
  - **(c) Clamp.** Delta-seconds longer than 12 digits saturate.
  - **(d) Egress guard per attempt.** `issueOutcome` runs `guardedPoolSettings` on each call. The `flip.test` test checks the guard runs again before a retry, and M4 is red.
  - **(e) No `Thread.sleep`.** The live sleep is `pekko.pattern.after` on the scheduler. A scan test asserts that at least one file was scanned.

- **Config, contract and validation:**
  - **Live check:** I started servers on 6029/8936 with the lane DB.
    - `POST /api/pipelines` with an inline REST root and `rateLimit:{"maxRetries":2,"retries":5}` returned `400 {"message":"rateLimit.retries is not accepted"}`.
    - `{"maxWaitSeconds":0}` returned `400 ... must be an integer from 1 to 120`.
    - Afterwards no pipeline or source had been created. Servers were stopped with `stop-servers.sh`.
  - **Inline roots** reach `SourceService.createRest` → `validateRestCreate` (`PipelineRootWrites.scala:70`).
  - **Schemas:** all three schemas and the assistant tool text carry `rateLimit`, and `check:schemas` exits 0.
  - **helio-mcp:** `.strict()` zod schema and three forwarding sites. `npx jest helio-mcp/src` (3 workers): 87 suites and 1001 tests passed, including `restRateLimitSeam.test.ts`.

- **Moves are behaviour-preserving.** I read the code moved in `dd543aa96` and `f98db045a` directly:
  - `RestRootSelector.rows` is a verbatim copy of `toRowsEither`'s body. The logger category stays the driver's class.
  - `QueryParams` and `DeniedPipelineResponse` were moved verbatim. Dead imports were removed.
  - `RestEphemeral.from` has the same body as `toEphemeral`; the only change is `validatePagination` → `validateTuning`, which validates pagination first and then rateLimit.
  - The bare-URL create uses `validateTuning` and carries `rateLimit`.
  - The unpaged `fetchWithRetry` builds the same request with the same 30 s body timeout and the same `fetchOverride` precedence as the old `fetch(config, ctx)`.

- **Red-first and mutations:**
  - `evidence/red-compile.txt` holds the compile red.
  - `evidence/red-cycle2.txt` holds the behavioural red for the two cycle-2 tests.
  - `mutation-M1..M10.txt` each name the production file, the replaced text and the failing tests. For example, M3 makes the hostile and cumulative-wait tests fail, and M9 makes the interactive one-request test fail.
  - The mutation logs are self-authenticating: each contains the test names and failure lines. They do not rely on mtime ordering.

- **Standing constraints C1-C4:**
  - **C1:** timing is injected through the driver's last constructor parameter.
  - **C2:** `nowMillis` comes from `System.nanoTime`; wall-clock time is used only for an HTTP-date.
  - **C3:** the budget and throttle texts are as specified.
  - **C4:** no file this PR touched or created grew past ~400 lines. Every over-limit file is at or below its line count on main: DataSourceProtocol 843→833, model 1058→1003, SourceService 547→529, helioApi.ts 1664→1625, types.ts 1553→1533, write.ts 1186→1186, PipelineProposalService 711→711, AssistantProposalToolSchemas 655→655.
  - Fresh results: `lint`, `check:openspec`, `check:spec-structure`, `check:scala-quality`, `check:helio-mcp-types` and `check:no-credential-leak` all exit 0.

- **UI:** there are no `frontend/**` changes, so the visual-judgment step does not apply.

### Verdict: CONFIRM

### Non-blocking notes

- **Merge conflict with main.** `origin/main` has advanced two commits past the merge base, to `933101537` (HEL-547 and HEL-1771). `git merge-tree` reports one content conflict, in `helio-mcp/src/tools/write.ts`. It is a trivial import-line conflict: main adds `INFERRED_SCHEMA_TYPES_NOTE` to the `canonicalColumnTypes` import next to this branch's new imports. Five other shared files auto-merge. The rebase will change the head, so merge readiness has to be re-established on the new SHA.
- **Live sleep not exercised in real time.** No test runs `RestRetryTiming.live`'s sleep (`pekko.pattern.after`) in real time; every retry test injects the fake timing. A live end-to-end run against a loopback stub is not possible through the running app, because the egress guard blocks loopback. The idiom is standard and simple, so I accepted it by reading the code.
- **Throttle wording.** A throttle remainder can exceed the retry allowance; it now fails with its own text. The `Retry-After: 0050` → "0050 s" wording point the evaluator raised is cosmetic only.
- **Pekko request timeout.** As the design already discloses, the sample route and step preview can hold a request past Pekko's 20 s request timeout while waiting on a `Retry-After`.
