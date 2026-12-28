## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 19936da84 (the change directory is untracked). Code read only; no servers and no test suites, as briefed.

### What I verified (with evidence)

- **The per-node server rule is sound.** `NodeDependencyClosure.closureOf` gives the closure over parents and lanes. Passing only the closure's roots is safe with the engine's single-root shortcut (`InProcessExecutionBackend.scala:50`): the closure holds every parentless step it needs, so with one root they all belong to it, and with two or more the real `rootIdsOf` lookup is used. A lane across roots with one billed root is refused, not mis-evaluated.
- **The refusal can sit where D3 says.** `PipelineRunPreview.previewAtNode` has access, roots and sliced steps before `backend.execute`; `PipelineRunBackfill.evaluateAndPersist` has the same data. `OutputService:78` is the only backfill caller.
- **D6's premise holds.** `SourceConfigEditService` refuses a BigQuery config edit (main) and a Snowflake one (`origin/feature/snowflake-source/HEL-542`, lines 76-79).
- **PATCH** replaces `currentPipeline` (`pipelinesSlice.ts:226-231`), so returning `billedSourceIds` from it is needed and sufficient.
- **Spec deltas**: `openspec validate --strict` passes; I compared each MODIFIED block with main, and nothing was dropped except lines deliberately reworded.
- **D5's named consumers** match the code. Not named, and affected: `usePipelineDraftPresentation.previewErrorFor`, `SpineStepRow`, `mapStepView`'s message branches, and `draftNodeFrame`'s root choice (requests 1, 3 and 4).
- **Truncated joined source**: `evaluator/steps/combine.ts:51-55` declines a source secondary that is not complete, and `DraftPreviewPlanner.scala:41` answers `sourceNotSupplied` for it (request 1).

### Stated selection criterion

Unit of refusal: "a rule per pipeline (viewers and image roots would lose rows that cost nothing)" is rejected; "The unit is the node (a step, or a root for an Output bound to the source), not the pipeline."

Server refusal: "Rejected: a client-only rule (one new `dispatch(previewOutput)` would bill again, silently); a server-side sample cache (rows of a user's warehouse kept on the server, invalidation across instances, and it would still need the first explicit request)".

### Prior change requests

