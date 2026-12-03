## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `8d6033168141bfa17d09b4e6875b48ca10e7442e` (planning artifacts untracked; no code yet). The review base
`resolve-review-base.sh <wt> main origin` resolves to the same SHA, so the base has not drifted.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/rest-429-backoff-throttle/HEL-597`.
- Read ticket.md, proposal.md, design.md, tasks.md, both spec deltas and skeptic-design-1.md.
- Live code read: `RestPagedFetch.scala` (whole), `RestRequestIssuer.scala` (whole), `RestApiConnectorDriver.scala`
  (whole), `SourceService.scala:140-180` (bare-url create) and `:489` (source preview), `InProcessPipelineEngine.scala:800-840`,
  `DataSourceProtocol.scala:205-235,578-627`, `PipelineRunPreview.scala:30,170-279` (both arms call `backend.execute`),
  `SourceSampleService.scala:128` (`loadRowsWithStats`), `RestPagedFetchDeadlineSpec.scala` (whole),
  `RestApiConnectorDriverPaginationSpec.scala:74,213-216` (the HEL-1013 429-on-page-3 test task 4.2 updates).
- Surface enumeration: `grep RestApiConfig(` (backend main) gives the same five sites as round 1; `grep -l pagination`
  over schemas/helio-mcp/backend: the extra hits (workspace-context schema, `context.ts`, `WorkspaceContextService`,
  `proposalHandlers.ts`, `AssistantConversationRoutes`) are list/page-envelope pagination, not REST config, so D8's surface
  list is complete: three JSON schemas, `RestApiConfigPayload` (12 fields -> `jsonFormat13`), the hand-built url create,
  `ProposalRestApiConfig` + `validatePagination` call at `PipelineProposalService.scala:683` (+ analyze), assistant tool
  schema text (`AssistantProposalToolSchemas.scala:206,585`), helio-mcp `restDataSourceSchema.ts`, `types.ts:516`,
  `write.ts:335/348`, `helioApi.ts:742/756`, `pipelinesHandlers.ts:97`.

Prior change requests (each checked against the artifacts AND the code, not the wording):
1. CR1 (time left / clock) — RESOLVED. D6 now states the signature change concretely: `RestPagedFetch` takes an
   injectable `nowMillis`, computes `deadlineAt` on it, `overdue = hit || now >= deadlineAt`, `bodyTimeout` derives from
   it, and `issue` gains a 4th arg `timeLeft: () => Option[FiniteDuration]`; fake sleep advances fake now. Against the
   live loop (`overdue` checked before `issue` and on both arms after it) this works: a wrapper `Left` while overdue maps
   to the existing `budgetError`. Only two constructors exist (driver + `RestPagedFetchDeadlineSpec`), and the latter's
   real-time tests keep working with the default clock. The "three pages x Retry-After: 50" test is red under M6 (page 3
   would record a 50 s sleep with ~20 s left).
2. CR2 (engine-path previews) — RESOLVED. D2 names `SourceSampleService`, `PipelineRunPreview.previewStep`/`previewOutputs`
   and the source-level arm, accepts them as retrying with the disclosed 20 s request-timeout trade-off; the spec's
   retry requirement lists them; test 9 pins the step-preview request count. Code confirms all of them reach
   `connector.fetch(config, maxRunRows, Internal)` (`InProcessPipelineEngine.scala:824`) and that the source preview
   alone uses the 2-arg `fetch` (`SourceService.scala:489`).
3. CR3 (no request after the deadline) — RESOLVED. D6: the wrapper re-checks `timeLeft` (with `hit` surfaced as
   `Some(0)`) after every wait and before every attempt; throttle and retry waits share the fail-fast clamp; test 4 adds
   "startTimer fires during a recorded wait -> zero further requests" and "throttle wait crossing the deadline fails".
4. CR4 (bare-url create) — RESOLVED. D8 and task 1.2 name `SourceService.validateRestCreate`'s url branch (confirmed at
   `SourceService.scala:156-176`, which hand-builds `RestApiConfig` after `validatePagination`); test 10 requires `400`
   and carry tests for connectorId and url creates, direct and proposal-applied.
5. CR5 (proposal capabilities) — RESOLVED. proposal.md lists `rest-source-pagination` under Modified Capabilities.
   Round-1 non-blocking notes were also absorbed (pre-jitter clamp + jitter capped, `maxRetries: 0` disables the
   predicate, `jsonFormat13`, unparseable `Retry-After` logged without the raw value, old-decoder test as a task check).

Driver items (a)-(e):
- (a) retries do not count against `maxRequests` (distinct pages), waits count against 120 s on the injected clock, a
  wait `>= timeLeft` fails at once; total requests bounded by `maxRequests * (1 + maxRetries)` and the deadline. Sound.
- (b) create/infer/test/source preview/HEL-1638 dry run/ephemeral keep the default predicate via `fetchFirstPage`,
  `inferSchemaForConnector`, `issueTest`, `fetchEphemeral*` (all confirmed to call `issuePage`/`issueTest` directly).
- (c) saturating Long parse + clamp before sleeping; `Retry-After: 99999999` fails with no recorded sleep (M3 red).
- (d) one `issuePage` per attempt re-runs `guardedPoolSettings` + `afterGuard` (confirmed in `RestRequestIssuer`); M4 red
  via a resolveHost stub that blocks on the second resolution.
- (e) `pekko.pattern.after` on the system scheduler; no `Thread.sleep` in main code under `domain/connectors` today.

Mutations M1-M10 each map to a test that asserts the mutated behaviour directly (request counts, recorded sleeps, the
stub's body text, the guard text, seam tests), so each can go red as designed.

### Verdict: CONFIRM

### Non-blocking notes

- D6 default `nowMillis = System.currentTimeMillis` replaces today's monotonic `Deadline` (nanoTime) for the paging budget;
  a wall-clock step could shorten or stretch the budget (the real timer still backstops the upper bound). Prefer a
  monotonic default (`System.nanoTime / 1e6`) for the deadline, keeping wall time only for HTTP-date parsing.
- Test 4 "a throttle wait crossing the deadline fails with the budget error": while not yet overdue, the loop names a
  wrapper `Left` as `Page N: <text>`, not `budgetError` (which needs the completed-page count only `RestPagedFetch`
  has). Pick the exact expected text in the test (the D5 "more than the N s left in the paging time budget" form is
  the natural one) so the evaluator is not left choosing.
- The HEL-1901 probe now shares the wrapper, so a 429 on an advisory probe can delay an otherwise-finished read by up
  to `maxWaitSeconds` (before: immediately `Inconclusive`). Self-approved in Planner Notes; worth a sentence in the PR.
- Spec "Interactive single-request paths" says "preview": name it as the source preview route
  (`GET /api/data-sources/:id/preview`) so it cannot be read as including the pipeline step/Output previews that the
  retry requirement says DO retry.
- The retry timing seam (`RestRetryTiming`) needs a driver constructor parameter for the driver-level specs (and the
  updated `RestApiConnectorDriverPaginationSpec` 429 test, which otherwise sleeps real backoff); D4 implies it, tasks
  do not say where it is injected.
