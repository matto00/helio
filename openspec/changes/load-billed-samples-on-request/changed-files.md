Groups 1 to 5 are done. Groups 6 and 7 (merge main, `twitch`, Snowflake) are not started.

## Frontend (group 3), under `frontend/src/features/`

- `pipelines/state/{billedNodes,billedSources,nodeSample}.ts` — node rule, billed ids, per-node sample state (D2, D5)
- `pipelines/hooks/{useBilledNodeSamples,useBilledTransportDefs,usePipelineSampleCapture}.ts` — that state on the page, which steps `/draft-preview` gets, what is captured by itself (D5, D6)
- `pipelines/hooks/{usePipelineDraftFrames,usePipelineDraftPresentation,useDraftPreviewTransport,useLiveSampleState,usePipelineDetailAnalyze,usePipelineStepStructure}.ts` — evaluate billed nodes without a draft, wording without a draft
- `pipelines/state/{billedPreviewGate,refreshBilledSources,outputsSlice,pipelinesSlice,pipelinesState}.ts`, `types/pipelineStepWire.ts` — thunk gate, one re-read after a 409
- `pipelines/state/{draftStepView,draftViewText}.ts`, `state/liveOutput/liveOutputSource.ts` — `waiting`, the reason of `notPreviewed`
- `pipelines/ui/spine/{StepPreviewTable,JoinedSampleLines,SpineSourceCard,SpineStepRow}.tsx`, `useRowFlash.ts` (split out of the table), `StepPreviewTable.css`
- `pipelines/ui/liveOutput/{LiveOutputColumn,LiveOutputSampleOffer}.tsx`, `LiveOutputColumn.css`
- `pipelines/ui/outputEditor/{OutputEditorSheet,OutputSheetPreviewCard,BilledPreviewNotice}.tsx`, `useOutputSheetNode.ts`, `outputSheetDraft.ts`, `ui/PipelineDetailDialogs.tsx` — frames separate from the draft, the Output's own root
- `sources/state/sourceSamplesSlice.ts`, `hooks/{useSourceSamples,useSourceSampleLabel,useSampleOffer}.ts`, `services/{dataSourceService,sourceReadBilled}.ts`, `types/dataSource.ts` — `load=true`, 409 to `waiting`, re-capture
- `sources/ui/{SampleNotLoaded,SampleReadButton,SourceSampleLabel}.tsx`, `SampleNotLoaded.css` — the offer (D7)
- `shared/ui/tableScrollerInventory.ts` (under `frontend/src/`) — the two new scrollers
- Tests: `pipelines/ui/PipelineDetailPage.billed{Source,Join}.test.tsx`, `test/billedPipelineFakeApi.ts`, `state/{billedNodes,billedPreviewGate,draftStepView.billed}.test.ts`, `billedKindGuard.test.ts`; two sheet tests lose the removed `draft.frames` field
- `e2e/hel2288-billed-samples-on-request.spec.ts` — reuse walk, themes and widths

Frontend mutations are `red-run/mutation-f-*` (gate, refused, stale, once, enabled, evaluate, load, livesample, toolarge,
rootid, viewer, focus, transport, ownsources, image, tracker, waiting, kindlist, wrap); each turns a test red.
Frontend guards (no mutation): "is busy while reading, and a second press sends nothing" (the thunk condition and the button
both stop a second request), "still writes at once on Save without a draft" (a mutation of the sheet's `draft` input stayed
green: the page's routing decides the write), "survive a saved definition replacing the roots".

## Fixes before evaluation

- `LiveOutputColumn`/`LiveOutputBody`/`useSavedOutputRows`: a billed node whose Output was never saved says so (the rows
  read's `materialized`), with no empty table and no "last run" caption.
- `sourceSamplesSlice`/`useSampleOffer`/`SampleReadButton`: only the pressed button announces a failed load.
- `SpineSourceCard`, `PipelineSpine.layout.css`: the viewer sentence wraps.
- `e2e/support/hel2288.ts`, the spec: three races in the walk, each reproduced or seen in a page snapshot, fixed without
  changing an expected count. (1) `goBack` before React committed the list left the editor mounted: forced, it gives the
  failing counts. (2) A run stream that connects after a fast run finished drops one `run-history` read: forced with a
  late stream, it gives 1 instead of 2; the save now waits for the stream. This race is in the page on main too.
  (3) A fill could land in step 2's editor before step 1's had rendered.
- Mutations: `red-run/mutation-f-{neversaved,zerorows,announce}`.

## Evaluation 1 (`evaluation-1.md`)

- CR1, CR2 (`pipelines/state/nodeSample.ts`, `sources/ui/SampleNotLoaded.tsx`): while a free source is still being read the
  node is `loading` (nothing offered, nothing called failed); a free source being read because the user pressed keeps its
  button, which then announces the result. Mutations `red-run/mutation-f-{settling,pressed}`; red run `red-run/eval1.txt`.
- CR3: the unread `NodeSample.billedMissing` is removed. No behaviour, so no mutation; typecheck is the proof.
- Notes taken: indentation in `PipelineRunPreview`/`PipelineRunBackfill`, `StepInput.readsBilledSource` required (two specs
  say `false`), two plain strings in `SpineStepRow`, alignment in `ConnectorProtocol`/`ConnectorMetadata`.

- A fourth race in the CSV walk (`rows` 5 instead of 4, reproduced after a cold restart): the live Output column reads the
  saved rows once when the steps or the sample answer after it is on screen. `e2e/support/hel2288.ts` holds the Outputs
  list on the first visit until both have answered; with either delayed by 2.5 s the walk still counts 4.

## Groups 1, 2 and 4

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
