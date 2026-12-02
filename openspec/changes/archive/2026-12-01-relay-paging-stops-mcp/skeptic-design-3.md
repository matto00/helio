## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 64d6a74ef3ef37323a71040616d4f52e7aa7608a (planning artifacts untracked in the change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/relay-paging-stops-mcp/HEL-1932`.

### What I verified (with evidence)

- **Wire shapes match the schemas and the backend.** `PipelineProtocol.scala:229-279`: `TruncatedReadResponse`,
  `RunTruncationRecord(truncated, primaryAvailableRowCount?, reads, notice?, pagingStops: Option[Vector[...]] = None)`,
  `PagingStopResponse(dataSourceName, reason, rowsRead, message, requestedPageSize?, returnedPageSize?, path?)`.
  `DataSourceProtocol.scala:88-100`: `PagingWarningResponse(reason, message, observedAt)` and
  `RestSourceResponse.pagingWarning: Option[...]`. Schema `$defs` property and required sets, read with python:
  RunTruncationRecord {notice, pagingStops, primaryAvailableRowCount, reads, truncated} req [truncated, reads];
  PagingStopResponse 7 props req [dataSourceName, reason, rowsRead, message]; reason enum
  [page_size_clamped, next_path_missing]; PagingWarningResponse req [reason, message, observedAt],
  additionalProperties false. Decision 1's interfaces match all of these exactly.
- **Absent vs `[]`.** `PipelineRunService.EmptyTruncationJson` = `{"...","pagingStops":[]}`, used on failed, reaped and
  blocked terminal writes. `PipelineRunQueries.parsePagingStops` returns None (not recorded) on an unreadable value.
  Decision 2 and the spec delta follow this.
- **Race claim holds.** `PipelineRunExecutor.scala:362-380`: the response is built inside `followUp.map`, after
  `onRunSuccess`/`onDryRunSuccess` complete their persisted writes, `pagingStops` included. Dry runs also persist
  `pagingStops` (`PipelineRunTerminalWrites.scala:155-180`). So the record exists when the POST returns.
- **Risks numbers (server side) are correct.** Retention runs on admission (`PipelineRunExecutor.scala:189-191`).
  `deleteOldRunsInternal`: newest 10 plus 24 h window, capped at `RetentionMaxRuns = 300`
  (`PipelineRunRepository.scala:517-549, 767-769`). Dry runs keep 10 (`:562-575`). In-flight runs are never deleted,
  so the bound can exceed 310 by at most the concurrency cap; "~310" covers that. 300 runs in 24 h is one every
  4.8 min, so "every ~5 min" is right. `history` is `listByPipelineInternal` plus a per-run
  `listAssertionsByRunInternal` under `Future.traverse` (`PipelineRunQueries.scala:93-120`). (Round 2's "no retention
  purge" claim was wrong; the round-3 design corrected it against ground truth.)
- **helio-mcp citations are accurate.** `types.ts:108` DataSourceResponse, `:595` PipelineRunRecordResponse (no
  `truncation`). `helioApi.ts:138` TruncatedRead, `:146` RunOutcome, `:406` getPipelineRunHistory, `:901` runPipeline.
  `stepCountFields` is private and called last. `context.ts:447` type and `:757` mapping drop extra fields.
  `tools/read.ts` list_data_sources is `guarded` pass-through. `tools/write.ts:621` run_pipeline is
  `guarded(() => api.runPipeline(...))`, which is verbatim, so a `RunOutcome.pagingStops` reaches the agent.
  `write.ts:320-321` is the `pagesFetched` sentence.
- **Existing tests degrade safely.** `runPipelineTruncation.test.ts:40` `get` resolves a summary object for every path
  (not an array, so absent). `runPipelineStepCounts.test.ts:26-28` returns steps only for `/steps`, a summary otherwise
  (absent). The rate-limit seam test calls `list_dashboards`, not run_pipeline.
- **Fixtures.** All five exist. The run-history fixtures are single records with `{{RUN_1}}`. The source lists are
  `{items:[...]}`, which matches `Paged<DataSourceResponse>`. The "not recorded" case derived in memory is justified,
  because the writer can't emit one.
- **Spec delta.** The MODIFIED block keeps the base requirement's text and its existing scenario (base
  `openspec/specs/rest-source-pagination/spec.md:146-152`) and adds testable scenarios. `check:openspec` gives
  "openspec/ is clean". `check:spec-structure` passes.
- **Lane constraints.** No backend change. Both helioApi.ts edits (around :146 and :901) are far from HEL-547's
  ~751 region and disclosed. No "credential" text is planned. The completion-link code is not touched.

### Verdict: CONFIRM

### Non-blocking notes

1. **The client-side worst case in the Risks section is understated. Correct it in the PR body.** The design says the
   added latency is at most `DEFAULT_API_TIMEOUT_SECONDS = 30`. The real bound is:
   - the per-request timeout `HELIO_API_TIMEOUT_SECONDS`, which defaults to 30 but can be set from 1 to 300
     (`config.ts:67-75`);
   - plus whatever is left of the tool invocation's shared 429 wait budget, `RATE_LIMIT_WAIT_BUDGET_MS = 30_000`
     (`httpClient.ts:82`, retries at `:279-306`).

   That is about 60 s at the defaults. The extra GET also counts against the general per-PAT `/api` rate limit. The
   decision to accept this still stands, and the design correctly swallows every error. But the PR should state the
   true bound, not the timeout alone.
2. `openspec validate --strict` fails on heading-numbering warnings only: tasks 2.0 and 4.x sit under
   `### Backend` / `### Tests` instead of `## 2.` / `## 4.` groups. The pre-commit hygiene check does not run strict
   validation, so this blocks nothing. Renumber if convenient.
3. Suggested follow-ups (do not file):
   - a bounded by-run-id run-record read, already listed in the design;
   - the pre-existing `inferredSchema` array-vs-`{fields}` mismatch, recorded in design.md. `context.ts:758` therefore
     always yields `[]` against the real backend.
