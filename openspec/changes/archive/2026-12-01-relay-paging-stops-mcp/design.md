## Context

- Backend (HEL-1901, c735dff76): `RunTruncationRecord.pagingStops: Option[Vector[PagingStopResponse]]`
  (`PipelineProtocol.scala`), served on `GET /api/pipelines/:id/run-history` records under `truncation`;
  `RestApiSourceResponse.pagingWarning: Option[PagingWarningResponse]` (`DataSourceProtocol.scala:99`), served on
  `GET /api/data-sources`. The live run result (`RunResultResponse`) deliberately does NOT carry `pagingStops`
  (spec: "The live run result response is unchanged").
- helio-mcp today: `PipelineRunRecordResponse` (`types.ts:595`) has no `truncation` at all; `DataSourceResponse`
  (`types.ts:108`) has no `pagingWarning`. `HelioApi.runPipeline` (`helioApi.ts:901`) maps `RunResultResponse` +
  a summary re-read into `RunOutcome`. `list_data_sources` (`tools/read.ts:101`) returns the HTTP body verbatim via
  `guarded`, so `pagingWarning` already reaches the agent there, untyped and undescribed. `get_workspace_context`
  (`context.ts:757`) maps each source to `{id,name,type,tag,inferredSchema|inferredSchemaFieldCount}`, dropping it.
- Absent-vs-`[]` (schema `RunTruncationRecord.pagingStops` description): `[]` = recorded, none (incl. blocked or
  failed runs); absent = not recorded (pre-HEL-1901 row or unreadable value) and "is never rendered as none".
- Shared fixtures `shared-test-fixtures/paging/*.json` are written by the backend's real writer in `PagingSeamSpec`,
  with `{{RUN_1}}`/`{{PIPELINE_1}}`/`{{SOURCE_1}}` id placeholders.

## Goals / Non-Goals

**Goals:** type both wire shapes exactly as the schemas define them; relay `pagingStops` on `run_pipeline` and
`pagingWarning` on `list_data_sources` + `get_workspace_context`; describe both in tool descriptions; prove each relay
with a fixture-driven test that goes red when that relay is removed.

