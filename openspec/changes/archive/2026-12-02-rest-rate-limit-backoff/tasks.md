## Standing Constraints

- [C1] Retry/throttle timing is injected (`RestRetryTiming` through a new last driver constructor parameter and `RestPagedFetch`); a fake sleep advances the fake clock; no test sleeps real backoff and no code uses `Thread.sleep`.
- [C2] The paging deadline's default clock is monotonic (`System.nanoTime`-based); wall-clock time is used only to resolve an HTTP-date `Retry-After`.
- [C3] A throttle or retry wait that would cross the paging deadline fails as `Page N: HTTP <code>: ... more than the <n> s left in the paging time budget` (D5 form; the throttle form names the throttle), never by sleeping.
- [C4] Fix-in-PR (owner rule 2026-12-02): a file this PR creates or grows past ~400 lines is split in this PR (behaviour unchanged); lint and scan findings this PR causes are fixed in it, never deferred; pre-existing over-limit files not grown are HEL-1944 backlog.

## 1. Backend: config and validation

- [x] 1.1 Add `RestRateLimit` (parse/toJson, defaults, bounds, unknown-key refusal) and `RestApiConfig.rateLimit`; verify by `RestRetrySpec` parse cases
- [x] 1.2 Carry `rateLimit` through `RestApiConfigPayload` (toDomain/fromDomain, infer/test validate-and-drop), `DataSourceConfigCodec` (jsonFormat13) and the bare-url create in `SourceService.validateRestCreate`; verify by codec round-trip, an old-decoder-ignores-key test, and `400`/carry tests for connectorId and url creates
- [x] 1.3 Carry `rateLimit` through `ProposalRestApiConfig`, `toRestApiConfigPayload` and a `rateLimitProblem` at both validate and analyze sites; verify by a carry-over spec
- [x] 1.4 Add `RestRateLimit` to the three JSON schemas and the assistant tool schema text; verify the schema-drift check passes

## 2. Backend: retry and throttle

- [x] 2.1 `RestRequestIssuer.issuePage` takes a `retryable` predicate (default none) and returns a distinct body-free outcome for a retryable status; verify existing REST driver specs pass unchanged
- [x] 2.2 `RestRetry.scala`: `Retry-After` parsing (seconds, HTTP-date, saturating), D4 delay maths, injected `RestRetryTiming`; verify by unit tests
- [x] 2.3 Retrying + throttling wrapper per read (guard per attempt, fail-fast clamps, D5 messages, WARN logs without URI); verify by `RestRateLimitRetrySpec`
- [x] 2.4 `RestPagedFetch`: injected `nowMillis` deadline, `timeLeft` as the issue function's 4th argument; verify existing `RestPagedFetchDeadlineSpec` and pagination specs pass
- [x] 2.5 Wire the wrapper into the paged read and the unpaged engine read only (re-check timeLeft after every wait and before every attempt); verify interactive paths keep one request and the step preview retries

## 3. helio-mcp

- [x] 3.1 Add `rateLimit` to `restDataSourceSchema.ts` (`.strict()`), `types.ts`, the three forwarding sites and the REST tool description; verify by zod and seam tests

## 4. Tests

- [x] 4.1 Commit the red run (as .txt) of the new specs against unchanged code before implementation
- [x] 4.2 Design test plan items 1-10 green; update the HEL-1013 429-on-page-3 test to the new behaviour
- [x] 4.3 Run mutations M1-M10, each shown red, evidence committed as .txt
- [x] 4.4 PR body notes that a 429 on the advisory HEL-1901 probe can now delay a finished read by up to `maxWaitSeconds`
- [x] 4.5 Run full spec files for every touched REST/source/proposal spec, helio-mcp tests and the schema-drift check
