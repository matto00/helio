## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `8d6033168141bfa17d09b4e6875b48ca10e7442e` (planning artifacts untracked, no code yet).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/rest-429-backoff-throttle/HEL-597`.
- Read ticket.md, proposal.md, design.md, tasks.md, both spec deltas, and the base spec
  `openspec/specs/rest-source-pagination/spec.md`.
- Live code read: `RestRequestIssuer.scala` (issuePage/issueTest), `RestPagedFetch.scala` (whole file),
  `RestApiConnectorDriver.scala` (whole file), `DataSourceProtocol.scala` (validatePagination/toDomain/fromDomain),
  `DataSourceConfigCodec.scala` (`jsonFormat12(RestApiConfigPayload.apply)`), `PipelineProposalProtocol.scala`
  (ProposalRestApiConfig + toRestApiConfigPayload), `PipelineProposalService.scala:325,682` and
  `PipelineProposalAnalyze.scala:304` (paginationProblem at validate + analyze), `SourceService.scala:140-176,340-360,399`,
  `PipelineRunPreview.scala`, `InProcessPipelineEngine.scala:820-880`, helio-mcp `restDataSourceSchema.ts`,
  `write.ts:335/348`, `helioApi.ts:742/756`, `pipelinesHandlers.ts:97`, `types.ts:516`.
- Every `RestApiConfig(` construction site enumerated by grep: `DataSourceProtocol.scala:599` (toDomain),
  `SourceService.scala:164` (bare-url create), `RestSourceConnectorMigration.scala:135` (legacy migration, carries no
  pagination either — fine), driver ephemeral adapter, repository sentinel.
- Every `pagination` carry site enumerated by grep (backend + helio-mcp + schemas): the three JSON schemas named in D8
  are exactly the ones carrying `pagination`; the three MCP forwarding sites named in D8 are exactly the ones that exist.

Interaction checks (driver items a–e):
- (b) interactive paths: create/infer/test/source-preview/propose-time dry run (`inferSchemaForConnector`) all use
  `fetchFirstPage`/`issuePage`/`issueTest` directly, so keeping the default predicate there does keep them single-request.
  Sound. But see CR2: the engine-path previews are interactive and DO retry under this design.
- (c) clamp: saturating parse + fail-fast before sleeping is sound and testable (recorded sleeps).
- (d) guard per attempt: calling `issuePage` once per attempt re-runs `guardedPoolSettings` (resolve + pin) and
  `afterGuard` each time. Sound; test 5 + M4 can go red with a resolveHost stub that blocks on the 2nd call.
- (e) `pekko.pattern.after` on the system scheduler: sound.
- Default-on 429 retry for existing sources: defensible. The AC scopes backward compatibility to "non-429 responses",
  which explicitly leaves 429 free to change; `maxRetries: 0` restores today and test 7 pins byte-identity.
- (a) budget interaction: decision is right in intent (retries do not count against `maxRequests`; waits count against
  120 s; fail fast instead of sleeping past it) but the mechanism is under-specified and partly wrong — CR1.

### Verdict: REFUTE

### Change Requests

1. **D4/D6/D7 + task 2.4: specify how the retry wrapper learns the paging time left, and on which clock.**
   `RestPagedFetch` passes `issue` only `(request, afterGuard, bodyTimeout)`, and `bodyTimeout()` is
   `left.min(30.seconds)` (RestPagedFetch.scala, `bodyTimeout` val) — it cannot tell the wrapper that 100 s remain, so
   a wrapper using it would wrongly fail a `Retry-After: 40`. The deadline is a real `Deadline` (`totalTimeout.fromNow`,
   nanoTime), while D4/D7 put retry and throttle time on the injected `RestRetryTiming.nowMillis` with recorded (non-real)
   sleeps. With fake sleeps the real deadline never advances, so "waits accumulated across pages exhaust the 120 s budget"
   and M6 ("deadline ignored") cannot go red as designed. Required: state the signature change (e.g. a `timeLeft` /
   deadline handle passed to the wrapper, or the wrapper built inside `RestPagedFetch.fetch`), and state that the paging
   time-left used by the clamp is computed on the injected clock (fake `sleep` advances fake `now`), so a test such as
   "three pages each with `Retry-After: 50`, budget 120 s -> page 3 fails fast naming the time left, no sleep >= time
   left recorded" is red under M6.

