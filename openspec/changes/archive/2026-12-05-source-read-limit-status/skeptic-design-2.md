## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 6240a6653fe36b89fd2c6c1997906a909c322ebd (the change dir is untracked). Spawn-cwd guard: READY.
I formed my own view from the code first and only then read skeptic-design-1.md.

### What I verified (with evidence)

- **Pekko body-limit failure (D6): correct.** Build: `pekko-http 1.1.0`, Scala 2.13.15 (`backend/build.sbt:4,271`).
  I extracted the sources jar to `.concertino/scratch/HEL-1964/skeptic-design-2-pekko/`.
  - `HttpEntity.toStrict(timeout, maxBytes)` fails with `EntityStreamException(ErrorInfo("Request too large", ...))` when
    the Content-Length is over the limit (`scaladsl/model/HttpEntity.scala:97-101`).
  - The `ToStrict` stage fails the same way when streamed bytes pass the limit (`impl/util/package.scala:149-151`).
  - The client-side `max-content-length` is `infinite` (`reference.conf:401`, inside the `client.parsing` block), so no
    `EntityStreamSizeException` is raised first.
  - `RestRequestIssuer.scala:130` calls `toStrict(timeout, limit)`, and `:139-144` recovers every failure to
    "Request failed". D6 matches only `info.summary == "Request too large"`, keeps "Request failed" for any other
    `EntityStreamException`, and covers both the `over-length` and `over-chunked` fixtures. This is sound.
- **Every limit refusal the spec lists is classified.**
  - Already matched by `SourceReadLimits.isLimitError` (`SourceReadLimits.scala:83-88`): too many JSON values, too dense,
    the two busy messages, the paging budget, and the SQL batch/row/budget prefixes.
  - D6 adds the body limit, D6a adds the stored `maxResponseBytes`, and D7 adds `maxRequests`.
  - A stored `rowCap` and a stored `maxResponseBytes` on the engine paths already raise `SourceReadLimitException`
    (`InProcessPipelineEngine.scala:132`).
  - SQL non-engine routes return the SQL limit text as `Left(msg)` through `failureMessage`
    (`SqlConnectorDriver.scala:235-237`). D3's `connectorFailure` turns that into 422 without any edit to a HEL-1943
    file.
- **Non-engine route table (paths and call sites): correct.** I grepped every `BadGateway` and every source read call
  site under `services/` and `api/`.
  - The 502 sites are: `SourceRefreshPreviewOps:44,59,86,97` (`POST /api/sources/:id/refresh` and
    `GET /api/sources/:id/preview`, `SourcePreviewRoutes.scala:96-108`), `SourceInferTestOps:18,40,51`
    (`POST /api/sources/infer`), `PipelineProposalAnalyze:284,321,328` (`POST /api/pipelines/analyze-proposal`), and
    the sample (`SourceSampleService:148-159`).
  - The `DataSourceRefreshOps` and `DataSourceBinaryCreateOps`/`CsvTextCreateOps` `BadGateway` sites are CSV, text, PDF
    or image URL fetches. They are correctly left out.
- **Kept-shape exclusions: consistent across proposal, spec and design.**
  - `PipelineRootDryRun` and `SourceService.dryRunRestSchema` turn a read error into `fetchError`
    (`SourceService.scala:237`). Validate-proposal and patch-set apply share this path.
  - `PipelineCreateDryRun.scala:67-71` gives the 400 rewording. The connection test returns 200 with `error`.
- **HEL-1943 files are not edited.** D2 keeps the `SqlConnectorDriver.scala:294` construction at the default
  `busy = false`, and task 2.6 forbids edits to these files.
- **Clients (D8).** `helio-mcp/src/httpClient.ts` retries only 429. I found no frontend branch on 502/422 for the
  routes in the table. **But see CR1:** `draftSaveRequest.ts:48-49` renders a draft save's run `code` and
  `retryAfterSeconds`.
- **Prior REFUTE (skeptic-design-1).** I checked each change request against the artifacts, not only the wording.
  - CR1: D6 now names `EntityStreamException` / "Request too large", covers both cases, and adds a unit test that a
    non-size failure stays "Request failed". Addressed.
  - CR2: D6a adds `StoredBodyLimitPrefix` to `isLimitError`, with a unit spec and a source-preview route spec.
    Addressed.
  - CR3: paths are corrected to `/api/sources/...`, the analyze-proposal row is labelled, and the inline-root dry run
    is an explicit kept-shape exclusion in the proposal, spec and design. Addressed.

