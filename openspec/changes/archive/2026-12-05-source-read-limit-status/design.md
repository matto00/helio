## Context

Read-limit refusals are recognised in one place, `SourceReadLimits.isLimitError` (`domain/engine/SourceReadLimits.scala`),
and become a `SourceReadLimitException` in the engine (`EngineSourceLoadOps.scala:163`, `InProcessPipelineEngine.scala:132`,
`SqlConnectorDriver.scala:294`). How a route maps one differs:

| Route (service) | Today on a limit refusal |
| --- | --- |
| `GET /api/data-sources/:id/sample` (`SourceSampleService.sample`, `.recover`) | 502 |
| `GET /api/sources/:id/preview` (`SourcePreviewRoutes.scala:106` -> `SourceRefreshPreviewOps.previewSql/previewRest`) | 502 |
| `POST /api/sources/:id/refresh` (`SourcePreviewRoutes.scala:99` -> `SourceRefreshPreviewOps.refreshSql/refreshRest`) | 502 |
| `POST /api/sources/infer` REST connectorId / REST bare-url / SQL (`SourcePreviewRoutes.scala:49` -> `SourceInferTestOps`) | 502 |
| `POST /api/pipelines/analyze-proposal` (`PipelineRoutes.scala:48` -> `PipelineProposalAnalyze.scala:284,321,328`) | 502 |
| pipeline dry run, `GET /api/pipelines/:id/steps/:stepId/preview`, `POST /api/pipelines/:id/preview` (`PipelineRunSupport.executionFailureError`) | 422 |
| real run `POST /api/pipelines/:id/run` (`PipelineRunSubmitRoutes.scala:28`; `submit` is synchronous, `PipelineRunTerminalWrites.scala:129` `Left(executionFailureError(ex))`) | 422 |
| hook trigger (`HookRoutes.scala:33` -> `HookTriggerService.submitNewRun`) | 422 |
| `POST /api/pipelines/apply-proposal` when its run fails (`ProposalCreateOps.scala:90-94`, rolls back, `Left(err)`) | 422 |
| `POST /api/proposals/apply` when its run fails (`CombinedProposalRoutes.scala:51` -> `CombinedProposalService.scala:115` -> `ProposalCreateOps.scala:90`) | 422 |
| draft save with a run (`DraftSaveService.runAfter` `:174-189`, 200 body `run: {started: false, code, retryAfterSeconds?, reason}`) | `code: 422` |
| run `errorLog` (`PipelineRunTerminalWrites` `errMsg`) | curated text for limit exceptions |

