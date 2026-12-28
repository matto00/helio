## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 19936da84d28a37415ca90b67a0a80dc6b58e832 (the change directory is untracked). Code read only; no servers and no test suites, as briefed.

### What I verified (with evidence)

- **Round 2's four requests are answered in the artifacts** (see below), and D5 to D7 match the code they name: `draftStepView.ts` (`mapStepView`, tracker), `usePipelineDraftFrames.ts` (`sampleLoading`, tracker reset only on a null walk), `usePipelineDraftPresentation.ts` (`previewErrorFor` without a `hasDraft` guard), `SpineStepRow.tsx` (status texts), `useLiveSampleState.ts`, `liveOutputSource.ts`, `useOutputSheetNode.ts` (`draft?.roots[0]?.id`), `combine.ts` (`declineSecondary`), `DraftPreviewPlanner.scala:41`.
- **Last run's rows after a new run**: `LiveOutputColumn` clears the saved rows when a run settles, so a `waiting` or `tooLargeJoin` Output does not keep the rows of the run before.
- **Re-capture is safe under StrictMode**: a forced request sets the entry to `loading`, and the thunk's `condition` refuses the second effect, also when forced.
- **D6's premise**: BigQuery (`SourceConfigEditService.scala:62`) and Snowflake (`origin/feature/snowflake-source/HEL-542`, line 79) both refuse a config edit.
- **Spec deltas**: `openspec validate --strict` passes. I diffed every MODIFIED requirement against `openspec/specs`: only the intended lines changed and no scenario was dropped.
- **Auto-run claim: false.** I checked it again and did not carry over round 1, which wrote "Claim holds". See request 1.

### Stated selection criterion

Unit of refusal: "The unit is the node (a step, or a root for an Output bound to the source), not the pipeline." and "Rejected: [...] a rule per pipeline (viewers and image roots would lose rows that cost nothing)."

Server refusal: "Rejected: a client-only rule (one new `dispatch(previewOutput)` would bill again, silently); a server-side sample cache (rows of a user's warehouse kept on the server, invalidation across instances, and it would still need the first explicit request)".

### Prior change requests