### Verdict: REFUTE

The earlier findings are fixed. The route table is still incomplete in a way that matters: `executionFailureError` is
shared by routes the design never lists. On one of them, the new busy class silently turns into 500.

### Change Requests

1. **Routes that report a real run's failure synchronously are missing, and one of them breaks C1.**
   - `PipelineRunTerminalWrites.scala:129` returns `Left(executionFailureError(ex))` for real runs as well as dry runs.
     `submit` is synchronous: `HookTriggerService.scala:79-84` documents "a failed run returns Left".
   - So the D5 change reaches four routes that the route table, the spec route list, D9 and task 1.4 do not name. The
     spec lists only "a pipeline dry run" and gives a run an `errorLog` but no status.
   - The four routes:
     - **(a)** `POST /api/pipelines/:id/run` without `dry` (`PipelineRunSubmitRoutes.scala:28`, through `ServiceResponse`).
       It answers 422 today. After the change it answers 422, or 503 when busy.
     - **(b)** The hook trigger route (`HookRoutes.scala:33`, `HookTriggerService.submitNewRun`).
     - **(c)** `POST /api/pipelines/apply-proposal`. A run failure rolls back and returns `Left(err)`
       (`ProposalCreateOps.scala:90-94`).
     - **(d)** Draft save with a run (`DraftSaveService.scala:174-189`). The failure is reported in the 200 body as
       `run: {started: false, code, retryAfterSeconds?, reason}`
       (`schemas/pipelines/draft-save-response.schema.json:56-66`).
   - **The draft-save case is a defect.** `statusOf` has no arm for the new `ServiceUnavailable`, so a busy refusal
     falls to `case _ => 500`, and `retryAfterSeconds` is `None`. Today a busy refusal shows `code: 422`. After this
     change it would show 500 with no retry hint.
   - That contradicts C1 ("busy ... 503 with Retry-After"). The web client shows both values
     (`frontend/src/features/pipelines/hooks/draftSaveRequest.ts:48-49`).
   - Required revisions:
     - Add these routes to the design table, with their path and today's and new status. In the spec, either list them
       among the source-reading routes or state them explicitly as following the same mapping.
     - Plan the `DraftSaveService` change: map `ServiceUnavailable` to `code: 503` with
       `retryAfterSeconds = BusyRetryAfterSeconds`, the same way the `TooManyRequests` arm at `:176` does.
     - Add red-first route tests, failable by mutation: at least the real run route (config limit 422 and busy 503
       with `Retry-After`) and the draft-save run outcome (busy gives `code` 503 and `retryAfterSeconds`).
     - For the hook and apply-proposal routes, either add one test each or state why the shared `ServiceResponse`
       mapping proven by (a) is enough. State it in the design, not only at execution time.

### Non-blocking notes

- **A second test pins "Request failed" for an oversized body.** `RestApiConnectorDriverPaginationSpec.scala:222-225`
  ("fail naming page 2 when its body exceeds the per-response limit", `Page 2: Request failed`) will turn red under D6.
  The general clause in D9 covers it, but task 1.5 names only `RestApiConnectorDriverErrorCapSpec`. Name both, so the
  change reads as intended rather than as a fixture being bent to pass.
- **The SQL infer route test has a workable path.** `SourceInferTestOps.inferSql` calls the `SqlConnectorDriver` object
  directly, so there is no stub seam without touching a HEL-1943 file. A real query against the test Postgres that
  passes the 32 MiB fetch buffer works instead: `SqlSourceReadLimitEngineSpec.scala:42` already uses
  `repeat(md5(...), 3276800)`. D9's "stub/driver seam" wording should name that approach so the executor does not go
  looking for a seam.
- **Keep the arm order in the sample `.recover`.** The new `SourceReadLimitException` arm should stay ahead of the
  exact-class `IllegalArgumentException` arm, as it is today.
- **Reasonable choices.** `Retry-After: 10` and classing the paging time budget as 422 are sound.
- **No gate defect to record.** No mtime-based evidence was relied on in this review.
