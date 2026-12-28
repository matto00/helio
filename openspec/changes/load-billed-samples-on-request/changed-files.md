# Changed files

All groups of `tasks.md` are done. Groups 6 and 7 (merge of main, `twitch`, Snowflake) were done in HEL-542's branch, which carries this
change in the same pull request. One line per file.

## Backend

- `backend/src/main/scala/com/helio/domain/connectors/ConnectorDriver.scala` — required `ConnectorMetadata.billedPerRead`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorRegistry.scala` — the answer per built-in kind; `billedPerRead(kind)`, unknown is billed
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryConnectorDriver.scala` — billed
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeConnectorDriver.scala` — billed
- `backend/src/main/scala/com/helio/domain/connectors/TwitchConnectorDriver.scala` — not billed
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala` — not billed
- `backend/src/main/scala/com/helio/domain/connectors/S3ConnectorDriver.scala` — not billed
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` — not billed
- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala` — not billed
- `backend/src/main/scala/com/helio/domain/engine/PipelineCostEstimator.scala` — deny a step that joins a billed source (D3a)
- `backend/src/main/scala/com/helio/services/pipelines/BilledNodeReads.scala` — the node rule, roots to evaluate, billed source ids, refusal texts
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunPreview.scala` — refuse a billed node, narrow the roots
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunBackfill.scala` — skip a billed node, narrow the roots
- `backend/src/main/scala/com/helio/services/pipelines/PipelineCostInputGathering.scala` — kinds of joined sources for the verdict
- `backend/src/main/scala/com/helio/services/pipelines/PipelineService.scala` — `billedSourceIds` on the single read and rename
- `backend/src/main/scala/com/helio/services/pipelines/draft/DraftSaveService.scala` — the same on the read the server actually serves
- `backend/src/main/scala/com/helio/services/pipelines/README.md` — names the new file
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala` — billed source needs `load`
- `backend/src/main/scala/com/helio/services/ServiceError.scala` — `409 SOURCE_READ_BILLED`
- `backend/src/main/scala/com/helio/api/routes/ServiceResponse.scala` — the same
- `backend/src/main/scala/com/helio/api/protocols/ResourceProtocol.scala` — the same
- `backend/src/main/scala/com/helio/api/package.scala` — the same
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRoutes.scala` — detail read
- `backend/src/main/scala/com/helio/api/routes/sources/DataSourcePreviewRoutes.scala` — `load=true`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala` — wire field
- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorProtocol.scala` — wire field
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` — wire field

## Backend tests

- `backend/src/test/scala/com/helio/testsupport/BilledReadsFixture.scala` — the real routes and services over counting stubs
- `backend/src/test/scala/com/helio/testsupport/SnowflakeBilledStub.scala` — the Snowflake loopback stub the fixture holds
- `backend/src/test/scala/com/helio/api/routes/pipelines/BilledSourceEditorReadsSpec.scala` — request counts, BigQuery and Snowflake
- `backend/src/test/scala/com/helio/api/routes/pipelines/BilledSourceRefusalSpec.scala` — access order, mixed pipelines, backfill, list marks
- `backend/src/test/scala/com/helio/api/routes/pipelines/BilledSourceAutoRunSpec.scala` — no automatic run, every billed kind
- `backend/src/test/scala/com/helio/api/routes/sources/BilledSourceConfigEditRoutesSpec.scala` — every billed kind refuses a config edit
- `backend/src/test/scala/com/helio/api/routes/sources/BigQueryFlagRoutesSpec.scala` — sample with `load=true`
- `backend/src/test/scala/com/helio/services/sources/BigQuerySourceServiceSpec.scala` — sample with `load=true`
- `backend/src/test/scala/com/helio/services/sources/SnowflakeSourceRoutesSpec.scala` — the response says `billedPerRead` and fits its schema
- `backend/src/test/scala/com/helio/services/sources/CreateSourceEnvelopeSpec.scala` — the new required metadata field
- `backend/src/test/scala/com/helio/services/sources/formats/ObjectFormatEnvelopeSpec.scala` — the same
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorRegistrySpec.scala` — one row per kind
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorSpec.scala` — the new required metadata field
- `backend/src/test/scala/com/helio/domain/connectors/NewConnectorInferenceSpec.scala` — the same
- `backend/src/test/scala/com/helio/domain/connectors/RestApiConnectorDriverSpec.scala` — the same
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorDriverSpec.scala` — the same
- `backend/src/test/scala/com/helio/domain/engine/PipelineCostEstimatorSpec.scala` — the joined-source verdict
- `backend/src/test/scala/com/helio/services/assistant/AssistantNoBilledReadSpec.scala` — guard: the assistant's tools read no source
- `backend/src/test/scala/com/helio/services/pipelines/AutoRunTriggerServiceSpec.scala` — constructor
- `backend/src/test/scala/com/helio/services/pipelines/BilledNodeReadsSpec.scala` — the node rule over `nodes.json`

## Frontend

