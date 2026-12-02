## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `42b7a143d56f0028db888c067187bfab73022c78` (planning artifacts untracked in the change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/bounded-run-record-read/HEL-1939`.

### What I verified (with evidence)

- **D1 race argument (by-id over `?limit=1`)**: sound. `HelioApi.runPipeline` (helio-mcp/src/helioApi.ts:905-929) POSTs the run, GETs the summary, and only then calls `pagingStopFields`. Any run that starts in that window (scheduler, auto-run, another user) becomes the newest record. By id is the only exact lookup. The driver AC asking for a justification is met.
- **D2 path / route composition**: `PipelineRunHistoryRoutes.scala` is `pathPrefix("pipelines" / PipelineIdSegment / "run-history") { pathEndOrSingleSlash { get ... } }`, so adding a `path(Segment)` sibling is a local change. `ApiRoutes.scala:1115-1123` puts the `runs/latest` / `runs/:runId` ordering hazard on a different noun, so it does not apply here. Scoped PATs are confined to `hooks` only (`AuthDirectives.confineScopedToken`, lines 159-181), and helio-mcp's unscoped PAT reaches the new route.
- **D3 access first, then a pipeline-scoped PK lookup**: `PipelineRunQueries.history` (lines 93-120) does `findByIdShared` and then system-context `listByPipelineInternal` plus a per-run `listAssertionsByRunInternal`, as the design describes. `pipeline_runs.id` is `TEXT PRIMARY KEY` (V24__pipeline_runs.sql:2; Slick `O.PrimaryKey` at PipelineRunRepository.scala:848). Filtering on both id and pipeline_id is what makes "a run of another pipeline" a 404. Extracting the row→record mapping into one helper removes the risk of shape drift.
- **D4 uniform 404**: there is precedent in the same file. `runStatus` (PipelineRunQueries.scala:64-82) already uses one constant `RunStatusNotFound = ServiceError.NotFound("Run not found")` across all failure arms (HEL-1002). History's `"Pipeline not found: " + id` echoes the id, so the design is right not to reuse it. For malformed ids: the column is TEXT, so no cast error is possible. A repo precedent (SourceScopedSampleRoutesSpec.scala:190, `not%20a%20uuid%00` through `findByIdShared`) shows a NUL-bearing id reaching a TEXT filter already yields the uniform 404.
- **D5 no migration**: lookup by PK, so this is credible. The executor is told to record EXPLAIN and escalate rather than add an index silently.
- **D6 helio-mcp, no fallback**: `pagingStopFields` (helioApi.ts:932-948) swallows every error and checks the id, as described. `PipelineRunRecordResponse` is already imported (line 61), so no `types.ts` change is needed. `pathSegment` (pathSegment.ts) accepts UUID run ids. The plan keeps edits inside the run-history region and `pagingStopFields` (C15), and `context.ts`'s own `getPipelineRunHistory` use (line 705) is untouched. The no-fallback choice matches the ticket AC ("no longer fetches the full history") and the driver AC (absent `pagingStops` against an older backend).
- **D7 seam**: the `shared-test-fixtures/paging/run-history-{clamped,path-missing,clean}.json` files are single records, not lists (read clamped). `PagingSeamSpec` builds them from `PagingRunHarness.historyJson` (= `service.history(...).head`). A by-id variant through the service is a direct parallel, and `pagingRelay.test.ts` reads the same files.
- **Spec deltas**: the MODIFIED requirement name `The agent surface carries paging config and signals` matches `openspec/specs/rest-source-pagination/spec.md:146` exactly. Every original scenario is carried over, and two new ones are added (one bounded read, and an older backend with no fallback). The new-capability delta's `## Purpose` header follows convention (222 archived deltas do this). `npx openspec validate bounded-run-record-read --strict` → `Change 'bounded-run-record-read' is valid`.
- **AC coverage**: every ticket AC and driver-added AC maps to a task:
  - by-id route and access → 1.1/2.1-2.3
  - relay → 3.1
  - one bounded request → 1.3
  - existing relay tests → 1.3
  - justification → D1
  - uniform 404 → 1.1/D4
  - schema plus seam → 2.4/1.2
  - red first → 1.4
  - mutations, including the access drop and the relay revert → 4.1 (a)/(c)
  - no migration → D5
  - graceful degradation → 1.3
  - region constraint → C15

  I found no scope drift. The doc updates in 2.4 (CLAUDE.md key endpoints, docs/agent-native.md) are contract hygiene, not scope creep.
- **Placeholders / contradictions**: none found. Proposal, design, tasks and specs agree on the route, the 404 message, no fallback, and no migration.

### Verdict: CONFIRM

### Non-blocking notes

1. Task 1.1's "malformed run id" should include a percent-encoded NUL, following the `not%20a%20uuid%00` precedent in SourceScopedSampleRoutesSpec.scala:190. A plain `not-a-uuid` alone exercises nothing the unknown-id case does not already cover.
2. `history` returns `Right(Vector.empty)` when `pipelineRunRepo == null`. `record`'s equivalent branch should return the same constant `NotFound("Run not found")`, not a success or a different message.
3. In `pagingRelay.test.ts`, the current fake returns `summary` for every unmatched GET path (line 66-72). The rewritten fake should answer only the exact `/api/pipelines/p1/run-history/run-1` path with the record and fail or 404 on anything else. Otherwise a wrong URL could fall through to an unrelated body, and the id check would silently mask it as "absent". Mutation 4.1(c) should assert on the exact path string.
4. The route test comparing the by-id body to the history entry should compare whole JSON values, not selected fields. The point of the comparison is to catch shape drift between the two producers.
