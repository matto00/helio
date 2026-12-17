## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 6779ed8015d6d8b035f75ccfc173416c0de40fb0. The change dir is untracked, and this review covers the planning artifacts only. `openspec validate assistant-proposals-in-conversation --strict` reports "Change 'assistant-proposals-in-conversation' is valid". The REMOVED requirement name matches `openspec/specs/chat-message-rendering/spec.md:57` exactly.

I did not re-open the split or the in-conversation ruling. HEL-2156 (read via Linear) owns the pipeline and combined cards, the retirement of their two routes, the hel1585 tour, the HEL-2154 re-point, the combined-review notes and the pipeline/combined e2e. Its last AC carries forward this gate's rules (retry only when nothing survived, no double apply, no older failed proposal actionable). Part A's scope in ticket.md, proposal.md and design.md agrees with that split. I found nothing that was silently cut.

### What I verified (with evidence)

**Is the prewrite/write split feasible, and does prewrite write nothing?** I read the three services.

- **Dashboard.**
  - `DashboardProposalService.validate` (lines 62-74) runs four checks in order:
    - `validateStructure`, which is pure;
    - `validateAppearance` → `dashboardService.checkAppearance`, a read-only check;
    - `validateBindingsAndControls`, which is read-only;
    - `dryRunPanels` → `PanelCreateDryRun.check`.
  - `apply` (lines 145-152) is exactly `validate` then `createAll`, so `prewrite = validate` is a clean boundary.
  - `createAll` (lines 165-189) compensates a `Left` with `deleteInternal`. It does not compensate a failed Future. Under D2a both outcomes are terminal, which is correct.
- **Pipeline.**
  - `apply` (lines 106-122) runs `validateStructure`, then `dryRun(chargeFetches = false)`, then `resolveAllRoots` (the first write), then `createPipeline`.
  - `ProposalDryRunOps.dryRun` is documented and implemented as "writes nothing". It runs `preflight`, a root schema dry run per root and `checkOutputs`.
  - On apply, `PipelineRootDryRun.rootSchema` charges `sourceFetchBudget` only when `chargeFetches` is set (line 30), so apply charges nothing.
  - An inline rest/sql dry-run fetch is a live read with no write. A 503 busy or 429 refusal there is a prewrite `Left`, and D2a marks it retryable. That is correct.
  - The boundary is clean.
- **Combined.**
  - `apply` runs `validateOutputRefPositions` (pure), `validateDashboardStructure` (pure), `validateAppearance` and `validateSourceBindings` (both read-only), then `pipelineProposalService.apply`.
  - Everything before `pipelineProposalService.apply` writes nothing. The split is feasible, with the ambiguity noted under Non-blocking notes.
- **Patch.**
  - In `PatchSetApplyService.apply` (lines 84-96), every `Left` is produced before `PatchSetApplyOnce.run` writes anything: the UUID check, `resolveAll`, the stale check and the claim refusal.
  - A mid-set failure comes back as `Right(PatchSetApplyResponse(edits, failure = Some(..)))` (lines 186-188).
  - `PatchSetApplyOnce.run` releases its claim only on a `Left` or when every edit is `rolledBack`.
  - D2a's patch rule mirrors this exactly.

**CR1 (retry only when nothing survived): resolved,** apart from CR-new-1 below.

- D2a defines retryable as one of three cases:
  - a prewrite `Left`;
  - a patch `Left`;
  - a patch response whose every edit is `rolledBack`.
- Everything else is terminal: any write `Left`, any failed Future, recreated or unrecoverable edits, and a kept claim.
- Write-back and AI steps run inside the pipeline `write`, so their failures are terminal. I confirmed in `ProposalCreateOps.finishPipeline` (lines 89-111) that a run's `Left` or blocked result triggers `rollbackAll` and then a `Left`, which is a write `Left` and therefore terminal.

**CR2 (outcomes on every response): resolved.** D5 reads `proposalOutcomes` from the table for create, GET and converse, all through the one `detailOf`. The slice ignores an absent field. A jest test pins "send a message after apply → still Applied". The converse mutation ("answering `[]`") is in the mutation list.

**CR3 (patch-set links): mostly resolved,** with one missing row (CR-new-2).

- I enumerated the `ResolvedEdit` kinds and ops the resolvers actually produce. The creates are `panel`, `output`, `pipelineStep`, `pipeline`, `dashboard` and `dataSource`, plus updates and deletes.
- `EditOutcome` (`PatchSetApplyProtocol.scala:35-41`) carries `newId`, `priorState` and `resultingState`.
- `PanelResponse` has `dashboardId` and `OutputResponse` has `pipelineId`, so the D4 sources of each id are available at finalize.

**CR4 (HEL-2154):** moved to HEL-2156, whose AC says HEL-2154 stays open and is re-pointed. Resolved by scope.

**CR5 (`/proposals/review` DEV-only): resolved.**

- `IS_DEV = import.meta.env.DEV` (`frontend/src/config/env.ts:15`).
- e2e runs the `dev` project unless `HELIO_E2E_PROD_BUILD=1`, and only `@prod-build`-tagged tests run against `vite preview` (`playwright.config.ts:33-41`). Neither hel1584 nor hel1585 is tagged.
- So hel1584's `page.goto("/proposals/review")` (line 161) keeps working, and a production visit falls to `NotFoundPage`. The `authoringRequestId` branch is removed.

**CR6 (testing gaps a-e): resolved.**

