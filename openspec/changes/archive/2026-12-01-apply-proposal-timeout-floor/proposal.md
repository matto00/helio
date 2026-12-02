## Why

HEL-1912 gave the synchronous `run_pipeline` call and the CSV content upload a 120 s timeout floor. Two more helio-mcp calls run a pipeline synchronously on the backend and still abandon the request at the 30 s default: `apply_pipeline_proposal` (`POST /api/pipelines/apply-proposal`) and `apply_combined_proposal` (`POST /api/proposals/apply`). Both reach `PipelineRunService.submit(isDry = false)` and wait for the run before answering (traced in `.concertino/runs/HEL-1927/evidence/premise-validation.md`), so a pipeline that legitimately takes 30 to 120 s fails client-side while the backend keeps going.

## What Changes

- `HelioApi.applyPipelineProposal` and `HelioApi.applyCombinedProposal` pass `{ minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS }`, so their limit becomes max(`HELIO_API_TIMEOUT_SECONDS`, 120 s).
- `httpClient.longRequestTimeout.test.ts` gains both calls in its floor list and the dashboard-only `applyProposal` (`POST /api/dashboards/apply-proposal`, no pipeline run) in its default list.
- The helio-mcp README "Request timeouts" section: both tools move into the 120 s rows; "four long calls" becomes "six"; the "a timed-out call may still finish" note covers the two apply calls.

## Capabilities

### New Capabilities

### Modified Capabilities
- `mcp-http-request-robustness`: the "Model-backed routes get a longer timeout" requirement adds the two proposal-apply routes to the 120 s floor list.

## Impact

- `helio-mcp/src/helioApi.ts` (two call sites), `helio-mcp/src/httpClient.longRequestTimeout.test.ts`, `helio-mcp/README.md`, the spec delta.
- No backend change, no schema change, no migration. Takes effect in the hosted MCP only on the owner's next MCP deploy.