- `frontend/src/features/pipelines/state/billedNodes.ts` — node rule (D2)
- `frontend/src/features/pipelines/state/billedSources.ts` — billed ids
- `frontend/src/features/pipelines/state/nodeSample.ts` — per-node sample state (D5)
- `frontend/src/features/pipelines/state/billedPreviewGate.ts` — thunk gate
- `frontend/src/features/pipelines/state/refreshBilledSources.ts` — one re-read after a 409
- `frontend/src/features/pipelines/state/outputsSlice.ts` — the same
- `frontend/src/features/pipelines/state/pipelinesSlice.ts` — the same
- `frontend/src/features/pipelines/state/pipelinesState.ts` — the same
- `frontend/src/features/pipelines/state/draftStepView.ts` — `waiting`, the reason of `notPreviewed`
- `frontend/src/features/pipelines/state/draftViewText.ts` — their texts
- `frontend/src/features/pipelines/state/liveOutput/liveOutputSource.ts` — billed node without a draft
- `frontend/src/features/pipelines/types/pipelineStepWire.ts` — wire field
- `frontend/src/features/pipelines/hooks/useBilledNodeSamples.ts` — the node state on the page
- `frontend/src/features/pipelines/hooks/useBilledTransportDefs.ts` — which steps `/draft-preview` gets
- `frontend/src/features/pipelines/hooks/usePipelineSampleCapture.ts` — what is captured by itself
- `frontend/src/features/pipelines/hooks/usePipelineDraftFrames.ts` — evaluate billed nodes without a draft
- `frontend/src/features/pipelines/hooks/usePipelineDraftPresentation.ts` — the same
- `frontend/src/features/pipelines/hooks/useDraftPreviewTransport.ts` — the same
- `frontend/src/features/pipelines/hooks/useLiveSampleState.ts` — the same
- `frontend/src/features/pipelines/hooks/usePipelineDetailAnalyze.ts` — wording without a draft
- `frontend/src/features/pipelines/hooks/usePipelineStepStructure.ts` — the same
- `frontend/src/features/pipelines/hooks/useSavedOutputRows.ts` — never-saved rows (shared with HEL-2272 on main)
- `frontend/src/features/pipelines/ui/PipelineDetailDialogs.tsx` — frames apart from the draft
- `frontend/src/features/pipelines/ui/spine/StepPreviewTable.tsx` — the offer in the table
- `frontend/src/features/pipelines/ui/spine/StepPreviewTable.css` — its styles
- `frontend/src/features/pipelines/ui/spine/JoinedSampleLines.tsx` — joined-source line
- `frontend/src/features/pipelines/ui/spine/SpineSourceCard.tsx` — the offer on a root
- `frontend/src/features/pipelines/ui/spine/SpineStepRow.tsx` — no error row while waiting
- `frontend/src/features/pipelines/ui/spine/useRowFlash.ts` — split out of the table
- `frontend/src/features/pipelines/ui/spine/PipelineSpine.layout.css` — the viewer sentence wraps
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.tsx` — the offer and the never-saved text
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.css` — its styles
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputBody.tsx` — the same
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputSampleOffer.tsx` — the offer
- `frontend/src/features/pipelines/ui/outputEditor/OutputEditorSheet.tsx` — the Output's own root
- `frontend/src/features/pipelines/ui/outputEditor/OutputSheetPreviewCard.tsx` — the same
- `frontend/src/features/pipelines/ui/outputEditor/BilledPreviewNotice.tsx` — the offer
- `frontend/src/features/pipelines/ui/outputEditor/useOutputSheetNode.ts` — frames apart from the draft
- `frontend/src/features/pipelines/ui/outputEditor/outputSheetDraft.ts` — the same
- `frontend/src/features/sources/state/sourceSamplesSlice.ts` — `load=true`, 409 to `waiting`, re-capture
- `frontend/src/features/sources/hooks/useSourceSamples.ts` — the same
- `frontend/src/features/sources/hooks/useSourceSampleLabel.ts` — the same
- `frontend/src/features/sources/hooks/useSampleOffer.ts` — the same
- `frontend/src/features/sources/services/dataSourceService.ts` — the same
- `frontend/src/features/sources/services/sourceReadBilled.ts` — the same
- `frontend/src/features/sources/types/dataSource.ts` — wire field
- `frontend/src/features/sources/ui/SampleNotLoaded.tsx` — the offer (D7)
- `frontend/src/features/sources/ui/SampleNotLoaded.css` — its styles
- `frontend/src/features/sources/ui/SampleReadButton.tsx` — the button
- `frontend/src/features/sources/ui/SourceSampleLabel.tsx` — age and refresh
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — location line moved out (combination, for the guard)
- `frontend/src/features/sources/ui/SourceLocationLine.tsx` — the moved line
- `frontend/src/shared/ui/tableScrollerInventory.ts` — the two new scrollers

## Frontend tests