- (a) A latch holds the first apply.
- (b) The mutations are a read-then-insert claim or apply-before-claim, and the 409 body is asserted.
- (c) Each kind has a mid-write failure against the real services, plus a retry, plus counts.
- (d) The refresh mid-apply case is assigned to the backend latch spec plus a jest poll test, and the design says e2e cannot prove it.
- (e) Each kind is applied through the new route against the real service.

**CR7 (timing): resolved.** The poll runs 300 s and then shows "Check again". `interrupted` begins at 30 min, so the gap between the two is a specified state. The interrupted-to-applied flip is documented. A Pekko 20 s timeout leaves the server-side Future running, so finalize still happens and the card polls.

**CR8 (replaced rule): resolved.**

- D8: only the newest proposal is ever actionable. An older failed proposal reads "Replaced by a later proposal" plus its reason. There is a spec scenario and a jest case for it.
- The server enforces the same rule with `409 PROPOSAL_REPLACED` (D2 step 1, D7).

### Verdict: REFUTE

Two specific gaps, both on Part A's own kinds. The patch-set one is a contradiction on a common path.

### Change Requests

1. **The patch-set stale and already-applied refusals are undefined, and they contradict D9 (D2 step 4, D2a, D8, D9).**
   - **How the patch path works today.** Apply answers HTTP `409` with a structured `PatchSetStaleRejection` (the stale targets). `PatchSetReviewPage.tsx:57-59` turns that into the conflict banner and "Re-preview" (HEL-1458). It also answers `409 PATCH_SET_ALREADY_APPLIED` (HEL-1522), which the page renders as a final state.
   - **What the plan does instead.** Both of these are a `Left` from `PatchSetApplyService.apply`. So under the plan:
     - D2a records them as a **retryable** `failed` outcome;
     - D2 step 5 answers `200 {outcome}`;
     - D2 step 4 keeps only a string `reason`.
   - **The contradictions.**
     - (a) D9 still promises "a stale 409 shows the existing conflict banner and 'Re-preview'". The new route never produces that 409, and the outcome loses the structured stale targets.
     - (b) D8's retryable state offers "Apply (retry)". The design does not say whether a retry re-previews and re-stamps fingerprints first. If it does not, retry resends the stale fingerprints and fails the same way forever.
     - (c) `PatchSetAlreadyApplied` becomes "retryable", and every retry then answers the same refusal.
   - **Required revision.**
     - Specify how a stale refusal crosses the new route. Options: a `code` (and the stale targets) on the outcome, or a `409` stale body that records nothing.
     - Specify what the card shows: the existing conflict banner and Re-preview.
     - Specify that a retry sends the re-previewed fingerprints.
     - Classify `PatchSetAlreadyApplied` as terminal, not retryable.
     - Add a backend case and a jest case for each, and update the D9 sentence so it matches.
2. **D4 has no row for a patch-set `pipeline` create (AC3).**
   - The resolvers produce `ResolvedEdit(index, "pipeline", "create", ...)` (`PatchSetPipelineResolvers.scala:174`).
   - D4 lists `pipeline` update and delete only. As written, a patch set that creates a pipeline would link nothing to the pipeline it created. That is the silent AC3 gap round 1's CR3 asked to close.
   - **Required revision.** Add "`pipeline` create → the created pipeline (`newId` from the edit outcome)" and its backend case.

### Non-blocking notes

- **Combined prewrite boundary.** D2a says "the checks `apply` runs before its pipeline phase writes". Combined currently calls `pipelineProposalService.apply`, which contains the pipeline's own prewrite (structure check and dry run). Say explicitly that combined `prewrite` = its own checks + `pipelineProposalService.prewrite`, and that `write` = `pipelineProposalService.write` + the dashboard phase. Otherwise a pipeline dry-run refusal inside a combined proposal (nothing written) is recorded as terminal. That is safe but wrong, and it matters to HEL-2156.
- **Pipeline run-guard refusals.** A pipeline `write` whose `submit` is refused by the run guard (`PIPELINE_RUN_RATE_LIMIT_PER_WINDOW` 429, or the concurrency cap) is fully rolled back by `rollbackAll`, yet it is recorded as terminal "may have partly applied". That is the safe direction, but worth stating for HEL-2156.
- **Inline schema-fetch failure reads as applied.** A pipeline apply whose inline schema fetch failed returns `Right` with a durable blocked run, keeping the pipeline (`finishPipeline` lines 72-88). The outcome then reads `applied` with no hint that the run is blocked. This is a HEL-2156 concern.
- **hel1585 tour.** The tour also visits `/proposals/review` (`e2e/support/hel1585-document-never-scrolls.ts:67-69`), not only the pipeline and combined routes. It keeps working because e2e runs the dev build. D10's "hel1585's tour is unaffected" should name this, so nobody later moves the tour to the prod build.
- **Repeated `tool_result` ids.** When a `tool_result` id repeats, the frontend's `extractProposal` pairs with the LAST result (`proposalExtraction.ts`, a `Map.set` overwrite). D2 step 1 defines first-wins only for the `tool_use`. Define the `tool_result` pairing rule (and so where the minted `proposalId` comes from) identically on the server and in `extractProposals`.
- **DEV gating in jest.** `frontend/src/test/envMock.ts` pins `IS_DEV = false`, so jest tests of the DEV-only route or sections entry need an explicit override.
- **Size.** After the split, the plan is credible in 3 cycles but tight: a new table, service and routes; the prewrite/write split in three services; a 2-kind, 7-state card; two body/modal splits plus two hooks; and an e2e matrix of 2 kinds × 4 scenarios × 2 widths × 2 themes. The two revisions above are small.
