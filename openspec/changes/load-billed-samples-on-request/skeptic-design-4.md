## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 19936da84d28a37415ca90b67a0a80dc6b58e832 (the change directory is untracked). Code read only; no servers and no test suites, as briefed.

### What I verified (with evidence)

- **D3a covers every automatic run.** All callers of `PipelineRunService.submit`: the run route, hook trigger, scheduler, `ProposalCreateOps`, `DraftSaveService`, and `PipelineAutoRunDebounceFirer`. Only the last is automatic. It fires after `AutoRunTriggerService.evaluateAtFire`, which uses the same `computeVerdict` as the write (`triggerAutoRun`, all five row mutations, delete included) and webhook arming (`WebhookDeliveryArming.evaluate`, `healLost` included). So a debounce row that is pending when a billed join is added is also denied.
- **One place to change.** `PipelineCostEstimator.estimate` has two callers, `AutoRunTriggerService` and `PipelineFullAnalyze`. Both get their input from `PipelineCostInputGathering.gather`, and both already resolve roots with `findByIdInternal`, so the internal lookup of secondaries is no new privilege pattern, and owner and grantee get the same verdict.
- **The parts exist.** `PipelineAnalyzeService.secondarySourceIdOf` gives the source of a join, union or lookup and skips lanes and empty ids. `gather` already receives enabled steps only. `CostReason` has an optional `stepId`. `remote-fetch` is in both response schemas, in the frontend copy (`denyReasonCopy.ts`: "This pipeline reads from a remote source, so it wasn't updated automatically.") and in the neutral text for non-owners. All are true for a joined source. No schema or copy change is needed.
- **The unknown case is right.** A secondary that is not found gives no reason, so the closed answer of `ConnectorRegistry.billedPerRead` for an unknown kind does not deny pipelines that auto-run today.
- **Red is reachable.** Dataset root joined to BigQuery, never run: `estimateRows` uses the dataset count, `join` is in `CheapOps`, so old code allows the run and reads. Task 1.1 will show it.
- **Consistency.** Context table, proposal (What Changes, Non-goals, Impact), `billed-source-reads`, `pipeline-analyze-api`, C6 and tasks 1.1, 2.6a and 2.7 agree. The new analyze requirement adds to "Analyze response carries a deny-by-default cost verdict" and does not contradict it.
- `openspec validate --strict` passes.
- **Round 3 notes** are folded into D5 and D7: `noSample`, "requested or about to be sent", `failed` view, name fallback, `columnOrder`, viewer who owns the source; `pipeline-live-output-column` is listed in the proposal. `sampleAccessOf` already tells "unknown" from "no", so `noSample` need not flash before analyze answers.
- **No migration**, one declaration, and red-first proof, as the driver brief requires.

### Stated selection criterion

Unit of refusal: "The unit is the node (a step, or a root for an Output bound to the source), not the pipeline." and "Rejected: [...] a rule per pipeline (viewers and image roots would lose rows that cost nothing)."

Server refusal: "Rejected: a client-only rule (one new `dispatch(previewOutput)` would bill again, silently); a server-side sample cache (rows of a user's warehouse kept on the server, invalidation across instances, and it would still need the first explicit request)".

Auto-run (new, D3a): "It now also denies when an enabled `join`, `union` or `lookup` reads a source for which `ConnectorRegistry.billedPerRead` is true" and "Other remote kinds as joined sources keep today's behaviour."

### Prior change requests

- skeptic-design-1.md #1: "On a mixed pipeline, a changed non-billed source is shown with old rows (new regression)." with "state how a non-billed sample is kept current [...] Say where that time comes from for a source the caller does not own [...] Add a spec scenario and a test for the mixed case." — RESOLVED (D2; D6 re-capture on page open, which needs no time; scenario "Joined dataset edited", whose "BigQuery receives no request" is now true through D3a; task 3.8)
- skeptic-design-1.md #2: "Lanes that do not depend on the billed source lose their rows for some users, and their state is not specified."
  - viewer — RESOLVED (D2, D4; scenarios "Node beside a billed root", "Viewer"; task 2.7)
  - image root — RESOLVED (D2, `noSample` in D5, last paragraph of D7; tasks 2.7, 3.8)
- skeptic-design-1.md #3: "A rename empties the billed set."
  - "PATCH also returns `billedSources`, or the reducer keeps the field" — RESOLVED (D2; spec "A pipeline names its billed sources"; tasks 2.3, 3.8)
  - "a `SOURCE_READ_BILLED` answer to an *automatic* sample request marks the source as billed and not loaded, not as failed" — RESOLVED (D5; task 3.2)