**Non-Goals:** backend/schema/frontend change; a run-history tool; per-pipeline `pagingStops` in workspace context;
touching `createRestDataSource`/`createSqlDataSource` (HEL-547's region) or the completion-link code (HEL-1925).

## Decisions

1. **Types mirror the schemas, not the ticket.** Add to `types.ts`: `PagingStopReason = "page_size_clamped" |
   "next_path_missing"`; `PagingStop {dataSourceName; reason; rowsRead; message; requestedPageSize?;
   returnedPageSize?; path?}`; `RunTruncationRecord {truncated; primaryAvailableRowCount?; reads:
   RunTruncationRead[]; notice?; pagingStops?: PagingStop[]}`; `PipelineRunRecordResponse.truncation?:
   RunTruncationRecord`; `PagingWarning {reason: PagingStopReason; message; observedAt}`;
   `DataSourceResponse.pagingWarning?: PagingWarning`. `RunTruncationRead` is a structural copy in `types.ts` of the
   schema's `TruncatedReadResponse` (`dataSourceName; rowsRead; availableRowCount?; pagesFetched?`): `types.ts` must
   not import from `helioApi.ts` (which imports `types.ts`), and the existing `TruncatedRead`/`RunOutcome` stay where
   they are, in `helioApi.ts` (`:138`, `:146`); no type moves between files. `RunOutcome` (in `helioApi.ts`, a second
   small `helioApi.ts` edit near line 146, far from HEL-547's ~751 region; the PR discloses both) gains
   `pagingStops?: PagingStop[]`, imported from `types.ts`. `WorkspaceContext.dataSources` entries (`context.ts:447`) gain
   `pagingWarning?: PagingWarning`. Conformance is checked at RUNTIME, never by assigning `JSON.parse` output (that is
   `any` and can never go red): (a) for every `truncation`, `truncation.pagingStops[]` and `pagingWarning` object in
   the five fixtures, its keys are a subset of the matching schema `$defs` (`RunTruncationRecord`,
   `PagingStopResponse`, `PagingWarningResponse`) `properties` and include every `required` key; (b) a key list
   declared in the test as `satisfies Record<keyof PagingStop, true>` (and likewise for `RunTruncationRecord`,
   `PagingWarning`) equals the schema `properties` key set, so adding/removing an interface key without the schema
   fails. Only those sub-objects are checked, never whole records (see Known pre-existing defect).
2. **`run_pipeline` reads the persisted record by `runId`.** After `stepCountFields` (so the existing request order
   is unchanged for sequence-based mocks), when `result.runId` is set, call the existing `getPipelineRunHistory`
   (`helioApi.ts:406`, no new raw `http.get`), find the record whose `id === runId`, and if `truncation.pagingStops` is an array,
   set `pagingStops` to it verbatim. Every other case (no runId, not an array response, no match, no `truncation`,
   no `pagingStops`, a thrown error) omits the key — the absent state, matching the schema's "never rendered as
   none". The read is wrapped in its own try/catch that deliberately swallows EVERY error, `HelioAuthError` and
   `HelioRateLimitError` included: the run has already completed, so a history failure must never fail or alter the
   run outcome (do not "fix" this into a rethrow). Implemented as a small private helper beside `stepCountFields`, so the edit to
   `helioApi.ts` stays inside `runPipeline` (far from HEL-547's create-source region).
   *Alternative rejected:* telling the agent to call `list_data_sources` afterward — it shows the source's CURRENT
   state, not this run's, and is a second tool call the agent must remember. *Rejected:* a backend change to add
   `pagingStops` to `RunResultResponse` — out of scope and contradicts HEL-1901's spec.
3. **Sources: relay verbatim, only when present.** `list_data_sources` stays a verbatim pass-through (typed only).
   `context.ts`'s source mapping adds `...(s.pagingWarning ? { pagingWarning: s.pagingWarning } : {})` in both full
   and concise modes (it is small, and is exactly the "this source returned fewer rows" signal concise mode should
   not hide). Absent stays absent, so the committed `__golden__` workspace-context files (no warning) do not change.
4. **Descriptions.** `run_pipeline`: `pagingStops` lists sources whose paged read stopped after page 1 without an
   error (server clamped the page size, or the next-page path was missing) — each `message` says what to change; `[]`
   = none stopped early; absent = not known, never "none". `list_data_sources` / `get_workspace_context`: a REST
   source's `pagingWarning` means its last paged read stopped early and its rows are incomplete. The
   `create_rest_data_source` sentence at `write.ts:320-321` gains one clause pointing to these. No description uses
   the word "credential".
5. **Tests read the shared fixtures**, substituting placeholders with test ids in memory. The "not recorded" case
   (no `pagingStops` key) is derived in-test by deleting the key from the parsed clean fixture — the current writer
   cannot produce a pre-HEL-1901 row, so no fixture can be generated for it; this is a documented in-memory
   transform, not a hand-written fixture. The fixtures are single records, so the run-history fake returns
   `[record]`; one case puts another run id's record ahead of the matching one, proving lookup by `id`, not `[0]`. The HTTP fake is method+path keyed (not `get` returning one value), so an
   existing test's single-value `get` mock returning a summary for run-history degrades to "absent", which Decision 2
   handles.

## Known pre-existing defect (out of scope)

The wire `inferredSchema` on a data source is an ARRAY (`DataSourceProtocol.scala:97`, schema
`RestSourceResponse.inferredSchema`, fixture `"inferredSchema": []`), but helio-mcp types it as
`InferredSchemaResponse {fields}` (`types.ts:117-121`) and `context.ts:758` reads `s.inferredSchema?.fields`.
This predates HEL-1932. Do NOT change `inferredSchema` typing or mapping here (it would change
`get_workspace_context` output and the goldens); the executor leaves it alone and the PR lists it as a suggested
follow-up to probe.

## Risks / Trade-offs

- **Cost of the run-history read (decision: accept, option b).** `GET /run-history` takes no limit parameter:
  `PipelineRunQueries.history` loads every retained run of the pipeline (`listByPipelineInternal`) and then issues one
  `listAssertionsByRunInternal` query per run, concurrently (`Future.traverse`). It IS bounded by run retention,
  applied on every run admission (`PipelineRunExecutor.scala:189-191`): real runs keep the newest 10 plus any started
  in the last 24 h, hard-capped at `RetentionMaxRuns = 300` (`PipelineRunRepository.scala:521-549,767-769`); dry runs
  keep the newest 10 (`:562-575`). So one `run_pipeline` adds one HTTP request costing the server at most ~310 run rows
  plus ~310 small indexed assertion queries, typically ~10-20 for an agent-driven pipeline; the worst case needs a
  pipeline run more often than every ~5 min. Client-side worst case adds the per-request timeout
  (`HELIO_API_TIMEOUT_SECONDS`, default 30, settable 1..300, `config.ts:67-75`) plus whatever remains of the tool
  call's shared 429 wait budget (`RATE_LIMIT_WAIT_BUDGET_MS = 30_000`, `httpClient.ts:82`), about 60 s at defaults,
  and the GET counts against the per-token `/api` rate limit; after which the result omits
  `pagingStops`; the server finishes the read regardless. Accepted because the run itself (paged source fetch, engine,
  writes) dominates that cost, the read happens once per explicit agent run (never per context poll), and the lane
  forbids a backend change. Backend follow-up, listed as a PR suggestion: a bounded by-run-id run-record read (or
  `?limit=` on run-history) so this relay costs one row.
- Race: the run record is written before the synchronous run response returns (HEL-1901 writes it in the run's
  terminal write), so the record is present; if not, the result simply omits `pagingStops` (absent = not known).
- Existing tests that mock `get` with one value: verified by Decision 2's "not an array -> absent" branch; the
  executor must run the whole helio-mcp suite, not only new files.

## Planner Notes

- Self-approved: the run-history read in `runPipeline` (no new dependency, no API change, no architecture change).
- Self-approved: no spec requirement beyond extending the existing agent-surface requirement in
  `rest-source-pagination`.
- Driver constraints for this run are in the main checkout's `.concertino/scratch/HEL-1932/lane-constraints.md`.
