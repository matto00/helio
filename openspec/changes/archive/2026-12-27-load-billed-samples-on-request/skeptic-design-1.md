## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 19936da84 (the change directory is untracked). Code read only; no servers and no test suites, as briefed.

### What I verified (with evidence)

- **Read table, backend.** Every caller of the engine's load and of the BigQuery driver (`git grep loadRowsWithStats | fetchInUnit | executeTree`): run, preview, backfill (all through `InProcessExecutionBackend`), `SourceSampleService:140`, `SourceBigQueryOps:108` (create/refresh), `SourceWebhookOps:41` (webhook only), `DraftPreviewService:188` (client rows). The table is complete for billed kinds. One caller is missing from it but harmless: `PipelineProposalAnalyze.scala:215,258,266` infers an inline source's schema, `sql` and `rest_api` only.
- **Backfill** has one entry, `OutputService.triggerBackfill` -> `PipelineRunBackfill.backfillOutputNode`; placing the check there covers all callers.
- **Auto-run**: `PipelineCostEstimator.RemoteKinds` holds `bigquery` on main and `snowflake` on the HEL-542 branch. Claim holds.
- **Read table, frontend.** `fetchStepPreview` has one consumer (`StepPreviewTable` through `useStepPreviewFetch`); `previewOutput`/`previewUnsavedOutputStep` dispatch sites match the table. The source page's preview is behind a button (`SourceDetailPanel.tsx:197`), and `useSourcePreview` does not even request it for BigQuery.
- **Roles (D4)** match `SourceSampleService.authorizedViaPipeline` and `sampleAccessOf`.
- **Open race**: `usePipelineOwnPipeline` gives roots only from the single-pipeline read, never the list, so `billedSources` arrives with the roots. No race on open.
- **D5's core mechanism works**: with no draft `page.steps` are the saved steps, so walking them with `evaluate` and enabling the transport gives per-step views. The gaps are at the consumers (requests 1, 2 and 6).
- **D3's server refusal is sound**: it bounds every UI mistake below to a wrong screen, not a bill.

### Stated selection criterion

"Rejected: a client-only rule (one new `dispatch(previewOutput)` would bill again, silently); a server-side sample cache (rows of a user's warehouse kept on the server, invalidation across instances, and it would still need the first explicit request)." and, for the unit of refusal: "It is deliberately per pipeline and not per previewed step: every preview loads all of the pipeline's roots, and one rule for client and server cannot disagree."

### Verdict: REFUTE

The direction is right (one declaration, server refusal, sample-driven page). The per-pipeline switch, however, also moves the pipeline's *other* sources from fresh server reads to samples, and the design does not work that out.

### Change Requests

1. **On a mixed pipeline, a changed non-billed source is shown with old rows (new regression).**
   Today, without a draft, the step table reads through the server, so a dataset or CSV edited elsewhere shows current rows. D5 switches the whole pipeline to samples. A sample is captured once per page load and nothing ever drops it (`sourceSamplesSlice.ts`: the `condition` refuses an existing entry; no invalidation action exists). D6 then says "This rule applies to billed kinds only".
   Case: dataset root joined to BigQuery. Open the pipeline, edit a dataset row, return in the same page load. "Rows after step N", the live Output and the Output editor show the old dataset rows with no sign of it. That breaks the brief ("Never show an old sample as current after the source or its query changed") and the ticket ("Other source kinds behave as today"). D6's reason, "changing that would change their requests", does not apply here: such a pipeline's requests change anyway.
   Required: for a pipeline with a non-empty billed set, state how a non-billed sample is kept current (for example, re-capture it by itself when a newer `updatedAt` is known; dataset row writes do bump it, `DataSourceRowOps.recomputeAfterMutation`). Say where that time comes from for a source the caller does not own, since `billedSources` carries only billed ids. Pipelines without a billed source stay as they are. Add a spec scenario and a test for the mixed case.

