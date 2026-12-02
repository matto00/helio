## Why

HEL-1901 records two early-stop signals for paged REST sources: `truncation.pagingStops` on a run-history record and
`pagingWarning` on a REST source. helio-mcp relays neither, so an agent that runs a pipeline or lists sources cannot
tell that a source returned fewer rows than it has, while the web UI can.

## What Changes

- helio-mcp types gain the wire shapes: `PipelineRunRecordResponse.truncation` (`RunTruncationRecord`, including
  optional `pagingStops: PagingStop[]`) and `DataSourceResponse.pagingWarning` (`PagingWarning`).
- `run_pipeline`'s result carries `pagingStops`, read from the persisted run record matching the run's `runId`
  (the live run result body does not carry it, by HEL-1901's design). Absent means not known; `[]` means none.
- `get_workspace_context` data-source entries carry `pagingWarning` when the source has one.
- `list_data_sources` already passes the body through verbatim; its description now names `pagingWarning`.
- Tool descriptions for `run_pipeline`, `list_data_sources`, `get_workspace_context` and `create_rest_data_source`
  tell the agent what the two signals mean, next to the existing `pagesFetched`/`pagingNotice` text.

## Non-goals

- No backend, schema, migration or frontend change.
- No new MCP tool for run history; no per-pipeline `pagingStops` in workspace context (the source's `pagingWarning`
  already carries the current state there).
- No change to `truncated`, `truncatedReads`, `truncationNotice` or `pagesFetched` semantics.

## Capabilities

### New Capabilities

### Modified Capabilities
- `rest-source-pagination`: "The agent surface carries paging config and signals" now also relays `pagingStops` and
  `pagingWarning`.

## Impact

- `helio-mcp/src/types.ts`, `helio-mcp/src/helioApi.ts` (`RunOutcome` near line 146 and `runPipeline` near line 901,
  both away from the create-source region),
  `helio-mcp/src/context.ts`, tool descriptions under `helio-mcp/src/tools/`, new helio-mcp jest tests reading
  `shared-test-fixtures/paging/`.
- `run_pipeline` makes one extra `GET /api/pipelines/:id/run-history` per run with a `runId`; its server cost is bounded
  by run retention (at most ~310 records plus one assertion query each, typically ~10-20). See design.md Risks.
