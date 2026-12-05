## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6240a6653fe36b89fd2c6c1997906a909c322ebd (change dir untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Sample answers 502 for a limit refusal.** Confirmed: `services/sources/SourceSampleService.scala:148-150`
  (`case e: SourceReadLimitException => Left(ServiceError.BadGateway(e.getMessage))`).
- **Run, dry run, step preview and Output preview answer 422.** Confirmed: `PipelineRunSupport.executionFailureError`
  (`PipelineRunSupport.scala:35-41`), called from `PipelineRunPreview.scala:214,305` and `PipelineRunTerminalWrites.scala:129`.
  A run's `errMsg` keeps the curated text (`PipelineRunTerminalWrites.scala:105-109`).
- **maxRequests collapses to "Pipeline execution failed".** Confirmed. `RestPagedFetch.scala:99` returns a plain `Left` with the
  "Pagination did not finish within maxRequests ..." text. `isLimitError` (`SourceReadLimits.scala:83-88`) does not match it,
  so `EngineSourceLoadOps.scala:163` raises a plain `IllegalArgumentException`, and `executionFailureError` maps that to the
  generic 422. A secondary source (join/union/lookup) already keeps the text, because `StepExecutionException.apply`
  (`PipelineEngineTypes.scala:43`) puts an IAE's message into `reason`. D5's cause-chain branch is consistent with that.
- **Body over limit becomes "Request failed".** Confirmed: `RestRequestIssuer.scala:139-144` (`.recover { case e => ... "Request failed" }`)
  and `issueTest` `:197-200`, with `RestResponseReads.countWithinLimit` throwing `IllegalStateException` (`RestResponseReads.scala:36-44`).
  **The exception class D6 names is wrong; see CR1.**
- **Route table, checked against every source-read call site** (grep for `inferSchema`, `inferSchemaEphemeral`, `inferSchemaPooled`,
  `fetchExtract`, `executePooled`, `loadRowsWithStats` under `services/` and `api/`, and every `BadGateway` site). Sample,
  `SourceRefreshPreviewOps` (refresh/preview, REST and SQL), `SourceInferTestOps` (REST connectorId, REST ephemeral, SQL) and
  `PipelineProposalAnalyze:284,321,328` are the 502 sites. Create (`CreateSourceEnvelope`), `SourceService.dryRunSqlSchema`/
  `dryRunRestSchema` (fetchError envelope), backfill (logged, no status) and the CSV/text/PDF URL fetches are correctly left out
  of the 502 list. **Paths and labels in the table are wrong; see CR3.**
- **Clients.** `frontend/src` and `helio-mcp/src`: no branch on 502/422/503 for these routes. The only 502 branch
  (`features/onboarding/state/firstRunErrors.ts:34`) is the first-run CSV/URL path, which this change does not touch.
  helio-mcp retries only 429 (`helio-mcp/src/httpClient.ts:279`). No client matches "Request failed" or "Pagination did not finish"
  outside tests. D8 holds.
- **HEL-1943 files.** The plan does not edit `ReadOnlySqlGuard`, `ReadOnlySqlLexer`, `SqlReadOnlyTxn`, `SqlConnectionProbe` or
  `SqlConnectorDriver`. D2 keeps the `SqlConnectorDriver.scala:294` construction at the default `busy = false`, and SQL refusals
  are already classified by the existing `SqlPostgresFetchPrefix`/`SqlMysqlFetchPrefix`/`SqlBudgetPrefix`. `SourceInferTestOps`
  and `PipelineProposalAnalyze` only call the driver, so neither needs an edit to a guarded file.
- **Owner ruling C1** (busy is 503 with `Retry-After`, everything else is 422). D1, D2, D3, D4 and D5 implement it consistently.
  `isBusyError` is evaluated on the raw error before `forSource` naming, and it handles the `Page n: ` prefix.

### Verdict: REFUTE

### Change Requests

1. **D6 names the wrong Pekko exception, and the size failure would stay "Request failed".**
   - In pekko-http-core 1.1.0, `HttpEntity.toStrict(timeout, maxBytes)` fails with
     `EntityStreamException(ErrorInfo("Request too large", ...))` in both cases:
     - when the declared Content-Length is over the limit (`scaladsl/model/HttpEntity.scala:97-101`);
     - when streamed bytes pass the limit, through the `ToStrict` stage (`impl/util/package.scala:149-151`).
   - It does not raise `EntityStreamSizeException`. That class comes from `withSizeLimit`/`max-content-length`, and
     `ContentSourceSupport.scala:52-58` records that the client side's `max-content-length` is `infinite`.
   - The source jar was extracted to `.concertino/scratch/HEL-1964/skeptic-pekko-src/`.
   - The codebase already catches both classes elsewhere (`DraftPreviewRoutes.scala:133`, `CsvUploadDirectives.scala:52`).
   - Revise D6 and task 2.2 so the mapping matches `EntityStreamException` whose `info.summary == "Request too large"`
     (optionally also `EntityStreamSizeException`, defensively), plus the new `ResponseBodyTooLargeException`.
   - Another `EntityStreamException` (for example a truncated entity) must keep "Request failed". Pin that in a unit test.
   - The design must also cover both the Content-Length and the chunked case, as `RestApiConnectorDriverErrorCapSpec`'s
     `over-length`/`over-chunked` fixtures already do.

