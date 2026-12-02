## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 64d6a74ef3ef37323a71040616d4f52e7aa7608a (planning artifacts untracked in the change dir). Read-only:
no servers, no DB, no .env read.

### What I verified (with evidence)

- **Round-1 CR1 is resolved.** design.md Decision 1 now specifies a runtime check that can go red (fixture
  sub-object keys within schema `$defs` properties + all `required`; `satisfies Record<keyof T, true>` key lists equal
  to the schema property sets; sub-objects only), and a "Known pre-existing defect" section fences off the
  `inferredSchema` array-vs-object mismatch. tasks.md 4.5 matches. The `satisfies` object-literal form rejects both
  missing and excess keys, so that half is sound.
- **Schemas** (python over the files): `RunTruncationRecord` props `truncated, primaryAvailableRowCount, reads, notice,
  pagingStops`, required `truncated, reads`; `PagingStopResponse` 7 props, required first four;
  `PagingWarningResponse` `reason, message, observedAt` all required; `RestSourceResponse.pagingWarning` optional;
  `TruncatedReadResponse` = helio-mcp `TruncatedRead`. Decision 1's types are exact.
- **Backend**: `PipelineProtocol.scala` `RunTruncationRecord.pagingStops: Option[Vector[PagingStopResponse]] = None`,
  `RunResultResponse` carries no `pagingStops`; `DataSourceProtocol.scala:88,99,465`; `DataSourceRepository.scala:77-78`
  attaches `pagingWarning` to every REST row read (so `GET /api/data-sources`, which `listDataSources`
  (`helioApi.ts:320`) and `get_workspace_context` use, carries it). `PipelineRunQueries.history` returns a bare array
  with `truncation = r.truncatedReads.flatMap(parseTruncationRecord)`, admits owner and grantees.
- **Fixtures**: all five exist; shapes match the schemas; run-history fixtures are single records (the test must wrap
  one in an array to fake the route), source-list fixtures are `{items:[...]}`.
- **helio-mcp code**: `runPipeline` (`helioApi.ts:901-928`), `stepCountFields` (`:932`), `getPipelineRunHistory`
  (`:406`), `context.ts:447` type and `:757-769` mapping, `list_data_sources` verbatim `guarded` pass-through
  (`tools/read.ts:101-117`), `write.ts:320-321` sentence — all as the design states.

### Verdict: REFUTE

Two planning claims are false against the code; one of them hides a real per-call cost.

### Change Requests

1. **The run-history read is not "one extra request"; it is an unbounded, N+1 server read on every `run_pipeline`.
   Correct design.md Risks / proposal.md Impact and make the decision explicitly.** Ground truth:
   - `PipelineRunQueries.history` (`PipelineRunQueries.scala:93-120`) loads EVERY run of the pipeline
     (`listByPipelineInternal`, `PipelineRunRepository.scala:591-597`, no limit) and then issues one
     `listAssertionsByRunInternal` query PER RUN (`Future.traverse`, `PipelineRunRepository.scala:753-754`).
   - `pipeline_runs` has no retention purge; rows are removed only by the cascade on pipeline delete
     (`PipelineRepository.scala:552`; no other delete of `pipeline_runs` under `backend/src/main/scala`). A scheduled
     pipeline accumulates runs indefinitely, so this read grows without bound.
   - Today only the on-demand run-history modal calls this route (`frontend/.../pipelineService.ts:305`). The plan
     moves it onto the agent's hot path, once per run. The repo already treated this N+1 shape as a problem for
     helio-mcp (HEL-1619's `latestAssertionsFor` batch, `PipelineRunQueries.scala:123-135`).
   - The client-side ceiling is the configured request timeout (`DEFAULT_API_TIMEOUT_SECONDS = 30`,
     `config.ts:67`), added to the run's latency before the tool returns. The server keeps working after the client
     gives up.

   The lane forbids a backend change, so a bounded read (`?limit=`, or the record by run id) is not available here.
   The design must pick one, in writing: (a) raise an escalation that a bounded backend read is needed for this relay;
   or (b) accept the unbounded read with the true cost stated (O(runs) rows + one assertion query per run, worst-case
   added latency = request timeout, pipeline_runs unpurged), a reason it is acceptable for agent-driven pipelines, and
   the backend follow-up (bounded run-record read) listed as a PR suggestion. "Bounded by the existing HTTP client
   timeout" alone is not an acceptable statement of the risk.

2. **`RunOutcome` and `TruncatedRead` live in `helioApi.ts`, not `types.ts`.** `helioApi.ts:138` (`TruncatedRead`) and
   `:146` (`RunOutcome`). design.md Decision 1 ("Add to types.ts: ... `RunOutcome` gains `pagingStops?`") and tasks.md
   3.1 place the `RunOutcome` edit in `types.ts`, and proposal.md Impact says the `helioApi.ts` edit is "`runPipeline`
   only". Both are wrong: the `RunOutcome` field is a second `helioApi.ts` edit (line ~146, far from HEL-547's
   ~751 region, so allowed, but the PR must disclose it). Also state where `RunTruncationRecord.reads` gets its element
   type: `types.ts` cannot "reuse the existing `TruncatedRead`" without importing from `helioApi.ts` (which imports
   `types.ts`). Name the choice (a `import type` from `helioApi.ts`, or a structural copy in `types.ts`) so the
   executor does not move `TruncatedRead`/`RunOutcome` across files as an unplanned refactor.

### Non-blocking notes

- Decision 5 / tasks 4.1-4.2: say explicitly that the run-history fake returns `[record]` (the fixtures are single
  records) and add one case where the matching record is not first (another run id ahead of it), so "find by `id`"
  is proven rather than "take `[0]`".
- The catch-all in Decision 2 also swallows `HelioAuthError` / `HelioRateLimitError`. That is correct for an
  already-completed run; consider noting it so a later reader does not "fix" it.
- Suggested follow-up (do not file): the `inferredSchema` wire/type mismatch already recorded in design.md.
