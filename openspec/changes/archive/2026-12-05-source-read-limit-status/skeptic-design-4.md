## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at `6240a6653fe36b89fd2c6c1997906a909c322ebd` (worktree HEAD; the change dir is untracked, no code diff yet).
Spawn guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/source-read-limit-status/HEL-1964`.
I formed my view from the code first, then checked the round-3 revisions.

### What I verified (with evidence)

**Route coverage, including the shared helpers**
- `BadGateway` grep over `services/`: every source-reading site is in the design table and D3:
  - `SourceInferTestOps:18,40,51`
  - `SourceRefreshPreviewOps:44,59,86,97`
  - `PipelineProposalAnalyze:284,321,328` (its `Left`s pass straight through `analyzeProposal`)
  - `SourceSampleService:150,153,159`
- The remaining `BadGateway` sites are out of scope:
  - `DataSourceBinaryCreateOps:35,126`, `DataSourceCsvTextCreateOps:99,176` and `DataSourceRefreshOps:173,213,256` are PDF/image/text/CSV URL fetches.
  - The rest are Claude errors.
- `executionFailureError` (`PipelineRunSupport:35`) has three callers:
  - `PipelineRunPreview:214` (`previewAtNode`, which `previewOutputs` reuses and whose `Left` it passes through)
  - `PipelineRunPreview:305` (`previewStep`)
  - `PipelineRunTerminalWrites:129` (dry and real runs)
- `.submit(` callers:
  - `PipelineRunSubmitRoutes:28` (run and `?dry=true`)
  - `HookTriggerService:74` (via `HookRoutes:33`)
  - `ProposalCreateOps:90`, reached from `PipelineProposalRoutes:50` and from `CombinedProposalRoutes:51` -> `CombinedProposalService:115`
  - `DraftSaveService:174`
  - the scheduler and the auto-run firer, which are not HTTP routes
- Every HTTP caller above completes through `ServiceResponse.run`. All are in the table, the spec route list, D5a, D9 and task 1.4.
- Other places that read a source and might set a status:
  - `PipelineRunBackfill`: its failures are recovered and logged. It has no route status.
  - `PipelineRootDryRun` -> `dryRunRestSchema`/`dryRunSqlSchema`: `fetchError`, kept shape.
  - The draft preview never reads a source.
  - Ask/insight read Outputs only. My grep's hits in `AskReads`/`OutputHistoryService` were `payloadRows`, a false positive.

**`ServiceError` consumers with a default arm**
- `ServiceResponse.statusCodeFor` has no default arm, so the compiler forces a 503 arm.
- `completeError`'s `case _` would drop `Retry-After`; D4 adds the arm.
- `DraftSaveService.statusOf` (`case _ => 500`): D5a adds a `ServiceUnavailable` arm in `runAfter`.
- `PatchSetApplyResolvers.prefixedWithEdit` (`case other => other`) and the patch-set panel resolver are only reached by the kept-shape root dry run.
- `PipelineAutoRunDebounceFirer:136` re-arms only on `TooManyRequests`, which is deliberate per D5a.
- No other match exists.

**Kept-shape exclusions match the code and are stated consistently**
- The blocked inline root at `ProposalCreateOps:70-87` (`recordUnrunnable`, `201`, `blockedReason`) now appears in the proposal Non-goals, the spec kept-shape sentence and the design paragraph, with 422/503 scoped to a failing run.
- `PipelineRootDryRun` serves `fetchError` to validate/apply and to the patch-set resolver. Create and config PATCH use `CreateSourceEnvelope`. The connection test returns a 200 `error`.
- The design says `/api/data-sources/:id/preview|refresh` answer 400 for REST/SQL. I confirmed this for refresh at `DataSourceRefreshOps:47-48`. For preview I did not open the code; I relied on its 400 message quoted in `SourceRefreshPreviewOps`.

**The body-over-limit mapping**
- I compared the scratch copies with the jar `pekko-http-core_2.13-1.1.0-sources.jar` (`unzip -p | diff -q`: same).
- `HttpEntity.scala:97-101` (declared Content-Length) raises `EntityStreamException(ErrorInfo("Request too large", ...))`. So does `impl/util/package.scala:149-151` (streamed bytes).
- `EntityStreamException(override val info: ErrorInfo)` and `ErrorInfo.summary` exist (`ErrorInfo.scala`), so the `info.summary == "Request too large"` match compiles and matches.
- The client `parsing.max-content-length = infinite` (jar `reference.conf`, client section). Helio's `.conf` files have no override, so `EntityStreamSizeException` is only a defensive arm.
- The only REST `toStrict` is `RestRequestIssuer:130`, inside the `.recover` at `:139`. The connection test's `countWithinLimit` (`RestResponseReads:34-45`, two `IllegalStateException` branches) is recovered at `RestRequestIssuer:197-202`.
- The `over-length`/`over-chunked` fixtures exist (`RestApiConnectorDriverErrorCapSpec:132-138`).
- No other spec pins `"Request failed"` for an oversized body. The hits in `RestApiConnectorDriverSpec`, `DefaultReadLeakSpec`, `SourceServiceSpec`, `SourceServiceInferAndRefreshSpec` and `AuditMutationInstrumentationRefreshSpec` are unreachable hosts or stubbed `Left`s.

**Every promised refusal is classified**
- `isLimitError` (`SourceReadLimits:83-88`) already covers the too-many-values, busy, too-dense, paging-budget and three SQL messages.
- The design adds three prefixes:
  - the body limit (D6)
  - the stored `maxResponseBytes`, whose only producer is `bodyLimit:197-201` (D6a)
  - `maxRequests`, whose only producer is `RestPagedFetch:99` (D7). It has no `Page n:` prefix and is matched by prefix.
- Busy refusals are `Left`s: `LargeReadGate:29`, `ReadReservations:41,46` and `RestRequestIssuer:179`. `isBusyError` strips the page prefix.
- SQL limits reach `Left` verbatim through `failureMessage` (`SqlConnectorDriver:235-237`). The engine SQL path raises `SourceReadLimitException` at `:294`. SQL has no busy refusal, so the default `busy = false` is correct.

**HEL-1943 files**
- No planned edit touches `ReadOnlySqlGuard`, `ReadOnlySqlLexer`, `SqlReadOnlyTxn`, `SqlConnectionProbe` or `SqlConnectorDriver`. Task 2.6 forbids it.
- The defaulted constructor parameter keeps `SqlConnectorDriver:294` compiling.
- SQL infer uses a real over-buffer query, following `SqlSourceReadLimitEngineSpec:42`. `execute` sets `maxResultBuffer` through `connectionProperties:90-99`.
- `git diff HEAD -- domain/connectors/` is empty.

**Clients**
- `previewErrorMessage` (`stepConfigError.ts:33`) does not look at the status.
- The only frontend `case 503` is `landing/betaRequest.ts`.
- `helio-mcp` 5xx handling is limited to `oauth/patCheck.ts`, which is unrelated.

**File length**: every file the design touches is at or under 357 lines (`wc -l`).

**Round-3 revisions are actually addressed**
- CR1: the combined apply route is in the table, the spec, D9 and task 1.4, and first-run's CSV-only roots are stated.
- CR2: the `201` blocked shape is stated in all three artifacts, and D9 names an existing-`sourceId` root.
- The round-3 non-blocking notes were absorbed: patch-set/validate paths named, WARN logging, busy fills through the HEL-1961 seams. That seam exists: a scripted `PrincipalSlots` override in `DefaultReadRunLimitsSpec:25-34`.

### Verdict: REFUTE

The mechanism and the route coverage hold up. One gap remains, in the test plan, and it is squarely in this gate's brief (red-first, mutation-failable tests per route). It costs only text to fix.

### Change Requests

1. **Name the refusal each route test uses, so that every route test is red before implementation. Label any test that cannot be red as a guard.**
   - Several listed routes already answer 422 with the curated text today, for any refusal raised as a `SourceReadLimitException`:
     - the pipeline dry run
     - `POST /api/pipelines/:id/preview`
     - `POST /api/pipelines/:id/run` "config limit 422"
     - the hook trigger
     - both apply routes
     - the step preview's "primary limit" and "secondary-source limit" cases
   - The reason is `PipelineRunSupport.executionFailureError:39` and the `StepExecutionException` arm at `:38`, whose message carries the curated `reason`.
   - D9 and task 1.4 leave the refusal unspecified for all of these. An executor who picks a stored out-of-range `rowCap` (the easiest deterministic setup) gets a test that passes before any implementation code exists. It is not red (driver brief C12), and it proves nothing this change does.
   - Required in D9 and task 1.4:
     - For each 422 route test, name a refusal whose observable output changes in this PR. Examples are a body over `maxResponseBytes`, or the `maxRequests` cap (both "Pipeline execution failed" today), or the busy 503. Any of them makes the test red today and turns it red again when an `isLimitError` prefix is dropped.
     - This also gives the spec requirement "the `maxRequests` refusal reaches ... a dry run, an Output preview and the sample" a test. Today D9 tests `maxRequests` only on step preview and in `errorLog`.
     - Any case kept deliberately green (for example step-preview primary/secondary with a stored `rowCap`) is labelled a guard in `mutations.txt`, with the named mutation that turns it red.

### Non-blocking notes

- The spec's kept-shape sentence names pipeline create, proposal validate and proposal apply, but not the patch-set pipeline-create resolver (`PatchSetPipelineResolvers.scala:149`), which the design names. Add it for parity if the spec is touched for CR1.
- `BusyRetryAfterSeconds = 10` and the WARN log for `SourceReadLimitException` are self-approved in Planner Notes. Both are reasonable.
- No mtime-ordering evidence was used, so there is no gate defect to record.