- skeptic-design-1.md #1: "On a mixed pipeline, a changed non-billed source is shown with old rows (new regression)." with "state how a non-billed sample is kept current [...] Say where that time comes from for a source the caller does not own [...] Add a spec scenario and a test for the mixed case." — RESOLVED. D2 keeps unbilled nodes on server previews; D6 re-captures the other sources on each page open, so no `updatedAt` is needed; scenario "Joined dataset edited"; task 3.8. (D6's sentence about a refresh control within a visit is false for joined sources: new request 2.)
- skeptic-design-1.md #2: "Lanes that do not depend on the billed source lose their rows for some users, and their state is not specified."
  - viewer — RESOLVED (per-node refusal; scenarios "Node beside a billed root" and "Viewer"; task 2.7)
  - image root — RESOLVED (unbilled nodes as today; D7's calm text for a billed node that also needs an image; task 2.7)
- skeptic-design-1.md #3: "A rename empties the billed set."
  - "PATCH also returns `billedSources`, or the reducer keeps the field" — RESOLVED (D2, spec "A pipeline names its billed sources", tasks 2.3 and 3.8, e2e)
  - "a `SOURCE_READ_BILLED` answer to an *automatic* sample request marks the source as billed and not loaded, not as failed" — RESOLVED (D5, task 3.2)
- skeptic-design-1.md #4: "The backend count proof can miss the previews." — RESOLVED (D8.1 has the `sent` and `refused` lists; D8.2 has counts per request and a mutation per route; D8.3 allows the browser only `sent`)
- skeptic-design-1.md #5: "Existing specs are left contradicting the change." — RESOLVED (deltas exist for `bigquery-connector`, `source-sample-api`, `pipeline-step-preview`, `mcp-output-tools`, `pipeline-output-sheet`, `pipeline-detail-spine-layout`, `pipeline-draft-mode-ui`, and also `pipeline-preview-api`)
- skeptic-design-1.md #6: "D5 does not name the places that misbehave if only `hasDraft` becomes `evaluate`."
  - `useLiveSampleState` — RESOLVED (D5, per-node state with `waiting`)
  - `usePipelineDraftFrames` `sampleLoading` / secondaries — RESOLVED as asked (D5, secondaries included). What a truncated secondary then shows is new request 1.
  - `liveOutputSource` — RESOLVED (D5)
  - `useOutputSheetNode` / `PipelineDetailDialogs` — RESOLVED (D5, frames separate from the draft; Save test in 3.8)
  - view tracker after a dropped sample — RESOLVED, no longer applies: D6 drops no sample within a page load. The draft-end reset it also depended on is part of new request 3.
- skeptic-design-1.md #7: "The \"Query edited\" scenario cannot happen for the only billed kind on main." — RESOLVED (scenario removed; D6 decides that a rename and a schema refresh keep the sample; a test pins that billed kinds refuse edits)

### Criterion drift

Unit of refusal changed from "It is deliberately per pipeline and not per previewed step" to per node. Ruling: `refinement`. The server-refusal criterion is unchanged. The old reason ("one rule for client and server cannot disagree") is answered by `nodes.json`, tested on both sides, and by "the server's answer wins"; its other reason ("every preview loads all of the pipeline's roots") is removed by passing only the closure's roots. It is justified on its own: rows that cost nothing stay visible.

### Verdict: REFUTE

The server side, the per-node rule, the wire field and the proof are ready. The open points are all in D5 to D7: what a billed node shows once it is evaluated in the browser. Request 1 is the serious one: the page asks the user to pay for a read whose rows it then cannot show.

### Change Requests

1. **A joined source with more than 1,000 rows cannot be shown from its sample, and the design says it can.**
   A truncated source secondary is refused in the browser (`combine.ts:51-55`) and by `/draft-preview` (`DraftPreviewPlanner.scala:41`, `sourceNotSupplied`), with everything downstream. So:
   - CSV root joined to a BigQuery table of over 1,000 rows (the normal size): the user presses "Read a sample", the owner is billed, and no rows appear. The text is "not previewed: a source this step reads is not cached here; runs on Save & run", which is false after the read. The live Output says "Not previewed (AI step): showing the last run's data." (`liveOutputSource.ts`, any `notPreviewed`). After a reload the button offers the same useless read again.
   - BigQuery root joined to a dataset or CSV of over 1,000 rows: the same, after paying for the root.
   Today's saved preview shows rows in both cases. The design does not see this: D5's states have no value for it, "`sampleTruncated` counts secondaries of billed nodes too" implies rows with a note, and Risks says "the same limit and note as every draft today".
   Required: decide and write down the behaviour. At least: a node state for "joined source is larger than its sample"; calm text without "AI step", "not cached" or "Save & run" that says why and that the rows come with a run; the live Output on the last run's rows with a true caption; and no paid read offered where the outcome is already known. Specifically, capture the free joined sources first, and do not offer the button for a node that a truncated free secondary already blocks. For a billed joined source the size is not known before the first read, so say in the offer or in Risks that it may not be enough. Correct D5 and Risks, and add a spec scenario and a Jest test for both directions.

2. **A joined source has no age and no refresh control, but D6 relies on both.**
   D6 says "the label shows the age, and refresh is a button" and "Within one visit the refresh control is there". The only place that renders the label and its refresh is `SpineSourceCard`, one per *root*. A joined BigQuery or dataset sample has neither. A paid joined sample then looks current until a browser reload (returning in the app does not re-read it), with no age and no way to read it again, and a joined dataset cannot be refreshed within a visit. Brief: "Never show an old sample as current". The failure case has the same gap: an automatic capture of a free joined source that fails (a REST 502) has no retry place, because D7's failure text and button are for billed sources.
   Required: name where the age and refresh of the joined samples of a billed node are shown (for example, one line in the "Rows after step N" header or beside the join's source picker, with the existing label component), and what a failed first capture or failed re-capture of a free joined source shows. Add it to D7's table, the spec and task 3.6 or 3.8.

3. **The views for a `waiting` node and the end of a draft are not defined, and consumers outside D5's list show them as errors.**
   With `evaluate` on, `views` exists without a draft. `DraftStepView` has no "waiting" status, and `mapStepView` turns a root without a sample into status `error`, "No sample of this source is cached, so it cannot be previewed here."
   - `usePipelineDraftPresentation.previewErrorFor` has no `hasDraft` guard and feeds the step editor (`PipelineSpineLayout.tsx:328`, `MobileStepSheet.tsx:100`): on open the editor would show that error next to the calm "Sample not loaded". It would also show browser-walk errors for unbilled steps, whose rows come from the server.
   - In a draft with an unloaded billed root, every row of the spine is marked "has an error in the draft" (`SpineStepRow`), and `notPreviewed` always reads "(AI step)" there.
   - `usePipelineDraftFrames` resets the view tracker only when `draftWalk` is null. With `evaluate` on, Discard no longer resets it, so a saved step that waits for or fails on the server shows the discarded draft's rows as "its last good rows".
   Required: D5 defines what a waiting node maps to in the views (not `error`), limits `previewErrorFor` without a draft to billed nodes with a real error, covers `SpineStepRow` in a draft, and resets the tracker when a draft ends. One test each.

4. **The Output editor would show the wrong source's rows for an Output bound to a second root.**
   `useOutputSheetNode` passes `draft?.roots[0]?.id` to `draftNodeFrame`, never the Output's `rootId`. Today, without a draft, the sheet is right, because `previewOutput(outputId)` resolves the Output's own root. D5 replaces that with the frames for a billed node, so on a pipeline with a CSV first root and a BigQuery second root, editing an Output bound to BigQuery would draw the CSV rows.
   Required: D5 states that the frames input is looked up by the Output's own root, with a two-root test. (`nodes.json` has root-bound Outputs, but it tests the rule, not the sheet.)

### Non-blocking notes

- Re-capture scope reads two ways: D6 re-captures "Other sources that a billed node reads", while the proposal and both specs say all other sources of a pipeline that uses a billed source. Pick one; a REST root no billed node reads need not be read again. Also, a pipeline whose only billed join is disabled "uses" a billed source but has no billed node.
- `closureOf` follows the lane input of a *disabled* rejoin too, so a billed root behind it makes the node billed, although D2 says a disabled step "reads nothing". That is the safe answer; put the case in `nodes.json` so the client does not decide otherwise.
- When roots are narrowed, `roots.head` also names the source in the truncation notice (`PipelineRunPreview.scala:219`). Use the narrowed vector there.
- The `pipeline-step-preview` delta keeps "never narrowed to the target's own root" and adds the exception 13 lines later. A pointer in that bullet would stop a reader from "fixing" it.
- `pipeline-live-output-column` lists what "no usable sample" means (error, image, viewer); add "not loaded yet".
- `runResultFromFrame` states that its rows are uncut; over a truncated sample without a draft the sheet should show the same sample note as the live Output.