Kept-shape exclusions (they do not fail on a read error, so there is no status to align): create
(`CreateSourceEnvelope` `fetchError`), config PATCH (same envelope), `POST /api/sources/test` (200 body `error`), and the
inline-root schema dry run of `POST /api/pipelines` / proposal apply (`PipelineRootDryRun` -> `SourceService.dryRunRestSchema`/
`dryRunSqlSchema` `fetchError`; `PipelineCreateDryRun.scala:67-71` answers 400 "could not read the source schema (<msg>)"
only when an Output's fieldMapping depends on that root, a validation error about the request, kept as is). The same
`PipelineRootDryRun.rootSchema` serves `POST /api/pipelines/validate-proposal`, `POST /api/proposals/validate` and the
patch-set pipeline-create resolver (`PatchSetPipelineResolvers.scala:149`), all keeping that `fetchError` shape. On
`POST /api/pipelines/apply-proposal` and `POST /api/proposals/apply`, an inline `rest_api`/`sql` root whose create-time
schema fetch is refused never reaches `submit`: `ProposalCreateOps.scala:70-87` persists a blocked run
(`recordUnrunnable`) and answers `201` with `blockedReason` "roots[i]: could not fetch from the source: <message>"
(base spec `pipeline-proposal-apply/spec.md:103-120`); that shape is kept. The 422/503 of these two routes applies only
when the run itself fails on a read (an existing-`sourceId` root, or a later-page / `maxRequests` refusal the one-page
create fetch does not hit). `POST /api/first-run/dashboard` and `/template` reach the same `apply` with CSV roots only,
so no HEL-1012 limit can reach them. The curated body-limit/`maxRequests` messages still flow into those
`fetchError`/`error`/`blockedReason` texts unchanged. The `/api/data-sources/:id/preview|refresh` routes
(`DataSourcePreviewRoutes`) answer 400 for REST/SQL sources and never read them.

The "generic error" on the saved step preview (`useStepPreviewFetch` -> `previewErrorMessage` shows the body
`message`) has two backend causes. A body over the limit is recovered to the bare `"Request failed"` in
`RestRequestIssuer` (the `toStrict(timeout, limit)` size failure, and `RestResponseReads.countWithinLimit` for the test).
The curated `maxRequests` message from `RestPagedFetch.scala:99` is not in `isLimitError`. In both cases the engine
raises a plain `IllegalArgumentException`, which `executionFailureError` collapses to "Pipeline execution failed".

## Goals / Non-Goals

**Goals:** one status per refusal class on every source-reading route (422 config/data, 503 + `Retry-After` busy);
curated body-limit and `maxRequests` messages reach every path; one red-first test per route.

**Non-Goals:** see proposal (SQL deadline, envelope routes, CSV limits, HEL-1943 files).

## Decisions

**D1. Status classes.** 422 for config/data limits: the request is well-formed but the source's stored config or the
data it returns cannot be read within the caller's limits, and it is fixable by the caller (raise a limit, narrow a
query). It is not 502: nothing upstream failed. Busy (owner ruling 2026-12-05, `busy-503`): `LargeReadGate.BusyMessage`
and `SourceReadLimits.PerPrincipalBusyMessage` answer 503 with `Retry-After`. The paging time budget stays 422 even when
slot waits consumed it: the message tells the caller to narrow or page less, and it is not separable from a slow
upstream at the refusal point.

**D2. Classification lives in `SourceReadLimits`.** Add `isBusyError(err)` (with or without a `Page n: ` prefix), and
`BusyRetryAfterSeconds = 10` (the bounded busy wait is 30 s, so the pool was full for 30 s; 10 s spaces a retry without
stranding the caller). `SourceReadLimitException` gains `val busy: Boolean = false`, set from the RAW connector error at
`EngineSourceLoadOps.scala:163` (`isBusyError(err)`). The other two construction sites are never busy and keep the
default, so `SqlConnectorDriver.scala` (a HEL-1943 file) is not edited.

**D3. One mapping helper, `services/SourceReadRefusal.scala`.**
- `fromConnectorError(err: String): Option[ServiceError]` – `isLimitError(err)`: busy -> `ServiceUnavailable(err,
  BusyRetryAfterSeconds)`, else `UnprocessableEntity(err)`; otherwise `None`.
- `connectorFailure(err: String): ServiceError` = `fromConnectorError(err).getOrElse(BadGateway(err))`, replacing the
  `BadGateway(err)` at every source-reading `Left(err)` site in the table (keeping `forSource` naming where it is
  applied today, classifying the raw `err` before naming).
- `fromThrowable(ex, message): Option[ServiceError]` – finds a `SourceReadLimitException` on `ex` or its cause chain
  and maps by its `busy` flag with `message`.
Non-source `BadGateway` sites (CSV/text/PDF URL fetch, Claude errors) are untouched.

**D4. `ServiceError.ServiceUnavailable(message, retryAfterSeconds)`.** `ServiceResponse.statusCodeFor` -> 503;
`completeError` adds `Retry-After` exactly like `TooManyRequests` (HEL-505 pattern). Body stays `ErrorResponse(message)`.

**D5. `executionFailureError`.** Order: step-config error (unchanged); a `StepExecutionException` whose cause chain
holds a `SourceReadLimitException` -> `fromThrowable` with `see.getMessage` (a secondary source of join/union/lookup;
422 today, 503 when busy); other `StepExecutionException` -> 422 unchanged; `SourceReadLimitException` -> `fromThrowable`;
else the generic 422. Sample `.recover`: `SourceReadLimitException` -> `fromThrowable`; the curated-IAE and generic 502
arms stay (upstream failures).