- skeptic-design-1.md #4: "The backend count proof can miss the previews." — RESOLVED (D8.1 `sent` and `refused`; D8.2 count per request, one mutation per route)
- skeptic-design-1.md #5: "Existing specs are left contradicting the change." — RESOLVED (every named delta exists)
- skeptic-design-1.md #6: "D5 does not name the places that misbehave if only `hasDraft` becomes `evaluate`."
  - `useLiveSampleState` — RESOLVED (D5)
  - `usePipelineDraftFrames` `sampleLoading` / secondaries — RESOLVED (D5)
  - `liveOutputSource` — RESOLVED (D5)
  - `useOutputSheetNode` / `PipelineDetailDialogs` — RESOLVED (D5)
  - view tracker — RESOLVED (D5, reset when `hasDraft` goes false)
- skeptic-design-1.md #7: "The \"Query edited\" scenario cannot happen for the only billed kind on main." — RESOLVED (removed; D6 keeps the sample on a rename or schema refresh and pins that billed kinds refuse edits)
- skeptic-design-2.md #1: "A joined source with more than 1,000 rows cannot be shown from its sample, and the design says it can."
  - node state — RESOLVED (`tooLargeJoin`, D5)
  - calm text — RESOLVED (D7 row for `tooLargeJoin`; reasons on `notPreviewed`)
  - live Output on the last run with a true caption — RESOLVED (D5; spec "A join with a larger source is not shown from a sample")
  - no paid read where the outcome is known, free sources first — RESOLVED (D5; scenario "Free joined source too large")
  - offer or Risks says one read may not be enough — RESOLVED (both)
  - scenario and test in both directions — RESOLVED (two scenarios; task 3.8)
- skeptic-design-2.md #2: "A joined source has no age and no refresh control, but D6 relies on both."
  - where they are shown — RESOLVED (D7, line under the "Rows after step N" header; tasks 3.6, 3.8)
  - failed capture of a free joined source — RESOLVED (same line)
- skeptic-design-2.md #3: "The views for a `waiting` node and the end of a draft are not defined, and consumers outside D5's list show them as errors."
  - `waiting` mapping, `previewErrorFor`, `SpineStepRow` and "(AI step)", tracker reset, one test each — RESOLVED (D5 names each; task 3.8)
- skeptic-design-2.md #4: "The Output editor would show the wrong source's rows for an Output bound to a second root." — RESOLVED (D5, lookup by the Output's own `rootId`; tasks 3.4, 3.8)
- skeptic-design-3.md #1: "An auto-run does read a joined billed source, and the design says it never happens."
  - "Correct the table row and the proposal's sentence." — RESOLVED (Context table row; Non-goals)
  - "Decide it. The consistent answer is to deny [...] Say how an unresolvable secondary is treated" — RESOLVED (D3a; checked against the code above)
  - "If you would rather leave it as a run that bills, that is an owner decision: park it" — RESOLVED, no longer applies: it is denied
  - "Add a spec requirement or scenario, and tests that count reads on the stub [...] Correct the wording in task 2.7 [...] and take an old-code red run of the joined case." — RESOLVED (spec "An automatic run does not read a billed source" with two scenarios; tasks 1.1, 2.7: dataset root, webhook root, counted after the debounce fired, CSV join still runs)
  - "name `pipeline-analyze-api` [...] in the deltas and in Impact. C6 [...] needs a word" — RESOLVED (delta and Modified Capabilities; estimator and gathering in Impact; C6)

### Criterion drift

The unit of refusal and the server-refusal criterion are unchanged since round 2 (per pipeline to per node was ruled `refinement` there, and I agree). D3a adds a rule for run admission that no earlier round had. Ruling: `refinement`. It applies the same declaration to a path the plan had missed, and it takes nothing back.

### Verdict: CONFIRM

### Non-blocking notes

- Task 2.6a says "the batched analyze reads included". They have no verdict: `PipelineContextAnalyzeReads` and the concise analyze never call the estimator. The two callers are the full analyze and the auto-run trigger. Do not add a verdict there; reword the task.
- D5's `failed` and `loading` should mean "and no sample is held". A refresh, or D6's re-capture on page open, puts an entry that has a sample into `loading`, and a failed refresh into `error`. Read literally, the precedence would hide rows that D6 says stay. Add a test: a node stays `ready` while its sample is read again and after that fails.
- D5 says "A viewer's billed node is `noSample`", and D7 lets a viewer who owns the source load it. The exception wins; decide by the caller's sample access, not by the role.
- With only an AI step (or a step after one) selected, the button offers a paid read that gives no rows for that step. The sample does serve the other steps, so it is acceptable; one more sentence in the offer, as for a joined source, would be honest.
- `CostReason.detail` for a joined source: the source may belong to an editor and not to the pipeline's owner. Say "step X joins a source that bills for every read" and leave out the source's name and id.
- HEL-2257 (Twitch) is on main now (9a5696e64), so its `billedPerRead = false` is due at the first merge from main. Task 6.1 ties "every other new kind" to HEL-542 only.
