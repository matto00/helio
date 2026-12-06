## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 93930ded7a6e1882aab983ed3821ec1defb2c567. The base was resolved live with resolve-review-base.sh: 8fa37ce768466cb3a49e51a34503a2cbc5633a1a.

### What I verified (with evidence)

- **Production diff is one line.** `git diff 8fa37ce76...HEAD -- backend/src/main` shows a single change: `.withExposedHeaders(Seq("Retry-After"))` plus a comment, at `ApiRoutesServiceWiring.scala:313-315`. The `withAllowedOrigins` and `withAllowedMethods` lines are untouched. Credentials still come from `CorsSettings.defaultSettings`, as before. `allowedHeaders` is not touched, so nothing widens what a cross-origin caller can send. The file is 316 lines (313 before).
- **I re-derived the emitter set independently** by grepping `backend/src/main/scala` for `Retry-After` and for `TooManyRequests(`/`ServiceUnavailable(`. The header is emitted in four places:
  - `RateLimitDirective:106`
  - `ServiceResponse:80,84`
  - `DraftPreviewRoutes:70`
  - `CsvUploadDirectives:47`

  `ServiceResponse` is fed by `SourceFetchBudget`, `LoginThrottle`, `PipelineRunExecutor:152,194` and `SourceReadRefusal`. `DraftSaveService:210-211` maps these errors to a body field, not a header. `PipelineAutoRunDebounceFirer` is internal and not on an HTTP path. All of this matches design.md's 12 rows.
- **Every emitter is inside the `cors` scope.** `Main.scala:347` binds `apiRoutes.routes` directly. In `ApiRoutesTree.routes`, everything is nested inside `cors(corsSettings)`. The only handler outside it is `corsRejectionHandler`, which answers a disallowed origin with 403.
- **The tests drive the assembled tree.** Every per-path spec builds `new ApiRoutes(...).routes` or uses the existing fixtures that do (`TwoUserRlsApiFixture` via `DraftSaveApiFixture`/`DraftPreviewBoundFixture`, and `PagingRunHarness` + `ApiRoutes` for row 9). Every request sends the allowed `Origin`, and no test wraps a route in its own `cors(...)`. There is no new production seam and no visibility was widened (C1).
- **Each test proves its own emitter answered:**
  - Rows 3, 4 and 6-12 assert a distinguishing message: `Draft preview rate limit exceeded`, `Draft preview busy`, `Insight refresh rate limit exceeded`, the pipeline-run rate and concurrency messages, `Source "paged-rows10": <BusyMessage>`, the lockout text, `Too many CSV uploads are in progress`, and `Source fetch rate limit exceeded`.
  - Rows 1, 2 and 5 pin the request count at budget + 1: 4, 3 and 3. Row 1 is on its own instance.
- **Green, fresh, at HEAD.** `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.ApiRoutesCorsExpose* com.helio.api.ApiRoutesCorsErrorHandlingSpec"`: `Total number of tests run: 22 / Tests: succeeded 22, failed 0`.
- **Red, fresh, at 58d551d2d.** I ran this in a detached scratch worktree, since removed. 58d551d2d has the same test code: `git diff 58d551d2d 93930ded7 -- backend` touches only `ApiRoutesServiceWiring.scala`, +3 lines. Running `testOnly com.helio.api.ApiRoutesCorsExpose*` gave `Tests: succeeded 2, failed 12`. All 12 per-path tests failed with `Access-Control-Expose-Headers=List(): List() did not contain element "retry-after" (CorsExposeAssertions.scala:31)`. That assertion runs after the status, Retry-After and ACAO checks (lines 25-29), so the red was isolated to the exposed header. The 2 passing tests are the D3 invariants guard, which is green before and after, as designed. The evaluator recorded mutations showing the guard can fail (methods and credentials); I did not repeat them.
- **AC1 met:** 12 cross-origin 429/503 tests assert ACEH contains `Retry-After`, shown red against the old settings. **AC2 met:** origins and methods are unchanged, by the diff and by the guard test.
- **Driver additions met:** each path has its own test, including the general limiter, the per-route limiters, the run guard, draft-preview busy, the HEL-1964 503, the login lockout and the CSV gate. `services/auth/*` and `LoginAttemptRepository` were not touched. The new files total 562 lines and the largest is 131, so no file passes ~400.
- **Client header audit:** I accept the design.md table on the evaluator's re-grep and the design-gate review. The only non-safelisted header the frontend reads is `Retry-After`.
- **No UI change**, so §4 does not apply.

### Verdict: CONFIRM

### Non-blocking notes
- I agree with the evaluator that `red-run.txt` is a hand-filtered summary, and its claim that the message and count checks "had already passed" in red is wrong. They run after line 31 or after the loop. Emitter identity is still established, because the identical test code passes them in green. My raw red re-run above is the authoritative red evidence.
- Rows 2 and 5 take the general budget from `RateLimitConfig.fromEnv()`. Tests do not read `backend/.env` (`Test / envVars := DevEnv.testEnv`, build.sbt:154), but a forked JVM inherits the shell env. An exported `RATE_LIMIT_REQUESTS_PER_WINDOW` of 3 or less would make the count discriminator ambiguous. The tests' names claim "general budget 120" without pinning it. Passing `RateLimitConfig(120, 60)` explicitly would close this.
- The comment at `LoginThrottle.scala:92` ("a cross-origin browser cannot read Retry-After") is now stale. HEL-1989 owns that file, so it should be mentioned in the PR body.
