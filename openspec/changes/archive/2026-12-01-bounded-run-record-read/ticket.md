# HEL-1939: Read one pipeline run record by id for helio-mcp's pagingStops relay

## Description

HEL-1932 made `run_pipeline` in helio-mcp return `pagingStops`. The live run response does not carry that field, so helio-mcp reads `GET /api/pipelines/:id/run-history` after every run and picks out the record for its run id.

That route has no limit. It loads every retained run of the pipeline and then makes one assertion query per run. Retention caps this at about 310 records; for a typical pipeline it is 10-20. So every agent run pays for the whole history to read a single record.

## Acceptance criteria

* The backend can return a single pipeline run record, either by id or through `?limit=` on `run-history`. Either way it uses the same access check as `run-history` and the same record shape, including `truncation.pagingStops` and the absent-vs-`[]` rule.
* helio-mcp's `pagingStops` relay in `run_pipeline` uses that bounded read and no longer fetches the full history.
* A test shows the relay makes exactly one bounded request.
* The existing relay tests still pass: the shared `shared-test-fixtures/paging/` fixtures, absent vs `[]`, lookup by id, and errors swallowed without changing the run result.

## Driver-added acceptance criteria (2026-12-01 dispatch)

* Planning picks by-id vs `?limit=` and justifies it (`?limit=1` returns the NEWEST run, which may not be this run if another run finished in between).
* A stranger, an unknown run id, and a run of another pipeline all get the same `404` (no existence oracle), proven by backend route tests.
* The JSON schema is updated for the new route, and a seam test (backend-generated fixture read by helio-mcp) covers it.
* Red first (committed as .txt, or kept as evidence and said so in the PR), plus mutations: at least one that drops the access check and one that reverts the relay to the full-history read.
* No migration expected; if an index is considered, measure first and say so.
* helio-mcp degrades gracefully against a backend without the new route (leaves `pagingStops` absent, run result unchanged), shown by a test.
* `helio-mcp/src/helioApi.ts` edits stay in the `pagingStopFields` / run-history region; no edits to `types.ts` data-source types or `context.ts` (sibling lanes HEL-547, HEL-1940).

## Agent notes

* Origin: HEL-1932, PR #1332, merged as 42b7a143d. Its design (`openspec/changes/archive/2026-12-01-relay-paging-stops-mcp/design.md`, Risks) accepted the full read only because that lane ruled out backend changes.
* Server cost today: `PipelineRunQueries.history` calls `listByPipelineInternal` (no limit), then `listAssertionsByRunInternal` once per run via `Future.traverse`.
* Retention: `PipelineRunRepository.deleteOldRunsInternal` keeps the newest 10 real runs plus any started in the last 24 h, capped at `RetentionMaxRuns = 300`. Dry runs keep the newest 10.
* Client today: `HelioApi.runPipeline` calls private `pagingStopFields`, which calls `getPipelineRunHistory` and matches `id === runId`.
* `GET /api/pipelines/:id/runs/:runId` serves the in-memory cached status (no `truncation`); `runs/latest` returns `LatestRunResponse` (no `truncation`).