2. **A stored out-of-range `maxResponseBytes` would still answer 502 on the non-engine routes, which contradicts the spec.**
   - The spec delta says that a stored `rowCap` or `maxResponseBytes` outside the allowed range SHALL answer 422 on every
     source-reading route.
   - On source preview, schema refresh, REST infer (connectorId) and `analyze-proposal`, the driver's
     `limitOf` -> `SourceReadLimits.bodyLimit` (`RestApiConnectorDriver.scala:79,88,174`; `SourceReadLimits.scala:198-201`)
     returns `Left("A stored maxResponseBytes of n is outside the allowed range: ...")`.
   - `isLimitError` does not match that string, so D3's `connectorFailure` would leave it `BadGateway`. Only the engine path
     pre-checks it (`InProcessPipelineEngine.scala:132` -> `SourceReadLimitException`).
   - Either add a fixed prefix for that message to `isLimitError` (with a unit spec and one route spec, for example source
     preview), or narrow the spec text to what is actually changed. As written, the spec and design disagree.

3. **Correct the route table, and settle the inline-root dry-run scope.**
   - **(a) Wrong paths.** The table lists `GET /api/data-sources/:id/preview` and `POST /api/data-sources/:id/refresh` for
     `SourceRefreshPreviewOps`. Those paths are `DataSourcePreviewRoutes` -> `DataSourceService` (CSV/dataset/text/PDF/image),
     which answer **400** for a REST or SQL source (`DataSourcePreviewOps.scala:24`, `DataSourceRefreshOps.scala:47-48`).
     The routes that read REST/SQL are `GET /api/sources/:id/preview` and `POST /api/sources/:id/refresh`
     (`SourcePreviewRoutes.scala:99-110`). A route spec written from the table as it stands would hit the wrong route.
   - **(b) Mislabelled dry-run row.** The row "inline-root / proposal schema dry run (`PipelineProposalAnalyze:284,321,328`)"
     is `POST /api/pipelines/analyze-proposal` (`PipelineRoutes.scala:48-51`).
   - **(c) Unresolved inline-root dry run.** The create/propose inline-root schema dry run (`PipelineRootDryRun.rootSchema` ->
     `SourceService.dryRunRestSchema`/`dryRunSqlSchema`) never fails on a read error: it returns a `fetchError` envelope.
     `PipelineCreateDryRun.scala:67-71` then answers **400** "could not read the source schema (<limit message>)" when an
     Output's fieldMapping depends on that root.
   - The spec delta lists "the schema dry run of an inline or proposed root" among the routes that SHALL answer 422. That
     reads two ways: does `analyze-proposal` alone count, or the `POST /api/pipelines` dry run too?
   - Name each route by its real path. Then either list the create/propose inline-root dry run (fetchError envelope and the
     400 fieldMapping rewording) explicitly as a kept-shape exclusion in the spec and proposal, or plan its change.
     Update D9 and task 1.4 to match.

### Non-blocking notes

- Task 1.5 names only `RestApiConnectorDriverErrorCapSpec`. The red run will show whether any other spec pins
  "Request failed" for an oversized body. The other "Request failed" assertions I found (`RestApiConnectorDriverSpec:121`,
  `DefaultReadLeakSpec:58`, `SourceServiceInferAndRefreshSpec:49-51`, `SourceServiceSpec:164-172`) are unreachable-host or
  stubbed cases and should not change.
- `SourceSampleServiceSpec` pins 502 only for upstream and unexpected failures (`:122-131`, `:195-209`). Those stay 502 under
  the design. Good.
- `SourceReadLimitException` extends `IllegalArgumentException`. Keep its new `.recover` arm in the sample service ahead of the
  `e.getClass == classOf[IllegalArgumentException]` arm. The exact-class check already prevents a mis-match, but the order
  makes the intent obvious.
- `Retry-After: 10` and the paging time budget as 422 are reasonable self-approved choices.
