## Why

helio-mcp's `run_pipeline` relays `pagingStops` by reading the pipeline's whole `GET /api/pipelines/:id/run-history` (no limit, one assertion query per run, up to ~310 records) after every run, only to pick out one record by id. Every agent run pays for the full history to read a single row. HEL-1932 accepted that cost only because it ruled out backend changes.

## What Changes

- New backend route `GET /api/pipelines/:id/run-history/:runId`: returns exactly one persisted run record, in the same shape as one `run-history` entry (same formatter, including `truncation.pagingStops` and its absent-vs-`[]` rule), under the same access check as `run-history` (owner, editor and viewer grantees).
- A stranger to the pipeline, an unknown pipeline, an unknown or malformed run id, and a run that belongs to a different pipeline all get the same `404` body: no existence oracle.
- The read is bounded: one run-row lookup by primary key plus that one run's assertions; no history scan.
- helio-mcp's `pagingStops` relay calls the new route once per run and no longer reads the full history. Against a backend without the route (a `404`, or any other failure) it leaves `pagingStops` absent and the run result unchanged, exactly as for any read failure today; it does NOT fall back to the full history.
- `schemas/pipelines/pipeline-run-record.schema.json` names the new route as a producer of the record; the shared paging fixtures are proven equal to what the new route writes.

## Capabilities

### New Capabilities
- `pipeline-run-record-read`: reading one persisted pipeline run record by id, with run-history's access rule and shape and a uniform `404`.

### Modified Capabilities
- `rest-source-pagination`: the agent-surface requirement now says the run-pipeline relay reads only that run's record (one bounded read) and degrades to an absent `pagingStops` when that read fails or the route is missing.

## Impact

- Backend: `PipelineRunHistoryRoutes`, `PipelineRunService` / `PipelineRunQueries`, `PipelineRunRepository` (one new internal lookup). No migration (primary-key lookup).
- helio-mcp: `helioApi.ts` (run-history region and `pagingStopFields` only), `pagingRelay.test.ts`.
- Contracts: `schemas/pipelines/pipeline-run-record.schema.json` (description), `shared-test-fixtures/paging/` (unchanged bytes, newly covered by the by-id seam).
- Deployment order: the MCP change is safe to deploy before or after the backend release (it degrades to absent `pagingStops`), but only yields `pagingStops` once the backend release is live.
