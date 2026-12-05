## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `75e935eeb6def2775e53155ffd969a79251cd035`. The review base was resolved live with
`resolve-review-base.sh` and is `3a2db43d132dbd5593a95ce5d3124287b18fdcb6` (origin/main, which contains HEL-1943
`c706c2527`). The diff is `git diff 3a2db43d1...HEAD`: 42 files, of which 15 are backend main, 10 are backend test,
1 is CLAUDE.md and the rest are change-dir artifacts. The spawn-cwd guard returned READY.

### What I verified (with evidence)

**AC1: one status per refusal class on every source-reading route, with unchanged curated text (C1).**
- `SourceReadRefusal.scala` (new, 39 lines) is the single mapping. `isLimitError` maps to 422 (`UnprocessableEntity`).
  `isBusyError` maps to 503 (`ServiceUnavailable`, `BusyRetryAfterSeconds = 10`). Anything else stays 502
  (`BadGateway`).
- These sites now use the mapping:
  - `SourceSampleService`: the limit arm still comes before the exact-class IAE arm.
  - `SourceRefreshPreviewOps`: SQL refresh and preview, REST refresh, and REST preview (named).
  - `SourceInferTestOps`: SQL, connectorId and bare-url infer.
  - `PipelineProposalAnalyze`: three sites.
  - `PipelineRunSupport.executionFailureError`: checks the cause chain, so a join secondary is covered. It serves the
    dry run, step and Output preview, real run, hook, both apply routes and draft save.
- `ServiceResponse` maps 503 and sets `Retry-After`. `DraftSaveService.runRefusal` adds the 503 arm and otherwise keeps
  the old `statusOf` mapping exactly.
- `EngineSourceLoadOps:163` sets `busy` from the raw error. The other two `SourceReadLimitException` constructors
  (`InProcessPipelineEngine:132` for a stored-limit range check, and the HEL-1943 file `SqlConnectorDriver:294` for SQL
  limits) can never be busy. I checked this with grep.
- Curated text:
  - `maxRequestsMessage` is byte-identical to the removed literal in `RestPagedFetch`.
  - `StoredBodyLimitPrefix` rebuilds the old `bodyLimit` text exactly.
  - The busy texts are untouched.
- The remaining `BadGateway(` sites in `backend/src/main` are Claude errors, content-URL fetches (text, PDF, image,
  CSV) and the sample's curated-IAE and generic arms. None of them is a HEL-1012 REST or SQL limit. That matches the
  design's exclusions.

**AC2: the saved step preview shows the curated message.**
- The body-limit `"Request failed"` is now `bodyTooLargeMessage(limit)`, but only for a size failure:
  `RestResponseReads.isBodyTooLarge` matches `EntityStreamException("Request too large")`, `EntityStreamSizeException`
  and the new `ResponseBodyTooLargeException`.
- `maxRequests` is now in `isLimitError`, so it no longer collapses to "Pipeline execution failed".
- The frontend `previewErrorMessage` → `extractErrorMessage` shows the body `message`
  (`frontend/src/features/pipelines/services/stepConfigError.ts:33`). No client change is needed.
- `SourceReadLimitRunStatusSpec` "a step preview" pins `service.previewStep` against a real local HTTP stub and the real
  engine for four cases: the primary body limit (422), the busy primary (503), the join-secondary `maxRequests` and the
  join-secondary body limit (full message).

