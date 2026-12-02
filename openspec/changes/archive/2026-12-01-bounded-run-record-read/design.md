## Context

See proposal.md (Why). Today `PipelineRunQueries.history` does `pipelineRepo.findByIdShared(pipelineId, Some(user))` (the access check: owner / editor / viewer grantee; `None` → `NotFound`), then `listByPipelineInternal` (system context, no limit) and one `listAssertionsByRunInternal` per row, mapping each row to `PipelineRunRecord` (truncation via `parseTruncationRecord`). helio-mcp's `HelioApi.pagingStopFields` calls `getPipelineRunHistory` and keeps the record whose `id === runId`; every error is swallowed.

`pipeline_runs.id` is the table's primary key (Slick `column[String]("id", O.PrimaryKey)`). `GET /api/pipelines/:id/runs/:runId` is taken by the cached-status route (`PipelineRunStatusRoutes`), and `runs/latest` has its own route that must be composed before that wildcard.

## Goals / Non-Goals

**Goals:** a bounded single-record read with run-history's exact access rule and record shape; a uniform `404`; the MCP relay moved onto it with one request; graceful degradation against an older backend.

**Non-Goals:** paginating or limiting `run-history` itself (its web-client consumers are unchanged); changing the live run response to carry `truncation`; any web-client change; any migration.

## Decisions

### D1. By id, not `?limit=`

`GET /api/pipelines/:id/run-history/:runId`. Rejected: `?limit=1` on `run-history`. `limit=1` returns the pipeline's NEWEST run by `(started_at desc, id desc)`. Between helio-mcp's run completing and its follow-up read, a scheduled run, a dataset-write auto-run, or another user's run on the same pipeline can start, and it would then be newest: the relay would get a different run's record. It would then either relay the wrong run's stops (if it trusted position) or drop to absent (if it kept the id check), so `limit=1` is not a correct lookup, only a usually-correct one. A larger `limit=N` only narrows the window and still scans N runs plus N assertion queries. By id is exact and needs no race argument.

### D2. Path under `run-history`, not `runs`

`runs/:runId` already means "cached live status" and is a wildcard other routes are ordered around (`runs/latest`). Putting the persisted record at `run-history/:runId` keeps the noun matched to the shape it returns (a run-history entry), and needs no change to route composition order: `PipelineRunHistoryRoutes` gains a `path(Segment)` branch beside its existing `pathEndOrSingleSlash`.

### D3. Access check first, then a pipeline-scoped primary-key lookup

New `PipelineRunQueries.record(pipelineId, runId, user)` (exposed through `PipelineRunService`, like `history`): `findByIdShared(pipelineId, Some(user))` first; only on `Some` call a new `PipelineRunRepository.findByIdForPipelineInternal(pipelineId, runId)` (system context, same justification comment as `history`: access already confirmed), filtering on BOTH `id === runId` AND `pipelineId === pipelineId`. The pipeline filter is what makes "a run of another pipeline" a not-found rather than a cross-pipeline read through a pipeline the caller can see. Then `listAssertionsByRunInternal` for that one run. Mapping row → `PipelineRunRecord` MUST be shared with `history` (extract one private helper used by both), so the shapes cannot drift.

### D4. One `404` body for every not-readable case

`history` returns `NotFound("Pipeline not found: <id>")` for a stranger, which differs from a run-not-found message. The new method returns one constant `ServiceError.NotFound("Run not found")` for: no access / unknown pipeline (findByIdShared `None`), run absent, run on another pipeline, malformed id (the id column is text, so a malformed id simply matches nothing; the executor confirms no cast error can reach a 500). Route tests assert byte-identical bodies across stranger, unknown pipeline, unknown run, other-pipeline run and malformed id.

### D5. No index, measured

The lookup is by primary key (plus a pipeline_id equality on the matched row). The executor records `EXPLAIN` of the generated query against the lane DB as evidence (expected: Index Scan on the primary key); no migration unless that shows otherwise, in which case escalate rather than add one silently.

### D6. helio-mcp: one request, no fallback

Add `HelioApi.getPipelineRunRecord(pipelineId, runId)` next to `getPipelineRunHistory` (both segments through `pathSegment`), returning `PipelineRunRecordResponse` (existing type; no `types.ts` change). `pagingStopFields` calls it once, keeps the defensive `record.id === runId` check (a body for another id → absent), and keeps swallowing every error. No fallback to `getPipelineRunHistory` on `404`: falling back would reintroduce the full read on every run until the backend release, and the ticket requires the full read gone; the cost is that `pagingStops` is absent against a pre-release backend, which is already the documented "not known" state. Edits stay in the run-history region and `pagingStopFields` (sibling lanes HEL-547 and HEL-1940 edit other regions of `helioApi.ts`, plus `types.ts` and `context.ts`, which this change does not touch).

### D7. Seam: the shared fixtures are also the by-id fixtures

`PagingSeamSpec` gains cases proving the by-id read (through the same service method the route calls and the same `PipelineRunRecord` formatter) of each seeded run (clamped, path-missing, clean) normalises to the committed `shared-test-fixtures/paging/run-history-*.json` byte for byte and validates against `pipeline-run-record.schema.json`. helio-mcp's relay tests already read those files; they now serve them from the by-id path in the fake. A route-level test also asserts the HTTP body of the by-id route equals the history entry for the same run. The schema's `description` names both producers.

## Risks / Trade-offs

- [MCP deployed before the backend release → `pagingStops` absent] → documented, tested (404 fake), and the same state as any read failure today; deploy order note in proposal.md Impact.
- [Shape drift between `history` and `record`] → one shared row→record helper; route test compares the by-id body to the history entry.
- [A new existence oracle] → D4's uniform body and the access-first order, proven by route tests and an access-check-drop mutation.

## Migration Plan

None (no schema change). Rollback: revert; helio-mcp degrades to absent `pagingStops` against a backend without the route.