2. **D2 / proposal / spec "Interactive single-request paths": the engine-path previews are not addressed.**
   `PipelineRunPreview.previewStep` / `previewOutputs` / source-level preview (interactive, synchronous routes) execute
   through the backend -> `loadRowsWithStats` -> `connector.fetch(config, maxRows, ...)`, i.e. the exact read D2 makes
   retrying. D2's rationale for excluding interactive paths ("a retry would hold the request past Pekko's 20 s request
   timeout") applies to them equally, and with the default `maxWaitSeconds: 60` they would now routinely outlive the
   request. The design must name these callers explicitly and either (a) accept them as retrying with the same disclosed
   trade-off as the sample route (and say so in the spec's "pipeline-run read" requirement), or (b) exclude them with a
   mechanism. Whichever is chosen must have a test asserting the request count for a step/output preview on 429.

3. **D6: the claim "the loop's overdue check runs after every wait" is false for the proposed mechanism.** The wait
   happens inside `issue` (the wrapper), and the wrapper then sends the retry directly; `RestPagedFetch.loop` checks
   `overdue` only before calling `issue` and after it returns. Since `issuePage` sends the request even when
   `bodyTimeout()` is `None` (it only discards the body), a retry after the deadline would violate the existing base
   requirement "No page request SHALL be started after the deadline" (rest-source-pagination spec, "Paging has a total
   time budget"). Required: the wrapper itself re-checks overdue/time-left after every wait and before every attempt
   (retry, throttled page, probe), and the throttle wait is subject to the same fail-fast clamp as a retry delay (D7
   currently only says it "counts against" the deadline; a `minIntervalMs` up to 60 000 can cross it). Add a test: the
   deadline timer fires (via the existing `startTimer` seam) during a recorded wait -> zero further requests reach the stub.

4. **D8 / task 1.2: the bare-`url` create path builds `RestApiConfig` by hand and is not listed.**
   `SourceService.validateRestCreate` url branch (`SourceService.scala:156-176`) validates `pagination` and copies it
   field-by-field into `RestApiConfig(...)`; it does not go through `RestApiConfigPayload.toDomain`. Unless it is
   changed to validate and copy `rateLimit`, a direct url create and a url-shaped proposal/MCP root would accept and
   silently drop `rateLimit` — the HEL-1900 class this ticket is told to avoid. Required: name this site in D8/tasks, and
   add carry tests asserting the persisted config keeps `rateLimit` for BOTH a `connectorId` and a `url` create (direct
   and proposal-applied), plus the `400` for an invalid `rateLimit` on the url branch.

5. **proposal.md "Modified Capabilities: (none ...)" contradicts `specs/rest-source-pagination/spec.md`,** which is a
   MODIFIED delta of "A failure partway through pagination fails the whole fetch" (removing the base's "No backoff or
   retry is performed"). List `rest-source-pagination` as modified in the proposal.

### Non-blocking notes

- D4 clamp vs jitter: with `Retry-After: 60` and default `maxWaitSeconds: 60`, `retryAfter + jitter > 60` fails for any
  non-zero jitter, so the outcome at the boundary depends on the random draw. Consider clamping on the pre-jitter value or
  capping jitter to the remaining allowance; pin the boundary with a fixed-jitter test.
- `maxRetries: 0` must also mean the `retryable` predicate returns false, otherwise the 429 body is discarded unread and
  the text changes; test 7 covers it, worth stating in D3.
- Rollback claim: `jsonFormat12` (spray) ignores unknown keys on read, so the old decoder ignoring a stored `rateLimit` is
  plausible; the design already says to verify it — keep that as an explicit task check, and note the format becomes
  `jsonFormat13`.
- D5 WARN log: fine as designed; additionally ensure an unparseable `Retry-After` is logged as "unparseable" without
  echoing the raw header value.
