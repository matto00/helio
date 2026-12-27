Groups 1, 2 and 4 (red runs, backend, MCP and docs). No frontend source changed; group 3 is not started.

- `backend/src/test/scala/com/helio/api/routes/sources/BigQueryFlagRoutesSpec.scala`, `services/sources/BigQuerySourceServiceSpec.scala` — sample with `load=true`
- `openspec/changes/load-billed-samples-on-request/red-run/` — red runs on unchanged code (`backend.txt`, `e2e.txt`) and mutations (C2)

## Mutations (`red-run/mutation-*.diff.txt` is the change, `mutation-*.txt` the raw output)

Each marked `MUTATION <name>` line in a diff turns the tests of its own area red.

- a: `M-cost` (auto-run specs, dataset write), `M-sample` (sample refusal, access order), `M-mark` (source list), `M-unknown` (unknown kind), `M-types` (connector-types payload), `M-edit` (config edit), `M-text` (all-Outputs hint). 13 red.
- b: `M-step` (step and Output preview refusals, lane, joined), `M-rootarm` (root-bound Outputs), `M-notice` (truncation notice), `M-read` (billed ids on the read), `M-fallback` (undecodable config). 15 red. `M-backfillroot` in this diff turned nothing red: the backfill test was too weak and was fixed.
- c: `M-backfillroot` against the fixed test. 1 red.
- d: `M-enabled` (disabled join), `M-narrow` (nodes beside a billed root), `M-omit` (field omitted), `M-rename` (PATCH answer), `M-backfillstep` (Output create and every backfill way in). 13 red.
- e: `M-declare` (registry table), `M-closure` (node rule cases), `M-mcp` (refusal text reaches the agent; `mutation-e-mcp.txt`). 10 + 1 red.

Guards (no mutation): the request-list guard in `BilledSourceEditorReadsSpec`, its REST control, the stranger-404 case, `AssistantNoBilledReadSpec`, the CSV control of the e2e spec.

- `backend/src/main/scala/com/helio/domain/connectors/ConnectorDriver.scala` — required `ConnectorMetadata.billedPerRead`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorRegistry.scala` — the answer per built-in kind; `billedPerRead(kind)`, unknown is billed
- `backend/src/main/scala/com/helio/domain/connectors/{BigQuery,Gcs,S3,RestApi,Sql}ConnectorDriver.scala` — each driver's answer (BigQuery true)
- `backend/src/main/scala/com/helio/domain/engine/PipelineCostEstimator.scala` — deny a step that joins a billed source (D3a)
- `backend/src/main/scala/com/helio/services/pipelines/BilledNodeReads.scala` — the node rule, roots to evaluate, billed source ids, refusal texts
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunPreview.scala` — refuse a billed node, narrow the roots
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunBackfill.scala` — skip a billed node, narrow the roots
- `backend/src/main/scala/com/helio/services/pipelines/PipelineCostInputGathering.scala` — kinds of joined sources for the verdict
- `backend/src/main/scala/com/helio/services/pipelines/PipelineService.scala` — `billedSourceIds` on the single read and rename
- `backend/src/main/scala/com/helio/services/pipelines/draft/DraftSaveService.scala` — the same on the read the server actually serves
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala` — billed source needs `load`
- `backend/src/main/scala/com/helio/services/ServiceError.scala`, `api/routes/ServiceResponse.scala`, `api/protocols/ResourceProtocol.scala`, `api/package.scala` — `409 SOURCE_READ_BILLED`
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRoutes.scala`, `api/routes/sources/DataSourcePreviewRoutes.scala` — detail read, `load=true`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala`, `sources/ConnectorProtocol.scala`, `sources/DataSourceProtocol.scala` — wire fields
- `backend/src/main/scala/com/helio/services/pipelines/README.md` — names the new file
- `backend/src/test/scala/com/helio/testsupport/BilledReadsFixture.scala` — the real routes and services over a counting stub
- `backend/src/test/scala/com/helio/api/routes/pipelines/BilledSource{EditorReads,Refusal,AutoRun}Spec.scala` — counts, access order, mixed pipelines, auto-run, backfill
- `backend/src/test/scala/com/helio/api/routes/sources/BilledSourceConfigEditRoutesSpec.scala` — billed kinds refuse a config edit
- `backend/src/test/scala/com/helio/services/pipelines/BilledNodeReadsSpec.scala` — the node rule over `nodes.json`
- `backend/src/test/scala/com/helio/services/assistant/AssistantNoBilledReadSpec.scala` — guard: the assistant's tools read no source
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorRegistrySpec.scala` — one row per kind
- six existing connector specs — the new required metadata field
- `shared-test-fixtures/billed-source-editor/{requests,nodes}.json` — shared request lists and node rule cases
- `e2e/hel2288-billed-samples-on-request.spec.ts`, `e2e/support/hel2288.ts` — the browser walk and its CSV control
- `helio-mcp/src/tools/{outputs,read}.ts`, `types.ts` — tool descriptions, `billedPerRead` type
- `helio-mcp/src/tools/previewOutputs.billed.test.ts`, `read.connectorTypes.test.ts` — refusal text reaches the agent
- `schemas/{pipelines/pipeline-summary,sources/bigquery-source-response,shared/source-read-billed-response}.schema.json` — contracts
- `.claude/skills/helio-api-contract/SKILL.md`, `docs/live-draft-preview.md`, `docs/feature-flags.md` — docs