2. **Lanes that do not depend on the billed source lose their rows for some users, and their state is not specified.**
   The server refuses every preview of the pipeline, so a step fed only by a CSV needs the CSV's sample. Two cases have none:
   - A **viewer**: samples are never served to viewers. Today a viewer sees these rows through the step preview (`previewStep`: "owner and grantees can preview").
   - An **image source** root, for everyone: `/sample` answers 400 for images (`SourceSampleService.scala`, "Image sources cannot be sampled"), while the engine and so today's preview load them.
   D7 shows its "not loaded" state only when the step depends on a billed source, so it does not apply. The table falls through to `mapStepView`'s `NO_SAMPLE` branch: a red `role="alert"` "No sample of this source is cached, so it cannot be previewed here." D4 covers only the billed step ("for billed kinds the server now refuses that for everyone").
   Required: decide and write down what these users get. Either keep the rows (for example, refuse by whether the previewed node's closure needs a billed source and load only the roots that closure needs), or accept the loss openly in D4 and Risks and define calm text for it. Extend the "Step that does not depend on it" and "Viewer" scenarios and task 3.7 accordingly.

3. **A rename empties the billed set.** `updatePipeline.fulfilled` replaces `currentPipeline` with the `PATCH /api/pipelines/:id` response (`pipelinesSlice.ts:226-231`). D2 puts `billedSources` only on the GET, and absent means "none". For a pipeline owner whose pipeline uses a billed source owned by an editor, the client's second part (own sources) does not help: after a rename the page treats the pipeline as unbilled, sends previews and an automatic sample request without `load=true`, gets 409s, and the sample entry stays as an error ("This source bills for every read...") although nobody pressed anything.
   Required: PATCH also returns `billedSources`, or the reducer keeps the field. Also say that a `SOURCE_READ_BILLED` answer to an *automatic* sample request marks the source as billed and not loaded, not as failed. Test both.

4. **The backend count proof can miss the previews.** D8.1 replays the shared fixture, and D8.2 defines the fixture as the requests "the editor may send for a billed pipeline". After this change the editor may not send `/steps/:id/preview`, `/preview` or an automatic `/sample`, so a fixture written to that definition holds none of them. The backend spec would then be red on old code only through the backfill, and removing the 409 from `previewStep` would leave the zero count green.
   Required: the fixture holds two marked lists: requests the editor may send, and the source-reading requests today's editor sends (both preview routes, sample without `load`). The backend spec replays both against the stub, expecting 409 and zero reads for the second. The e2e asserts that the browser sends only from the first. State the count expected per request kind on old code, so the red run shows each path red and not only a non-zero total.

5. **Existing specs are left contradicting the change.** Only two capabilities get MODIFIED or ADDED deltas besides the new one. These requirements on main become false and need deltas:
   - `bigquery-connector`, "A sample over a BigQuery source returns its rows": plain `GET .../sample` returns rows. Now 409 without `load=true`.
   - `source-sample-api`: `load`, `sourceUpdatedAt` and the 409.
   - `pipeline-step-preview`: returns rows, `200 OK` on success. Now 409 for a billed pipeline.
   - `mcp-output-tools`, `preview_outputs`: always the envelope.
   - `pipeline-output-sheet`, "Live preview reflects current unsaved config": rows come from the preview endpoints.
   - `pipeline-detail-spine-layout` line 102: the table shows rows "returned ... by the step preview endpoint".
   - `pipeline-draft-mode-ui` line 49: draft-preview "while a draft exists".

6. **D5 does not name the places that misbehave if only `hasDraft` becomes `evaluate`.** As written, tasks 3.2 and 3.3 can be done literally and still leave the page loading forever. Name these in D5 and in the tasks, each with a test:
   - `useLiveSampleState`: a source without an entry that the caller owns counts as "loading" for ever (`ownedAndComing`), and one loading root makes the whole Output "loading". So the saved rows and the button of D7 never appear, also for an Output that depends only on the CSV root. It must become per Output node and know "waits for a request".
   - `usePipelineDraftFrames`: `sampleLoading` is true for any root with no entry, so a step shows a skeleton and "Loading a sample of the source…". It looks only at roots, so a missing or truncated *secondary* sample is invisible to it and to `sampleTruncated`.
   - `liveOutputSource`: without a draft it uses `baseFrame`, which is null for any step the server must evaluate. Those Outputs would show the last run although the sample is loaded. It must use the evaluated view with non-draft captions, not `DRAFT_CAPTION` and not "live".
   - `useOutputSheetNode` and `PipelineDetailDialogs`: one `draft` object means both "read frames" and "save as a draft entry, use draft capabilities and hints". The sheet needs the frames without becoming a draft sheet, or Save stops writing at once.
   - The view tracker resets only when the walk is null (`draftWalk === null`). With `evaluate` always on, it keeps the last good rows after a sample is dropped as outdated. D6 says those rows are not shown, so say that it is reset then.

7. **The "Query edited" scenario cannot happen for the only billed kind on main.** `SourceConfigEditService` answers 400 "A BigQuery source's config cannot be edited; create a new source". What bumps `updated_at` on a BigQuery source today is a rename and a schema refresh. So the scenario has no real path to test, and a pure rename throws away a sample the owner paid for, with the text "changed after its sample was read". Required: restate the scenario with a trigger that exists, and decide deliberately whether a rename drops the sample (the ticket asks for reuse "where that is correct").

### Non-blocking notes

- Add `PipelineProposalAnalyze` to the read table with "sql and rest_api only", and a line saying that a billed kind added there must be decided.
- Opening a billed pipeline with server-evaluated steps now sends `/draft-preview` without a draft, with up to 1,000 rows. It has its own limiter; mention it in Risks and in `docs/live-draft-preview.md`.
- Transport copy such as "Too large to preview before saving", "It will retry on your next change" and "runs on Save & run" is draft wording that can now show without a draft. D5 mentions only the AI step.
- `StepPreviewTable.tsx` is at 337 lines and `usePipelineDraftFrames.ts` at 279; plan the split before growing them (C7).
