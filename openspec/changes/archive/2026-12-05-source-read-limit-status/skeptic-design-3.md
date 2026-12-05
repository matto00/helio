## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at `6240a6653fe36b89fd2c6c1997906a909c322ebd`. The change directory is untracked: ticket, proposal, design,
tasks, and the specs `source-read-limits` and `source-sample-api`. Every conclusion below comes from the live code. I
formed my own view first and only then checked the prior reports.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio
  branch=bug/source-read-limit-status/HEL-1964`.

- **Every source-reading `BadGateway` site is in the design table.** I grepped `services/` for `BadGateway`.
  - Source-reading sites:
    - `SourceInferTestOps.scala:18,40,51` (SQL infer, REST infer by connectorId, REST infer by bare url);
    - `SourceRefreshPreviewOps.scala:44,59,86,97` (SQL/REST refresh, SQL/REST preview);
    - `PipelineProposalAnalyze.scala:284,321,328`;
    - `SourceSampleService.scala:150,153,159`.
  - All of them are in the table, and D3 routes them through `connectorFailure` and `fromThrowable`.
  - Out of scope, correctly: `DataSourceRefreshOps:173,213,256`, `DataSourceCsvTextCreateOps`,
    `DataSourceBinaryCreateOps` (URL fetches of CSV, text, PDF and image files), and the Claude-error sites.

- **`executionFailureError` consumers.** It is defined at `PipelineRunSupport.scala:35`. It is called by
  `PipelineRunPreview.scala:214,305` (step preview and Output preview) and by `PipelineRunTerminalWrites.scala:129`
  (dry and real runs).
  - `submit` is called from:
    - `PipelineRunSubmitRoutes:28`;
    - `HookTriggerService:74`;
    - `ProposalCreateOps:90`;
    - `DraftSaveService:174`;
    - the scheduler and the auto-run firer, which are not HTTP routes.
  - `ProposalCreateOps` (`PipelineProposalService.apply`) has three HTTP callers:
    - `PipelineProposalRoutes:50` (`POST /api/pipelines/apply-proposal`);
    - **`CombinedProposalRoutes:51` (`POST /api/proposals/apply`)**, through `CombinedProposalService.scala:115`
      `case Left(err) => Future.successful(Left(err))`;
    - `FirstRunDashboardService:141`, which only ever has CSV roots, so no HEL-1012 limit can reach it.
  - The combined route is not in the design. See Change Request 1.

- **`ServiceError` consumers with a default arm.**
  - `ServiceResponse.statusCodeFor` is an exhaustive match with no default arm, so the compiler will force a 503 arm.
    `DashboardAuthoringRoutes` reuses it.
  - `completeError`'s `case _` would give a `ServiceUnavailable` a 503 with no `Retry-After`. D4 adds the arm.
  - `DraftSaveService.statusOf` (`:185-192`, `case _ => 500`) is handled by D5a.
  - The assistant and patch-set paths reach only `validate` and the root dry run (kept shape). `AssistantToolExecutor`
    calls `testSql` and `*.validate` only.
  - Nothing else in a source-reading path pattern-matches `ServiceError`.

- **Cause-chain handling in D5 is sound.** `StepExecutionException.from` (`PipelineEngineTypes.scala:41-44`) wraps an
  `IllegalArgumentException` and keeps it as the cause, and `SourceReadLimitException extends IllegalArgumentException`.
  So a secondary source's limit exception sits on the cause chain, and `isStepConfigError` stays false for it.

- **Body-over-limit mapping (D6) targets exactly the exception Pekko raises.**
  - I checked the pekko-http-core 1.1.0 sources at `.concertino/scratch/HEL-1964/skeptic-pekko-src`.
    `HttpEntity.toStrict(timeout, maxBytes)` raises `EntityStreamException(ErrorInfo("Request too large", ...))` in two
    places:
    - a declared Content-Length over the limit (`scaladsl/model/HttpEntity.scala:97-101`);
    - streamed bytes passing the limit (`impl/util/package.scala:149-151`, the `ToStrict` stage).
  - The jar's `reference.conf` gives client `parsing.max-content-length = infinite` (line 401), so no
    `EntityStreamSizeException` precedes it.
  - The only REST `toStrict` call is `RestRequestIssuer.scala:130`, inside the `.recover` at `:139` that the design
    narrows.
  - `countWithinLimit` (`RestResponseReads.scala:34-45`) raises `IllegalStateException` in both of its branches. D6
    replaces it with `ResponseBodyTooLargeException`.
  - A `TimeoutException` and any other `EntityStreamException` keep "Request failed", and a unit spec pins that.

- **Every 422/503 refusal is classified.**
  - `isLimitError` (`SourceReadLimits.scala:84-88`) already covers too many values, both busy messages, too dense,
    the paging budget and the three SQL prefixes.
  - The design adds the body-limit prefix (D6), the stored `maxResponseBytes` prefix (D6a; `bodyLimit` at `:197-201` is
    the only producer) and the `maxRequests` prefix (D7; `RestPagedFetch.scala:99`, the only producer).
  - Stored-`rowCap`, stored-`maxResponseBytes` and engine refusals are already raised as `SourceReadLimitException` by
    `InProcessPipelineEngine.scala:131-132` (`withRowCap`) and `EngineSourceLoadOps.scala:163`.
  - SQL limit messages reach `Left` verbatim: `SqlConnectorDriver.failureMessage` returns the curated text of an
    `SqlReadLimitException` (`:235-237`). So `connectorFailure` classifies SQL infer, preview and refresh too.

- **HEL-1943 files stay unedited.**
  - D2 sets `busy` only at `EngineSourceLoadOps:163`.
  - Adding `busy: Boolean = false` with a default keeps `SqlConnectorDriver.scala:294`'s single-argument call compiling.
  - The SQL infer test drives a real over-buffer query, so no seam is needed. `inferSchema` goes through `execute`, which
    calls `connectionProperties(config, caps)` and sets `maxResultBuffer` (`SqlConnectorDriver.scala:99,156`).
  - Task 2.6 forbids editing all five files.

- **Clients.**
  - `frontend/src` has no 502/422/503 branch on these routes. The only 503 case is `landing/betaRequest.ts`, which is
    unrelated.
  - `helio-mcp/src/httpClient.ts` retries only 429 (`:279`), so a 503 cannot trigger an automatic duplicate run submit.

- **Prior required revisions are fixed, not just re-worded.**
  - Round 1: CR1 (Pekko exception), CR2 (D6a stored-`maxResponseBytes` prefix) and CR3 (real paths
    `/api/sources/:id/*`; the kept-shape dry run named) are all reflected in the design text.
  - Round 2: the run, hook, apply-proposal and draft-save routes are now in the design table, the spec route list, D5a,
    D9 and task 1.4.
  - The draft-save `ServiceUnavailable` arm is planned, the `RestApiConnectorDriverPaginationSpec` update is named, and
    the SQL infer approach is named.

- **Tests.** D9 and task 1.4 plan one route-level spec per listed route, pinning status and exact message. Task 1.6
  commits the red run first, and tasks 4.1 and D9 require a named mutation per assertion family.

- **Kept-shape exclusions agree between proposal, spec and design.** All three list:
  - create and config PATCH (`fetchError`);
  - the connection test (`error`);
  - the inline-root dry run (`fetchError`, or the 400 from `PipelineCreateDryRun.scala:67-71`).

  One kept shape is missing from all three. See Change Request 2.

### Verdict: REFUTE

The core mechanism is sound: classification, the mapping helper, the 503 with `Retry-After`, the cause-chain handling,
the body-limit exception match, and the HEL-1943 boundary all hold up. Two gaps remain in the route coverage and the
spec text. Both are cheap to fix, and both are inside this gate's brief: every route reached through
`executionFailureError`, and consistent kept-shape exclusions. Left as they are, they produce either an untested route
(against the ticket's "a test per route") or a spec statement the shipped code contradicts.

### Change Requests

1. **`POST /api/proposals/apply` (combined proposal apply) is a route that reports a run's failure, and the design never
   names it.**
   - The path:
     - `CombinedProposalRoutes.scala:47-52` calls `combinedProposalService.apply`;
     - that calls `CombinedProposalService.scala:115` `pipelineProposalService.apply`, which passes a `Left(err)`
       through unchanged;
     - that calls `ProposalCreateOps.scala:90` `submit`, which returns `executionFailureError(ex)`;
     - the result completes through `ServiceResponse.run`.
   - After D4/D5 it answers 422, or 503 with `Retry-After`, exactly like `apply-proposal`. But it is missing from the
     design table, the spec route list ("every route that runs a pipeline synchronously and reports its failure: ..."),
     D9 and task 1.4.
   - D5a's reasoning for giving `apply-proposal` and the hook route their own test ("it fails if either stops using the
     shared completion") applies here equally. The ticket AC requires a test per route.
   - Required:
     - add `POST /api/proposals/apply` to the design table (today 422, new 422/503);
     - add it to the spec's synchronous-run route list;
     - add a red-first, mutation-failable route test pinning 422 and the curated message in D9 and task 1.4.
   - Also record in the design that `POST /api/first-run/dashboard` and `/template` reach the same `apply` but only ever
     with CSV roots, so no HEL-1012 limit can reach them. That way the exclusion is stated, not silent.

2. **The spec makes `apply-proposal` answer 422/503 without exception, but its inline-root create-time fetch refusal
   keeps a `201` blocked-run shape.**
   - `ProposalCreateOps.scala:70-87` never calls `submit` when any resolved root has a `fetchError`. It persists a
     blocked run through `recordUnrunnable` and answers `201` with `blockedReason` "roots[i]: could not fetch from the
     source: <curated message>".
   - The base spec `openspec/specs/pipeline-proposal-apply/spec.md:103-120` pins this ("never an opaque 502 ... a
     blocked run").
   - So an inline REST root whose schema fetch is refused by a limit gives `201` blocked on `apply-proposal` and on the
     combined apply, never 422, and a busy refusal there is never 503.
   - The new ADDED requirement lists `POST /api/pipelines/apply-proposal` among the routes that SHALL answer 422/503 for
     a limit refusal. Its kept-shape sentence names only "the inline-root schema dry run of pipeline create and proposal
     apply". The dry run is a different step (`ProposalDryRunOps`), and the create-time fetch with its blocked run is not
     the dry run.
   - An implementer or test author can read the spec as requiring 422 for an over-limit inline root, which the code will
     never produce.
   - Required:
     - state in the spec's kept-shape sentence, the proposal's Non-goals and the design's kept-shape paragraph that an
       inline `rest_api`/`sql` root whose create-time schema fetch is refused keeps the `201` blocked run (curated
       message in `blockedReason`) on both apply routes;
     - state that 422/503 applies to these routes only when the run itself fails on a read, for example an existing
       `sourceId` root, or a later page or `maxRequests` refusal the one-page create fetch does not hit;
     - make D9's apply-proposal test (and the combined one from CR1) name that setup explicitly.

### Non-blocking notes

- **Two base specs read broadly enough to be partly overridden.** `schema-inference/spec.md:92` says "If the remote
  fetch fails, the API returns 502". `rest-api-connector/spec.md:100-102` gives refresh 502 on a failed fetch. The new
  ADDED requirement implicitly narrows both to upstream failures. Consider a one-line MODIFIED clarification in
  `schema-inference`, or leave it: the ADDED requirement is the more specific rule.
- **The kept-shape list could name all the paths that share `PipelineRootDryRun.rootSchema`.** It names "pipeline create
  and proposal apply", but the same function also serves:
  - `POST /api/pipelines/validate-proposal`;
  - `POST /api/proposals/validate`;
  - the patch-set pipeline-create resolver (`PatchSetPipelineResolvers.scala:149`).

  All three keep the same `fetchError` shape.
- **`logExecutionFailure` logs every non-step-config failure at ERROR with a stack.** That now includes a busy
  refusal, which is expected under load. Consider WARN for `SourceReadLimitException`, the same way step-config errors
  are logged. This is polish, not a correctness issue.
- **The busy route tests need a deterministic way to fill the slots.** The design does not say how the sample and
  real-run tests will fill the per-principal slots or the `LargeReadGate`. The HEL-1961 specs (`RowCapRunSpec`,
  `RowCapReadPathsSpec`) already hold permits. Reuse their seams rather than a timing race.
- **No gate defect to record.** No mtime-ordering evidence was used.