- skeptic-design-1.md #1: "On a mixed pipeline, a changed non-billed source is shown with old rows (new regression)." with "state how a non-billed sample is kept current [...] Say where that time comes from for a source the caller does not own [...] Add a spec scenario and a test for the mixed case." — RESOLVED (D2: unbilled nodes keep server previews; D6: re-capture on each page open, so no time is needed; scenario "Joined dataset edited"; task 3.8). That scenario's second half is false for another reason: new request 1.
- skeptic-design-1.md #2: "Lanes that do not depend on the billed source lose their rows for some users, and their state is not specified."
  - viewer — RESOLVED (D2, D4; scenarios "Node beside a billed root", "Viewer"; task 2.7)
  - image root — RESOLVED (D2; D7's last paragraph; task 2.7)
- skeptic-design-1.md #3: "A rename empties the billed set."
  - "PATCH also returns `billedSources`, or the reducer keeps the field" — RESOLVED (D2, spec "A pipeline names its billed sources", tasks 2.3 and 3.8)
  - "a `SOURCE_READ_BILLED` answer to an *automatic* sample request marks the source as billed and not loaded, not as failed" — RESOLVED (D5, task 3.2)
- skeptic-design-1.md #4: "The backend count proof can miss the previews." — RESOLVED (D8.1 `sent` and `refused` lists, D8.2 counts per request and one mutation per route)
- skeptic-design-1.md #5: "Existing specs are left contradicting the change." — RESOLVED (all named deltas exist, plus `pipeline-preview-api` and `pipeline-live-output-column`)
- skeptic-design-1.md #6: "D5 does not name the places that misbehave if only `hasDraft` becomes `evaluate`."
  - `useLiveSampleState` — RESOLVED (D5, per-node state)
  - `usePipelineDraftFrames` `sampleLoading` / secondaries — RESOLVED (D5, state over the node's reads, secondaries included)
  - `liveOutputSource` — RESOLVED (D5)
  - `useOutputSheetNode` / `PipelineDetailDialogs` — RESOLVED (D5, separate frames input)
  - view tracker — RESOLVED (D5, reset when `hasDraft` goes false)
- skeptic-design-1.md #7: "The \"Query edited\" scenario cannot happen for the only billed kind on main." — RESOLVED (removed; D6 decides that a rename and a schema refresh keep the sample)
- skeptic-design-2.md #1: "A joined source with more than 1,000 rows cannot be shown from its sample, and the design says it can."
  - node state — RESOLVED (`tooLargeJoin`, first in D5's precedence)
  - calm text without "AI step", "not cached" or "Save & run" — RESOLVED (D7 row "the state is `tooLargeJoin`"; `notPreviewed` carries its reason)
  - live Output on the last run with a true caption — RESOLVED (D5; spec "A join with a larger source is not shown from a sample")
  - no paid read where the outcome is known, free sources first — RESOLVED (D5; scenario "Free joined source too large")
  - offer or Risks says that a billed joined source may not be enough — RESOLVED (both)
  - spec scenario and Jest test for both directions — RESOLVED (two scenarios; task 3.8)
- skeptic-design-2.md #2: "A joined source has no age and no refresh control, but D6 relies on both."
  - where age and refresh are shown — RESOLVED (D7, one line per joined source under the "Rows after step N" header; spec; tasks 3.6, 3.8)
  - failed first capture or re-capture of a free joined source — RESOLVED (same line; `SourceSampleLabelView` already shows "Sample unavailable" or "Refresh failed; showing the last sample." with refresh)
- skeptic-design-2.md #3: "The views for a `waiting` node and the end of a draft are not defined, and consumers outside D5's list show them as errors."
  - `waiting` mapping — RESOLVED (D5)
  - `previewErrorFor` — RESOLVED (D5)
  - `SpineStepRow` in a draft, and "(AI step)" — RESOLVED (D5)
  - tracker reset at the end of a draft — RESOLVED (D5)
  - one test each — RESOLVED (task 3.8)
- skeptic-design-2.md #4: "The Output editor would show the wrong source's rows for an Output bound to a second root." — RESOLVED (D5, lookup by the Output's own `rootId`; tasks 3.4, 3.8)

### Criterion drift

Unchanged since round 2. The move from "per pipeline" (round 1) to per node was ruled `refinement` in round 2; I agree, for the reason given there: D3 now rejects the per-pipeline rule on its own ground.

### Verdict: REFUTE

One defect, on the server, with a small fix. The rest of the plan is ready to implement; I found no further blocking point in D1 to D8.

### Change Requests

1. **An auto-run does read a joined billed source, and the design says it never happens.**
   Context table: "auto-run on dataset write | [...] | no | never happens: `PipelineCostEstimator` denies remote kinds; pinned by a test". Proposal, Non-goals: "(Auto-run already refuses remote kinds.)". That holds for a billed **root** only:
   - `PipelineCostEstimator.estimate` classifies kinds only in `classifyRoot`. A step is judged by its op name, and `join`, `union` and `lookup` are in `CheapOps`. `StepInput` has only the step id and the op.
   - `PipelineCostInputGathering.gather` resolves only the pipeline's roots; it never looks at a step's `secondaryInput`.
   - `AutoRunTriggerService.triggerAutoRun` lists every pipeline with the written dataset as a root. The verdict is allowed, the debounce row is written, and `PipelineAutoRunDebounceFirer` submits a real run as the pipeline's owner. That run loads the joined source (`JoinStep.scala:112`, `UnionStep.scala:90`, `LookupStep.scala:117`).
   - `WebhookDeliveryArming` uses the same verdict for a webhook root, so an outside sender triggers it with each delivery.

   So for a dataset root joined to BigQuery, which is the design's own mixed case, every row edit or form submission starts a billed read that nobody asked for, about 5 seconds later. The new spec contradicts itself on it: scenario "Joined dataset edited" says "BigQuery receives no request", and the edit in that scenario is what fires the auto-run. A test "auto-run denied for every billed kind" (task 2.7) written with roots would pass and hide this. No existing auto-run or estimator spec mentions a join or a secondary.

   Required:
   - Correct the table row and the proposal's sentence.
   - Decide it. The consistent answer is to deny: the verdict (write time, fire time, webhook arming, and the one that analyze shows) also denies when an enabled join, union or lookup reads a source of a billed kind, as asked of `ConnectorRegistry.billedPerRead`, not of a second list. Other remote kinds as secondaries keep today's behaviour, so the ticket's "Other source kinds behave as today" holds. Say how an unresolvable secondary is treated: `analyze` resolves sources by the caller's ownership, and the closed answer for an unknown kind would otherwise start denying pipelines that only join a free source of someone else.
   - If you would rather leave it as a run that bills, that is an owner decision: park it with options, and correct the spec scenario and Risks.
   - Add a spec requirement or scenario, and tests that count reads on the stub: a dataset root joined to BigQuery and a webhook root joined to BigQuery, one write or delivery each, and 0 reads after the debounce has fired; a dataset root joined to a CSV still auto-runs. Correct the wording in task 2.7 ("as a root and as a joined source"), and take an old-code red run of the joined case.
   - If the verdict changes, name `pipeline-analyze-api` (it defines the `remote-fetch` reason) in the deltas and in Impact. C6 ("no change to a run") needs a word that auto-run admission is the exception.

### Non-blocking notes

- D5's precedence has no state for a **free** source that will never have a sample: an image, a viewer's source, a source whose role is still unknown because analyze failed. Read literally it is `loading` for ever, or `waiting` with a paid button for a node that an image blocks anyway. D7's image sentence and the "Viewer" scenario give the outcome; put it in the state list ("no sample will come", before `loading` and `waiting`, no button) and add the image case to task 3.8.
- Likewise for sources of a free node that nobody captures (a CSV root joined to a dataset, beside a billed root, in a draft): the per-node state must not wait for them. Say that `loading` means "requested or about to be".
- What `failed` maps to in the views is not said. Through the existing `NO_SAMPLE` branch it becomes `error`, and without a draft `previewErrorFor` would then repeat a red message in the step editor beside D7's own failure text.
- `tooLargeJoin` text uses "<name>". Use the same fallback as the button ("the joined source") when the caller does not own it. The joined-source line needs the same fallback, also in the refresh button's accessible name, and the "Sample not loaded" text rather than "Sample unavailable" before the first load.
- `previewDraftFor` also ties `columnOrder` to `hasDraft`. The evaluated view without a draft needs it, or the columns come out in code-point order.
- A viewer who owns the billed source may load its sample (`sampleAccessOf`), but the transport is off for them, so a server-only step would stay on "Updating on the server…". Rare; map it to the calm "after a run" text.
- `proposal.md` does not list `pipeline-live-output-column` under Modified Capabilities, though its delta exists.
- Gate note: round 1 of this gate accepted the auto-run claim after checking only `RemoteKinds`. Treat that line of skeptic-design-1.md as withdrawn.