**D5a. Every consumer of a run's `ServiceError`.** Because `executionFailureError` also serves real runs, the change
reaches the real run route, the hook trigger, both proposal apply routes and draft save. The first four complete through the
shared `ServiceResponse` (`completeError`/`statusCodeFor`), so D4 gives them 503 + `Retry-After` and 422 with no
per-route code; one test (real run route) proves the shared mapping, and the hook and both apply routes each get
one route test pinning 422 (cheap, and it fails if one stops using the shared completion). `DraftSaveService.statusOf`
has a `case _ => 500` default: add a `ServiceUnavailable` arm in `runAfter` mapping to `DraftRunNotStarted(503,
Some(retryAfterSeconds), message)`, like its `TooManyRequests` arm at `:176` (the schema
`draft-save-response.schema.json:56-66` already allows `code` any integer and `retryAfterSeconds`; the web client
`draftSaveRequest.ts:48-49` shows both, no client change). `PipelineAutoRunDebounceFirer` re-arms only on
`TooManyRequests` (`:136`); a busy run failure stays a failed run (not re-armed), as a 422 run failure is today. The
executor greps every `ServiceError` match with a default arm (`statusOf`-style) and lists each in `files-modified.md`
as handled or as intentionally defaulting.

**D6. Body-limit message.** `SourceReadLimits.bodyTooLargeMessage(limit: Long)`, prefix `BodyTooLargePrefix = "The
response body is larger than the "` (added to `isLimitError`):
- limit < ceiling: `The response body is larger than the <limit>-byte limit; raise the source's maxResponseBytes (at
  most 16777216) or narrow the response`
- limit >= ceiling: `The response body is larger than the 16777216-byte limit, which is maxResponseBytes's ceiling;
  narrow the response`
`RestRequestIssuer` maps ONLY a size failure to it. In pekko-http-core 1.1.0, `HttpEntity.toStrict(timeout, maxBytes)`
fails with `EntityStreamException(ErrorInfo("Request too large", ...))` both for a declared Content-Length over the
limit (`scaladsl/model/HttpEntity.scala:97-101`) and for streamed bytes passing it (`impl/util/package.scala:149-151`),
so the size match is `EntityStreamException` with `info.summary == "Request too large"`, plus `EntityStreamSizeException`
defensively (the pattern `DraftPreviewRoutes.scala:133` / `CsvUploadDirectives.scala:52` already use), plus a new
`ResponseBodyTooLargeException` thrown by `RestResponseReads.countWithinLimit` (connection test) in place of its
`IllegalStateException`. Any other `EntityStreamException` (e.g. a truncated entity) and every other failure keep
`"Request failed"`; a unit spec pins that. Both the Content-Length and the chunked case are covered (the
`over-length`/`over-chunked` fixtures of `RestApiConnectorDriverErrorCapSpec`). A page error keeps its `Page n: ` prefix
(`RestPagedFetch`), so the engine names it per HEL-1961 D4d.

**D6a. Stored out-of-range `maxResponseBytes` on the non-engine routes.** The driver's `limitOf` ->
`SourceReadLimits.bodyLimit` (`RestApiConnectorDriver.scala:79,88,174`; `SourceReadLimits.scala:198-201`) returns
`Left("A stored maxResponseBytes of n is outside the allowed range: ...")` on preview, refresh, connectorId infer and
`analyze-proposal`. Add `StoredBodyLimitPrefix = "A stored maxResponseBytes of "` (used by `bodyLimit`, byte-identical
text) to `isLimitError`, so those routes answer 422 too (unit spec + a source-preview route spec). The engine path keeps
its `Source "x" has a stored maxResponseBytes of ...` `SourceReadLimitException` unchanged. A stored `rowCap` is only
range-checked on engine paths (sample, dry run, previews), which already raise `SourceReadLimitException`.

**D7. `maxRequests`.** Move the message builder into `SourceReadLimits` as `maxRequestsMessage(maxRequests, ceiling)`
with `MaxRequestsPrefix = "Pagination did not finish within maxRequests"`, byte-identical output, called from
`RestPagedFetch.scala:99`; add the prefix to `isLimitError`.