- `frontend/src/features/pipelines/billedKindGuard.test.ts` — no kind comparison decides a read
- `frontend/src/features/pipelines/state/billedNodes.test.ts` — the node rule over `nodes.json`
- `frontend/src/features/pipelines/state/billedPreviewGate.test.ts` — the gate
- `frontend/src/features/pipelines/state/draftStepView.billed.test.ts` — view statuses
- `frontend/src/features/pipelines/test/billedPipelineFakeApi.ts` — the fake API
- `frontend/src/features/pipelines/ui/PipelineDetailPage.billedSource.test.tsx` — a billed root
- `frontend/src/features/pipelines/ui/PipelineDetailPage.billedJoin.test.tsx` — a billed join
- `frontend/src/features/pipelines/ui/outputEditor/OutputEditorSheet.ask.test.tsx` — loses the removed `draft.frames` field
- `frontend/src/features/pipelines/ui/outputEditor/OutputEditorSheet.draft.test.tsx` — the same

## MCP, contracts, fixtures, e2e and docs

- `helio-mcp/src/tools/outputs.ts` — tool description
- `helio-mcp/src/tools/read.ts` — tool description
- `helio-mcp/src/types.ts` — `billedPerRead`
- `helio-mcp/src/tools/previewOutputs.billed.test.ts` — refusal text reaches the agent
- `helio-mcp/src/tools/read.connectorTypes.test.ts` — the new field
- `schemas/pipelines/pipeline-summary.schema.json` — contract
- `schemas/shared/source-read-billed-response.schema.json` — contract
- `schemas/sources/bigquery-source-response.schema.json` — contract
- `schemas/sources/snowflake-source-response.schema.json` — contract
- `shared-test-fixtures/billed-source-editor/requests.json` — the shared request lists
- `shared-test-fixtures/billed-source-editor/nodes.json` — the node rule cases
- `e2e/hel2288-billed-samples-on-request.spec.ts` — the browser walk and one layout check at 390 px
- `e2e/support/hel2288.ts` — its support
- `.claude/skills/helio-api-contract/SKILL.md` — docs
- `docs/live-draft-preview.md` — docs
- `docs/feature-flags.md` — docs
- `openspec/changes/load-billed-samples-on-request/specs/billed-source-reads/spec.md` — `snowflake` billed, `twitch` not
- `openspec/changes/load-billed-samples-on-request/specs/connector-registry/spec.md` — the same

## Proof

- `openspec/changes/load-billed-samples-on-request/red-run/` — red runs on unchanged code (`backend.txt`, `e2e.txt`, `eval1.txt`) and
  mutations (`mutation-*.diff.txt` is the change, `mutation-*.txt` the raw output). Added for Snowflake: `snowflake.txt` (the entry
  `false`), `snowflake-response-schema.txt` (the response failed its schema), `snowflake-cost-note.txt`.

Backend mutations:

- a: `M-cost`, `M-sample`, `M-mark`, `M-unknown`, `M-types`, `M-edit`, `M-text`. 13 red.
- b: `M-step`, `M-rootarm`, `M-notice`, `M-read`, `M-fallback`. 15 red. `M-backfillroot` in this diff turned nothing red: the backfill
  test was too weak and was fixed.
- c: `M-backfillroot` against the fixed test. 1 red.
- d: `M-enabled`, `M-narrow`, `M-omit`, `M-rename`, `M-backfillstep`. 13 red.
- e: `M-declare`, `M-closure`, `M-mcp`. 10 + 1 red.

Frontend mutations are `red-run/mutation-f-*` (gate, refused, stale, once, enabled, evaluate, load, livesample, toolarge, rootid,
viewer, focus, transport, ownsources, image, tracker, waiting, kindlist, wrap, neversaved, zerorows, announce, settling, pressed);
each turns a test red.

Guards (no mutation): the request-list guard in `BilledSourceEditorReadsSpec`, its REST control, the stranger-404 case,
`AssistantNoBilledReadSpec`, and in the frontend "is busy while reading, and a second press sends
nothing", "still writes at once on Save without a draft", "survive a saved definition replacing the roots".

## Browser time cut to the 45 s limit

- The CSV control moved from the browser walk to `PipelineDetailPage.billedSource.test.tsx` ("a pipeline without a billed source"):
  `red-run/free-requests-on-main.txt` (the same counts on main's page code), `red-run/free-requests-branch.txt`,
  `red-run/mutation-free-control.txt` (every own source treated as billed). The walk includes rename, save and run, Undo and a new
  Output.
- `PipelineDetailPage.billedJoin.test.tsx`: a joined Output no run has saved rows for still says why
  (`red-run/mutation-never-saved-note.txt`).
- The three theme and width checks are one, at 390 px.

## Notes from before the combination

- `e2e/support/hel2288.ts`: four races in the walk were reproduced and fixed without changing an expected count (`goBack` before the
  list committed; a run stream connecting after a fast run, which is in the page on main too; a fill into step 2 before step 1 had
  rendered; the Outputs list answering before the steps and the sample).
- Evaluation 1: a node is `loading` while a free source is read by the page itself; `NodeSample.billedMissing` removed.
