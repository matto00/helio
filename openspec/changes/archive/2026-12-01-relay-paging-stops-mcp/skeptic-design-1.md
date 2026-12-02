## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 64d6a74ef3ef37323a71040616d4f52e7aa7608a (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Schema shapes match Decision 1.** `schemas/pipelines/pipeline-run-record.schema.json`:
  `RunTruncationRecord` properties `truncated, primaryAvailableRowCount, reads, notice, pagingStops`, required
  `truncated, reads`, additionalProperties false; `PagingStopResponse` properties `dataSourceName, reason, rowsRead,
  message, requestedPageSize, returnedPageSize, path`, required the first four, `reason` enum
  `page_size_clamped|next_path_missing`; `TruncatedReadResponse` identical to helio-mcp `TruncatedRead`
  (`helioApi.ts:137-144`). `schemas/sources/data-source.schema.json:204-218`: `RestSourceResponse.pagingWarning` ->
  `PagingWarningResponse {reason (same enum), message, observedAt}`, all required. Decision 1's types are exact.
- **Backend matches.** `PipelineProtocol.scala:256-279` (`RunTruncationRecord.pagingStops: Option[Vector[...]]`,
  `PagingStopResponse` 7 fields, Option-tail omitted on the wire); `DataSourceProtocol.scala:88,99,465`
  (`pagingWarning: Option[PagingWarningResponse]`, REST only). `RunResultResponse` (`PipelineProtocol.scala:299+`)
  has no `pagingStops` — Decision 2's premise holds.
- **Run-history read is sound.** `PipelineRunHistoryRoutes.scala` returns `runService.history` = bare
  `Vector[PipelineRunRecord]` (JSON array), sorted `startedAt desc, id desc`
  (`PipelineRunRepository.scala:591-595`), no limit beyond retention. helio-mcp already has
  `getPipelineRunHistory` (`helioApi.ts:406`) for exactly this route.
- **Race claim verified.** `PipelineRunExecutor.scala:361-383`: the response is built inside `followUp.map`, after
  `onRunSuccess`/`onDryRunSuccess` (which write `pagingStops` via `truncatedReadsToJson`) complete; dry runs persist
  a record with the same `runId`. So the record exists when the synchronous POST returns.
- **Existing tests degrade as Decision 2/5 claim.** `runPipelineTruncation.test.ts:40` mocks `get` to always return
  the summary object (non-array -> absent); `runPipelineStepCounts.test.ts:26-28` returns summary for any non-`/steps`
  path (non-array -> absent). No `toHaveBeenCalledTimes` on `get`. `httpClient.longRequestTimeout.test.ts` checks only
  the first timer. `run_pipeline` (`tools/write.ts:653`) is the only caller of `runPipeline`.
- **Context mapping claim verified.** `context.ts:757-769` maps sources to `{id,name,type,tag,inferredSchema|count}`
  and drops `pagingWarning`; `list_data_sources` (`tools/read.ts:101-117`) is a verbatim `guarded` pass-through of
  `{items:[...]}`. Cited `write.ts:320-321` sentence is accurate.
- **Fixtures exist** (all five in `shared-test-fixtures/paging/`), shapes match the schemas, placeholders as stated.
- **Spec delta** keeps the existing requirement text and its "Agent creates a paged source" scenario
  (`openspec/specs/rest-source-pagination/spec.md`), only extends it. No backend/schema/migration work; scope matches
  the three ACs; no "credential" wording planned.

### Verdict: REFUTE

One ambiguity that would let a gate pass on non-evidence, or push the executor out of scope.

### Change Requests

1. **Specify the fixture-vs-type check precisely (design.md Decision 1 last sentence; tasks.md 4.5).** "A
   compile-time type check against the fixtures (assigning the parsed fixture to the type)" reads two ways, both bad:
   - If the fixture is read with `fs` + `JSON.parse` (the shape Decision 5 describes), the value is `any`, so the
     assignment always compiles. It proves nothing and could never go red.
   - If the fixture is imported as typed JSON (`resolveJsonModule`), the whole source-list fixture does **not** fit
     `DataSourceResponse`, for a reason that predates this ticket: the wire `inferredSchema` is an **array**
     (`DataSourceProtocol.scala:97`, schema `RestSourceResponse.inferredSchema` type array, fixture
     `"inferredSchema": []`), but helio-mcp types it as `InferredSchemaResponse {fields}` (`types.ts:117-121`) and
     `context.ts:758` reads `s.inferredSchema?.fields`. Widened `reason: string` would also fail the enum union. An
     executor would then be tempted to "fix" `inferredSchema`, which changes `get_workspace_context` output and the
     goldens, outside this ticket.

   Revise Decision 1 and 4.5 to name a check that can fail: e.g. a runtime test that, for every
   `truncation`, `truncation.pagingStops[]` and `pagingWarning` object in the fixtures, asserts its keys are a subset
   of the schema `$defs` `properties` and include every `required` key, plus the planned interface key-set =
   schema key-set test. Restrict it to those sub-objects, not whole records. Also record the `inferredSchema`
   mismatch in design.md as a known pre-existing defect that is out of scope (a follow-up suggestion for the PR), so
   the executor leaves it alone.

### Non-blocking notes

- Decision 2's helper should call the existing `getPipelineRunHistory` (`helioApi.ts:406`) rather than a new raw
  `http.get`. Same path, already typed.
- Task 3.3 should also extend the `WorkspaceContext.dataSources` entry type (`context.ts:447`) with
  `pagingWarning?: PagingWarning`, not only the mapping.
- Decision 2 says "after the existing summary re-read". Any order works with the existing mocks, but placing the read
  after `stepCountFields` keeps the existing call order unchanged for sequence-based mocks.
- Suggested follow-up (do not file): the `inferredSchema` wire/type mismatch above appears to mean
  `get_workspace_context` currently reports `inferredSchema: []` / `inferredSchemaFieldCount: 0` for every source.
  Probe it before filing.