**D8. Clients and contracts.** No frontend or helio-mcp branch on 502/422 for these routes was found
(`sourceSamplesSlice`, `useStepPreviewFetch`, `outputsSlice` are status-agnostic); the executor re-greps both. No
`schemas/` file lists these statuses. CLAUDE.md's "Per-source read limits" and sample-route bullets are updated.

**D9. Tests (red first, one per route).** A route-level spec per route asserting status + exact message (+ `Retry-After`
for one busy case): `GET /api/data-sources/:id/sample`, `GET /api/sources/:id/preview` (incl. stored out-of-range
`maxResponseBytes`), `POST /api/sources/:id/refresh`, `POST /api/sources/infer` (REST and SQL; the SQL case uses a real over-buffer query
against the test Postgres, as `SqlSourceReadLimitEngineSpec.scala:42` does with `repeat(md5(...), 3276800)`, since
`inferSql` calls the `SqlConnectorDriver` object directly and no stub seam exists without editing a HEL-1943 file),
`POST /api/pipelines/analyze-proposal`, a pipeline dry run, `GET /api/pipelines/:id/steps/:stepId/preview` (primary and
secondary source; `maxRequests`; body limit), `POST /api/pipelines/:id/preview`, the real run route (config limit 422;
busy 503 with `Retry-After`; busy slots filled through the HEL-1961 seams `RowCapRunSpec`/`RowCapReadPathsSpec` already
use, never a timing race), the hook trigger route (422), `POST /api/pipelines/apply-proposal` and `POST /api/proposals/apply`
each with a proposal whose root is an existing `sourceId` REST source refused at run time (422 + curated message; an inline
root would take the kept `201` blocked shape instead), and draft save with a run (busy -> `run.code` 503 with
`retryAfterSeconds` 10). Unit specs: `isBusyError`, new `isLimitError` prefixes, `bodyTooLargeMessage`,
`SourceReadRefusal`. Oversized-body tests pinning `"Request failed"` (`RestApiConnectorDriverErrorCapSpec.scala:132,136`,
`RestApiConnectorDriverPaginationSpec.scala:222-225`) are updated, the change being the point. Each new assertion is
shown failable by a named mutation.

**D9a. Which refusal each route test uses (every test red before implementation).** A `SourceReadLimitException`
already answers 422 with its text on the engine routes, so those tests MUST use a refusal whose output this PR changes:
the body over `maxResponseBytes` (today "Request failed" / "Pipeline execution failed") or the `maxRequests` cap
(today "Pipeline execution failed"), or the busy 503. Per route: sample (body limit 422; `maxRequests` 422; busy 503), source preview
(body limit; stored out-of-range `maxResponseBytes`), refresh and REST infer (body limit), SQL infer (over-buffer query,
502 today), `analyze-proposal` (body limit), pipeline dry run and Output preview (`maxRequests`), step preview (body
limit on the primary; `maxRequests` on a join secondary; busy 503 on the primary), real run (body limit 422; busy 503 +
`Retry-After`), hook trigger and both apply routes (`maxRequests` with an existing-`sourceId` root), draft save (busy),
run `errorLog` (body limit and `maxRequests`). The `maxRequests` cases also cover the spec's dry-run/Output-preview/sample
clause (the sample answers 502 today for it). Any case deliberately green before the change (e.g. a stored `rowCap`
regression check) is labelled a guard in `mutations.txt` with the named mutation that turns it red. `logExecutionFailure` logs a `SourceReadLimitException` (or one on the cause chain)
at WARN without a stack, like a step-config error: a busy or limit refusal is expected, not a fault.

## Risks / Trade-offs

- A client retrying on 5xx no longer retries a config limit (now 422): intended.
- Prefix classification (the HEL-1961 mechanism) reclassifies a reworded message silently; a unit spec pins each one.
- `SourceReadLimitException.busy` defaults false: a future busy refusal raised elsewhere must set it.

## Planner Notes

- Self-approved: 422 for config/data limits; `Retry-After: 10`; body message wording; paging time budget as 422; WARN log.
- Owner-ruled: busy -> 503 + `Retry-After` (2026-12-05, `busy-503`). New files stay well under 400 lines.
- design.md exceeds the template's 150-line guidance (170) because the route table and D9a per-route refusal list are load-bearing for the gate.
