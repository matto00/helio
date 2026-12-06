## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 93930ded7a6e1882aab983ed3821ec1defb2c567 (commits 58d551d2d red tests, 93930ded7 fix) against base 8fa37ce768466cb3a49e51a34503a2cbc5633a1a (resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (a backend test of a cross-origin 429 with `Retry-After` asserting ACEH contains `Retry-After`, shown red): met 12 times, once per refusal path. I re-ran the red myself (below).
- AC2 (no change to origins/methods) and the driver addition (credentials unchanged): the only production change is one added line, `.withExposedHeaders(Seq("Retry-After"))` at `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala:315`. The origins and methods lines are untouched. The D3 guard (`ApiRoutesCorsExposeRateLimitersSpec.scala:79-97`) pins the methods set, credentials `true`, the allowed-origin echo, and the disallowed-origin 403 with no ACAO/ACEH.
- Driver addition (every 429/503 `Retry-After` path has its own test): I re-derived the emitters from `backend/src/main/scala`: `RateLimitDirective:106`, `ServiceResponse:79-84` (fed by `SourceFetchBudget`, `LoginThrottle`, `PipelineRunExecutor:152,194` and `SourceReadRefusal`), `DraftPreviewRoutes:70` and `CsvUploadDirectives:47`. `DraftSaveService:210-211` maps the error to a body field and sends no header. All of these are covered by D2 rows 1-12, and the list matches design.md.
- Ticket scope item 2 (client header audit): I re-grepped `frontend/src`. The only non-safelisted header read is `Retry-After`, at `runToUpdate.ts:53` and `draftPreviewClient.ts:111`. `Content-Type` is safelisted. This matches design.md's table.
- Tasks 1.1-4.1 are all `[x]` and match what was built. There is no scope creep, no edit to `services/auth/*` or `LoginAttemptRepository`, and every new file is 37-131 lines (none near 400).
- Spec delta `specs/cors-error-handling/spec.md` matches the implemented behaviour.
- CONSTRAINTS C1 is honoured:
  - Every per-path test drives `new ApiRoutes(...).routes`: `CorsExposeApiBase.newRoutes`, `TwoUserRlsApiFixture:167-184` (through `DraftSaveApiFixture` and `DraftPreviewBoundFixture`, which binds that same `routes`), and `ApiRoutesCorsExposeSourceBusySpec.routes`.
  - Every one of those requests sends an allowed `Origin`, and no test wraps a route in its own `cors(...)`.
  - No production seam was added and no visibility was widened. The only `src/main` change is the one settings line. Every knob the tests use is an existing public constructor parameter or repository method, and the tests compile from outside the `api` package.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran fresh:
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.ApiRoutesCorsExpose* com.helio.api.ApiRoutesCorsErrorHandlingSpec"` in WORKTREE_PATH: 22 run, 22 succeeded.
- Wider shard `testOnly com.helio.api.ApiRoutes* com.helio.api.http.* com.helio.api.routes.pipelines.DraftPreview*`: 472 run, 472 succeeded. I ran shards instead of full `testFull` because of lane constraint C5 (600 s bound). Grep shows no other backend, frontend or e2e test inspects `Access-Control-Expose-Headers` or exact response-header sets.
- Red re-run: a detached scratch worktree at 58d551d2d (the identical tests with no `withExposedHeaders`; this is the same thing as the "remove Retry-After" mutation). 14 run, 2 succeeded (the D3 guard), 12 failed. Every one of the 12 failed with `Access-Control-Expose-Headers=List(): List() did not contain element "retry-after" (CorsExposeAssertions.scala:31)`. That assertion comes after status, `Retry-After` presence and positivity, and the ACAO echo (lines 25-29), so the red run was red only on the expose-headers assertion.
- My own mutation, in the scratch copy at HEAD: `.withAllowCredentials(false)` makes the D3 guard go red (`None was not equal to Some("true") (ApiRoutesCorsExposeRateLimitersSpec.scala:86)`, 5 succeeded and 1 failed). The guard can fail on credentials as well as on the methods mutation the executor showed. I removed the scratch worktree afterwards (`git worktree list` has no straggler).
- `check:scala-quality` is clean (no new soft warning on the added files), and `check:openspec`, `check:spec-structure`, `check:test-temp-dir-hygiene`, `check:no-credential-leak`, `check:repo-integrity` and `format:check` all pass.

Checklist:
- CONTRIBUTING [mechanical] rules: no inline FQNs, imports at the top, files within budget. Pass.
- DRY: the shared assertion trait and base fixture are reused across five specs, and the existing fixtures (`DraftSaveApiFixture`, `DraftPreviewBoundFixture`, `PagingRunHarness`) are reused rather than cloned. Pass.
- Each test proves its own emitter answered:
  - Rows 3, 4 and 6-12 assert the distinguishing message in green.
  - Rows 1, 2 and 5 pin the request count: 4, 3 and 3, which are budget + 1, while the general budget is 120. Row 1 runs on its own instance.
  - Row 6 is bounded at 50 and names the env var if no 429 arrives.
  - Row 11 holds permits with never-completing chunked multipart bodies, which a `finally` releases.
- Type safety, security, error handling, dead code, over-engineering: no issues.
- Executor lane slips (python3 in-place edit, sed -i on tasks.md): the working tree is clean at HEAD and tasks.md is intact. No damage.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed. The change is backend-only plus an openspec change dir.

### Overall: PASS

### Non-blocking Suggestions
- `red-run.txt` is a hand-filtered summary ("same assertion"), not raw output. Its claim that "the path's own distinguishing message/count assertions had already passed (they come first in assertReadableRefusal)" is inaccurate. The message check runs after the ACEH assertion (`CorsExposeAssertions.scala:32-35`), and the rows 3 and 7 count checks run after their loops, so neither ran in red. Emitter identity is still proven, because the green run executes them with identical test code. My raw re-run above independently confirms the red was only at `CorsExposeAssertions.scala:31`. Future evidence files should keep the raw failing lines.
- The CSV-gate test (row 11) prints a `MultipartUnmarshallers` stack trace when the held bodies are released empty. This is log noise only and the test passes. A well-formed closing boundary on release would quiet it.
- The row 2 and row 5 count discriminators rely on `RateLimitConfig.fromEnv()` giving a general budget above 3. That holds by default (120), and passing an explicit `RateLimitConfig(120, 60)` in those two tests would remove the env dependence.
- `LoginThrottle.scala:92`'s now-stale comment ("a cross-origin browser cannot read Retry-After") stays for HEL-1989, as the design says. Mention it in the PR body.