**AC3: one test per route, red first or mutation-proven.**
- I ran these specs myself at HEAD: `SourceReadRefusalSpec`, `SourceReadLimitClassificationSpec`,
  `ServiceResponseUnavailableSpec`, `DraftSaveRunRefusalSpec`, `SourceReadLimitRunRouteSpec`,
  `SourceReadLimitSourceStatusSpec`, `SourceReadLimitRunStatusSpec`, `ProposalReadLimitStatusSpec`,
  `RestApiConnectorDriverErrorCapSpec` and `RestApiConnectorDriverPaginationSpec`.
  - Result: 10 suites, `Tests: succeeded 91, failed 0`, sbt exit 0.
  - Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1964/skeptic-final/run1.txt`.
- Coverage by route:
  - sample (422 body, 422 `maxRequests`, 503 busy)
  - source preview (REST body, stored out-of-range `maxResponseBytes`, busy, SQL over-buffer)
  - refresh (REST, SQL)
  - infer (connectorId, bare-url, busy, real SQL over-buffer)
  - `analyze-proposal` (bare-url, connectorId, SQL)
  - real run (422 body and `maxRequests`, with `errorLog`; 503)
  - dry run, step preview, Output preview
  - hook (422/503) and apply (422/503)
  - draft save (503/422/429)
  - the wire-level `POST /api/pipelines/:id/run` route (503 + `Retry-After: 10` + message; 422 with no `Retry-After`)
- Red first is real. Commit `106d651b6` holds only signature stubs: `SourceReadRefusal` returns `None`/`BadGateway`,
  among others. `red-run.txt` records 46 failures. `mutations.txt` names M01–M18. I did not re-apply mutations. For the
  sites with no named mutation (REST preview, connectorId infer, connectorId analyze, SQL infer), each has a dedicated
  assertion of `UnprocessableEntity` through the only path to that line, so reverting the line would turn it red.

**Upstream failures still 502.**
- `SourceReadRefusalSpec` "keep 502 for an upstream failure" covers this.
- `SourceServiceInferAndRefreshSpec` (`BadGateway("Request failed")`) still passes.
- The truncated-entity guard in `RestApiConnectorDriverErrorCapSpec` keeps `Request failed`. M10 is its failing
  mutation.

**Post-merge regression sweep (adjacent specs, my run).**
- 21 suites: `DraftSave{Seam,Run,Api}`, `RowCap{Seam,Run,ReadPaths,CreateAndSample}`, `SourceSample{Seam,Routes,Service}`,
  `DefaultRead{Driver,Leak,RunLimits}`, `LargeReadGate`, `ReadOnlySqlGuard{,Call}`, `SqlReadLimit{,Messages}`,
  `SourceReadLimits`, `SqlSourceReadLimitEngine` and `SourceServiceInferAndRefresh`.
  - Result: 431 passed, 0 failed.
  - Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1964/skeptic-final/run2.txt`.
- `RestApiConnectorSpec`: 20 passed (`run3.txt`).
- `RowCapRunSpec` passed. That is the spec the driver brief marks as never a flake.

**HEL-1943 intact.**
- `git merge-base --is-ancestor c706c2527 HEAD` succeeds.
- `git diff 3a2db43d1 HEAD` shows nothing for `ReadOnlySqlGuard`, `ReadOnlySqlLexer`, `SqlReadOnlyTxn`,
  `SqlConnectionProbe` or `SqlConnectorDriver`. The merge commit `088b6e4b1` brought those in unchanged from main.
- `ReadOnlySqlGuardCallSpec` (the HEL-1943 spec) and `ReadOnlySqlGuardSpec` pass.

**CLAUDE.md and spec deltas.**
- CLAUDE.md:
  - The "Per-source read limits" bullet states the 422 and 503 classes, `Retry-After: 10`, the body-limit wording and
    the kept envelope shapes.
  - The sample bullet says 502 is for upstream failures only.
  - Both match the code.
- `openspec validate source-read-limit-status --strict` reports the change as valid.
- Each MODIFIED requirement header matches its base exactly: `Engine-loaded head sample endpoint`, `REST remote error
  body is read with a byte bound`, and `A REST source may declare its own response body limit`. Each carries the base
  scenarios forward.
- No other base spec contradicts the change. The remaining `Request failed` mentions are generic HEL-311 wording or the
  create `fetchError` passthrough, and both still hold.

**File length.**
- No file was created or grown past ~400 lines. The largest touched file is `PipelineProposalAnalyze.scala` at 357
  lines, unchanged in length.
- The largest new test file is 151 lines.
- `npm run check:scala-quality` reports: clean (soft warnings only, none from this diff).

**Script-artifact hunt.**
- I read every main-source hunk of the full diff and the connector-spec diffs.
- The three cycle-1 artifacts are gone: the duplicated comment, the orphaned scaladoc and the inline FQN.
- I found nothing else unintended: no stray mutation, no doubled line, no changed message bytes.
- `DraftSaveService` moved `statusOf` into the companion `runRefusal` and kept the mapping behaviour.

**UI.** No `frontend/**` change, so there is no design-standard review. I ran no live UI check of my own. The
evaluator's cycle-1 live check (evaluation-1.md Phase 3) and my service and route tests against a real HTTP stub and the
real engine are the evidence for AC2.

### Verdict: CONFIRM

### Non-blocking notes
- CLAUDE.md says "where all of these were `502` or generic". The run-family routes already answered 422 for a
  `SourceReadLimitException`, so this is slightly loose wording, not a false statement about shipped behaviour.
- Only `POST /api/pipelines/:id/run` is pinned on the wire. The other routes are pinned at the `ServiceError` level and
  rely on the shared `ServiceResponse` completion, which `ServiceResponseUnavailableSpec` and the route spec prove. The
  executor recorded this as a deviation in `files-modified.md`.
- The per-account `PerPrincipalBusyMessage` → 503 is pinned only at the unit level (`SourceReadRefusalSpec`). The route
  tests drive the instance large-read busy message.
- `SourceReadRefusal.scala:264-267`: the `case` arrows in `fromThrowable` are misaligned. This is cosmetic.
