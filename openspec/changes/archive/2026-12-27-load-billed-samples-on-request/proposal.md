## Why

The pipeline editor reads the source by itself: on open, on step selection, after a run or save, when an Output is created. For BigQuery and Snowflake every read is billed to the source's owner, also when a person they shared the pipeline with opens it. Owner decision 2026-12-26: these samples load only on request, before either flag goes on.

## What Changes

- Every connector kind declares `billedPerRead` in its `ConnectorMetadata` (required field, no default). BigQuery: yes. Snowflake: yes, added once HEL-542 is on main. All others: no.
- `DataSource` responses carry `billedPerRead: true` for such a kind, and `GET /api/pipelines/:id` and its PATCH list the pipeline's `billedSourceIds`.
- The server refuses a step or Output preview whose rows come from a billed source (`409`, code `SOURCE_READ_BILLED`), without a read. Other steps of the same pipeline are previewed as today, without reading the billed source beside them. The sample endpoint reads a billed source only with `load=true`. Creating or editing an Output no longer reads a billed source in the background.
- The editor shows "Sample not loaded" and a button that reads the source. One loaded sample feeds the source card, every step's rows, the live Output and the Output editor, with no further read.
- On such a pipeline, samples of the other sources its billed steps read are read again when the page opens, so they stay current.
- A step that joins a source of more than 1,000 rows shows its rows only after a run, and says so.
- An automatic run after a dataset write or webhook delivery is refused when a step joins a billed source, as it already is when the root is one. The page offers "Run to update".
- The MCP `preview_outputs` tool relays the refusal and its description says what to do instead.

## Capabilities

### New Capabilities

- `billed-source-reads`: which kinds are billed per read, and the rule that nothing reads them until a user asks.

### Modified Capabilities

- `pipeline-source-sample-store`: a billed source is not captured on open; its label offers to load it.
- `connector-registry`: `billedPerRead` is part of the metadata.
- `bigquery-connector`, `source-sample-api`, `pipeline-step-preview`, `pipeline-preview-api`, `mcp-output-tools`, `pipeline-output-sheet`, `pipeline-live-output-column`, `pipeline-analyze-api`, `pipeline-detail-spine-layout`, `pipeline-draft-mode-ui`: the exception for billed sources is stated where each would otherwise be false.

## Non-goals

- Runs, dry runs, schedules, hooks and Save & run: they are requests by the user or the owner, and read once as today. (An automatic run after a dataset write is not one of them; see What Changes.)
- Caching samples on the server, or keeping them across a page reload.
- Changing how REST, SQL, GCS, S3 or any other kind is previewed.
- Creating, testing, refreshing or previewing a source on its own page: each is already a button the source's owner presses.

## Impact

Backend: `ConnectorMetadata` and its entries, `DataSourceResponses`, `PipelineProtocol`, `PipelineService.findSummaryById`, `PipelineRunPreview`, `PipelineRunBackfill`, `PipelineCostEstimator`, `PipelineCostInputGathering`, `SourceSampleService`, `DataSourcePreviewRoutes`, `ServiceError`/`ServiceResponse`. Schemas: connector metadata, data source, pipeline summary, error. Frontend: `features/sources` (sample store, label), `features/pipelines` (step table, live Output, Output sheet, preview thunks). MCP: `preview_outputs`, `list_source_objects` descriptions. No migration.
