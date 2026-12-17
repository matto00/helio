Backend slice (HEL-2043 Part A), by commit.

- `backend/src/main/resources/db/migration/V162__assistant_proposal_outcomes.sql` -- outcome table, FORCE RLS owner policy
- `backend/src/main/scala/com/helio/infrastructure/persistence/assistant/AssistantProposalOutcomeRepository.scala` -- claim / conditional finalize / reject / list
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalOutcomeService.scala` -- apply, reject, interrupted derivation
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalLinks.scala` -- D4 links and notes mapping
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalTranscript.scala` -- proposal lookup in the transcript, replaced rule
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalBodyJson.scala` -- body decoding
- `backend/src/main/scala/com/helio/services/assistant/ProposalApplyHooks.scala` -- test seam (latch)
- `backend/src/main/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeRoutes.scala` -- apply / reject routes
- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalOutcomeProtocol.scala` -- wire types
- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantConversationProtocol.scala` -- `proposalOutcomes` on the response
- `backend/src/main/scala/com/helio/api/routes/assistant/AssistantConversationRoutes.scala` -- outcomes on create, GET, converse and replay
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala`, `ApiRoutesTree.scala`, `ApiRoutesServiceWiring.scala` -- wiring
- `backend/src/main/scala/com/helio/services/{proposals/DashboardProposalService,pipelines/PipelineProposalService,proposals/CombinedProposalService}.scala` -- prewrite / write split, behaviour-preserving
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetApplyService.scala` -- `checkStale`
- `schemas/assistant/assistant-proposal-outcome.schema.json`, `assistant-conversation.schema.json` -- contract
- `shared-test-fixtures/assistant-proposal-outcomes/*.json` -- seam fixtures
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcome*Spec*.scala`, `AssistantPatchProposalOutcomeSpec.scala` -- specs
- `backend/src/test/scala/.../AssistantProposalOutcomeRlsSpec.scala`, `RlsPolicyGuardSpec.scala` -- RLS
- `AssistantConversationRoutesFixture.scala`, `AssistantConversationRepositorySpec.scala`, `AssistantConversationServiceSpec.scala` -- TRUNCATE now includes the FK child table
- `openspec/changes/assistant-proposals-in-conversation/evidence/*.txt` -- red / green / mutation records

Cycle 2 (backend completion), by file:

- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalLinks.scala` -- a pipeline step delete's pipeline link read from the wrapped prior state
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantPatchOutcomeHelpers.scala` -- shared builders for the patch-set outcome specs
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantPatchProposalLinksSpec.scala` -- remaining D4 link rows
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeFailureSpec.scala` -- mid-set rollback (retryable), thrown write (terminal)
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeRunGuardSpec.scala` -- pipeline run refused after create (terminal, counts)
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeConverseSpec.scala` -- converse through the real outcome service and repository
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantPatchProposalOutcomeSpec.scala` -- uses the shared helpers

Evidence provenance (`evidence/`). VERBATIM ScalaTest runner output (the runner's own file reporter `-fW`, unedited, copied byte for byte; sbt's stdout is a 40 KB-290 KB logback/Flyway flood the tool truncates, so it is not committed): `cycle2-new-specs-red-reporter.txt`, `cycle2-new-specs-green-reporter.txt`, `backend-specs-green.txt`, `rls-spec-green.txt`, `backend-regression-shard-green.txt`, and every `mutation-write-left-retryable-red.txt`, `mutation-skip-proposalid-override-red.txt`, `mutation-step1a-after-stale-check-red.txt`, `mutation-converse-empty-outcomes-red.txt`, `mutation-read-then-insert-claim-red.txt`. EXCERPTS (transcribed by the cycle-1 executor, not verbatim): `backend-specs-red-compile.txt`, `backend-specs-red-runtime.txt`, `rls-spec-red-force-removed.txt`, `mutation-claim-do-update-red.txt`, `mutation-finalize-unconditional-red.txt`.

Frontend slice (Part A), by file (no file created or grown past 400 lines; the largest touched is `ActiveConversationPanel.tsx`, 322):

- `frontend/src/features/assistant/proposalOutcomeTypes.ts`, `proposalOutcomeWire.ts` -- outcome types and wire parse
- `frontend/src/features/assistant/services/proposalOutcomeService.ts` -- apply / reject, every answer mapped to one `ProposalDecision`
- `frontend/src/features/assistant/state/proposalOutcomesSlice.ts` -- outcomes by conversation, seeded from every response, never cleared by an absent field
- `frontend/src/features/assistant/state/converseRecovery.ts` -- generic `pollConversation` (`awaitSavedTurn` wraps it)
- `frontend/src/features/assistant/proposalExtraction.ts`, `types.ts` -- `extractProposals`, `proposalOutcomes` on the detail
- `frontend/src/features/assistant/ui/proposalCard/*` -- `ProposalCard`, `OutcomeView`, `ProposalFrame`, `DashboardCardBody`, `PatchCardBody`, `proposalPlacement`, `useApplyingPoll`, `useProposalActions`, `useOnApplied`, CSS
- `frontend/src/features/assistant/ui/ActiveConversationPanel.tsx` -- a card after each proposing turn; the hand-off only for pipeline and combined
- `frontend/src/features/dashboards/ui/{ProposalReviewBody,useProposalDraft,useDashboardProposalReviewData}.ts*`, `ProposalReview.tsx`, `ProposalReviewPage.tsx` -- body / modal split, shared data hook, `authoringRequestId` branch removed
- `frontend/src/features/dashboards/services/authoringService.ts`, `types/authoring.ts` -- `postAuthoringOutcome` removed
- `frontend/src/features/patchSets/ui/{PatchSetReviewBody,usePatchSetPreview}.ts*`, `PatchSetReview.tsx`, `PatchSetReviewPage.tsx` -- same split
- `frontend/src/app/AppRoutes.tsx`, `shared/chrome/sections.ts` -- `/proposals/review` DEV-only
- `frontend/src/features/proposals/ui/ReviewDetails.{tsx,css}` -- chevron
- `frontend/src/shared/resourceNames/fields.ts` -- nested settings read recursively, else "N settings"
- `helio-mcp/src/apiTypes/panels.ts` -- `sort` `@deprecated`
- `frontend/src/store/store.ts`, `test/renderWithStore.tsx`, `app/test/AppFixtures.tsx` -- slice registered
- `frontend/src/shared/session/{signOutReset.slices.test.ts,sessionModuleStateAllowlistApp.ts}` -- the new slice is seeded for the sign-out reset test; the moved lookup table is allowlisted at its new path
- Tests: the red-commit specs (cards, slice, service, placement, chevron, nested format, DEV-only sections) plus updates to `ActiveConversationPanel.test.tsx`, `ProposalReviewPage*.test.tsx`, `authoringService.test.ts`, `sections.test.ts`, `BottomNav.test.tsx`
- `e2e/hel2043-*.spec.ts`, `e2e/support/hel2043-proposal-card.ts` (new); `e2e/hel2042-proposal-review-summary.spec.ts`, `e2e/hel666-single-assistant-entry.spec.ts` (hand-off steps moved to the card)
- `openspec/changes/assistant-proposals-in-conversation/evidence/frontend-*` -- red and green runner JSON, mutation records (the first card e2e run, 8 failed, is kept as `...first-run-8-failed.json`)

Final-gate round 1 (skeptic-final-1):
- `frontend/src/features/patchSets/state/patchSetsSlice.ts` -- `refreshLoadedDashboardPanels` extracted from `invalidateAffectedState` (one rule for apply, undo and the card)
- `frontend/src/features/assistant/ui/proposalCard/useRefreshOnApplied.ts` (new), `useOnApplied.ts` (toast only), `ProposalCard.tsx` -- refresh on every transition to applied (CR1, CR2)
- `ProposalFrame.tsx`, `PatchCardBody.tsx`, `ProposalCard.css`, `PatchSetReviewBody.tsx` (`staleConflictMessage`) -- failure, error and stale text beside the actions; 12px action row gap under the touch gate (CR3)
- `reasonText.ts` (new), `OutcomeView.tsx` -- `edit N` shown from 1; the preview error is not repeated under the same recorded failure
- `frontend/src/features/assistant/proposalExtraction.ts` (+ tests) -- `extractProposal` removed (no production caller)
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalLinks.scala`, `backend/src/test/scala/com/helio/services/assistant/AssistantProposalLinksLookupSpec.scala` (new) -- a failing name lookup yields a generic label instead of failing an applied patch set
- `frontend/src/features/assistant/ui/proposalCard/ProposalCard.refresh.test.tsx` (new), `ProposalCard.poll.test.tsx`, `ProposalCard.states.test.tsx`, `ActiveConversationPanel.proposals.test.tsx` -- refresh cases; the dashboard list mock the new read needs
- `e2e/hel2043-proposal-card-follow-link.spec.ts` (new), `e2e/support/hel2043-proposal-card.ts` -- follow the link by in-app navigation, Undo, 409, lost response, failure `toBeInViewport` at both widths
- `openspec/changes/assistant-proposals-in-conversation/design.md` -- D2 (stored outcome) and D3 (no apply-request schema), D8 (`extractProposal` removed)

Review cycle 2 (evaluation-1):
- `docs/user-reference-inventory.md` -- `assistant_proposal_outcomes.owner_id` CASCADE row (CR1; V119OwnerFkMigrationSpec green, all 6 testFull shards green)
- `frontend/src/features/assistant/ui/ProposalHandoff.tsx`, `ProposalHandoff.test.tsx` -- dashboard/patch branches removed, prop narrowed to pipeline/combined (CR2); the bundle has no bare `/proposals/review` string
- `frontend/src/features/assistant/ui/proposalCard/useProposalActions.ts`, `ProposalCard.actions.test.tsx` -- a Reject with no response shows "Couldn't reach the server. Try again.", no Applying, no poll, both actions stay (CR3; red first)
- `frontend/src/features/assistant/ui/ActiveConversationPanel.tsx`, `ActiveConversationPanel.proposals.test.tsx` -- extractProposals/placeProposals memoised on the transcript; a test counts previewPatchSet calls across re-renders (red when un-memoised)
- `frontend/src/features/assistant/services/proposalOutcomeService.ts` (+ test) -- toolUseId URL-encoded
- `helio-mcp/src/apiTypes/panels.ts` -- `sort` doc no longer contradicts @deprecated
- `e2e/hel2043-patch-proposal-card.spec.ts` -- new stale-refusal, Re-preview, successful-retry case (a recorded failure cannot be retried to success: it only occurs when the target is deleted)
- D2 note: `finalizeOutcome` re-reads the row rather than answering the in-memory outcome (design D2 wording). Left as is: safe (no double apply; a stuck `applying` row reads `interrupted` after 30 minutes). Design wording to be read as "the stored outcome".

## Review cycle 4 (evaluation-3)

- `frontend/src/features/assistant/state/proposalOutcomeListeners.ts` (new) + `.test.ts` -- the store listener that refreshes on an applied outcome, mounted card or not
- `frontend/src/store/store.ts` -- registers it
- `frontend/src/features/assistant/ui/proposalCard/useRefreshOnApplied.ts` (removed), `ProposalCard.tsx`, `ProposalCard.refresh.test.tsx` (removed, replaced by the listener test) -- the card no longer owns the refresh
- `frontend/src/shared/session/signOutReset.slices.test.ts` -- seeds a rejected outcome (an applied one now triggers the listener's fetch)
- `e2e/hel2043-proposal-card-refresh.spec.ts` (new), `e2e/support/hel2043-patch-edits.ts` (new), `e2e/support/hel2043-proposal-card.ts` -- delete, panel create/delete and slow-apply specs
- `openspec/changes/assistant-proposals-in-conversation/evaluation-2.md`, `evaluation-3.md`, `evidence/cycle4-*` -- review record and evidence

## Review cycle 5 (evaluation-4)

- `frontend/src/features/patchSets/state/refreshListsForEdits.ts` (new) -- the one shared "which lists did these edits make stale" refresh
- `frontend/src/features/patchSets/state/patchSetsSlice.ts` -- `undoPatchSet` calls it
- `frontend/src/features/patchSets/state/patchSetsSlice.undoRefresh.test.ts` (new) -- undo refreshes pipelines, sources and the open pipeline page
- `frontend/src/features/assistant/state/proposalOutcomeListeners.ts` (+ `.test.ts`) -- fresh rule (loaded conversation, tab start), reconcile only removes ids known before the request, shared refresh
- `frontend/src/features/assistant/state/proposalOutcomesSlice.ts` -- `loaded` per conversation and `selectConversationLoaded`
- `e2e/hel2043-refresh-matrix.spec.ts`, `e2e/support/hel2043-matrix-rows.ts` (new), `e2e/support/hel2043-proposal-card.ts` (`prepare`, `startAt` as a function), `e2e/hel2043-proposal-card-refresh.spec.ts` (data source delete case removed: it proved nothing)
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `evaluation-4.md`, `design.md` (D8 repaired, final refresh rule), `evidence/cycle5-*`

## Follow-on to cycle 5 (CI time and evidence size)

- `e2e/hel2043-refresh-matrix.spec.ts` -- the full 63-cell grid is opt-in (`HELIO_REFRESH_MATRIX=1`); the default run keeps 10 cells (one per code path that was red before the fix, plus one late answer, about 70 s); skipped cells carry the reason; the fixed 9 s waits became a wait on the delayed apply response
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `tasks.md` (5.6) -- how to run the grid, the default cells and the path each stands for
- `evidence/cycle5-green-jest-full.json` (6 MB) replaced by `cycle5-green-jest-full.txt`; `cycle5-green-e2e-full.json` and `cycle5-matrix-after-link.json` removed; `cycle5-matrix-after.json` is now the one full-grid run on the final tree

## Review cycle 6 (evaluation-5)

- `frontend/src/features/dashboards/state/dashboardsSliceHelpers.ts` -- `withPendingLayoutKept`
- `frontend/src/features/assistant/state/proposalOutcomeListeners.ts`, `frontend/src/features/patchSets/state/patchSetsSlice.ts` -- an arriving dashboard keeps a pending layout
- `frontend/src/features/panels/hooks/useStoredLayoutRepair.ts` -- the owner repair waits while a layout change is pending
- `frontend/src/features/pipelines/state/pipelinesState.ts`, `pipelinesSlice.ts` (+ `pipelinesSlice.test.ts`) -- `definitionChangedOutside`
- `frontend/src/features/patchSets/state/refreshListsForEdits.ts` -- signals the open pipeline page
- `frontend/src/features/pipelines/hooks/usePipelineDraftSave.ts` (`syncWithSaved`), `usePipelineDraft.ts` (`markStale`), `usePipelineDetailSaveWiring.ts` (the subscription)
- tests: `proposalOutcomeListeners.pendingLayout.test.ts`, `usePipelineDraftSave.outsideChange.test.tsx`, `useStoredLayoutRepair.pending.test.tsx` (new)
- `e2e/hel2043-open-page.spec.ts`, `e2e/support/hel2043-matrix-steps.ts` (new), `e2e/hel2043-refresh-matrix.spec.ts` (step rows, applied state asserted before Undo)
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `evaluation-5.md`, `evidence/cycle6-*` (`cycle5-matrix-after.json` replaced by `cycle6-matrix-after.json`)

## Review cycle 6, second round (forms survey)

- `frontend/src/features/panels/state/panelsLifecycleCases.ts` -- the panel list read re-applies a still-staged title or appearance
- `frontend/src/features/panels/state/panelsSlice.fetchOverlay.test.ts` (new) -- red-first reducer test
- `e2e/hel2043-open-page.spec.ts` -- default cell: a staged panel title survives the apply from the assistant and is saved
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `tasks.md`, `files-modified.md`, `evidence/cycle6b-*`

## Review cycle 7 (Discard of a stale draft, in-flight sync)

- `frontend/src/features/pipelines/hooks/usePipelineDraftSave.ts` -- `discardDraft`, `readSavedChange`, `resyncAfterStale`; `syncWithSaved` records a change that lands during a save and re-reads when it settles
- `frontend/src/features/pipelines/hooks/usePipelineDraftUndo.ts` -- a refused "Discard draft and undo" after a stale draft re-reads the saved pipeline (`resyncRef`)
- `frontend/src/features/pipelines/ui/spine/PipelineSpineLayout.tsx`, `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.tsx` -- Discard goes through `discardDraft`
- `frontend/src/features/pipelines/hooks/usePipelineDraftSave.discardStale.test.tsx` (new), `usePipelineDraft.staleExits.test.tsx` (new), `usePipelineDraftUndo.sessionEpoch.test.tsx` -- jest for each way out
- `e2e/hel2043-open-page.spec.ts`, `e2e/hel2043-stale-exits.spec.ts` (new), `e2e/support/hel2043-open-over.ts` (new, helpers moved out of the spec), `e2e/support/hel2043-matrix-steps.ts` (step-delete undo row)
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `files-modified.md`, `evaluation-6.md`, `evidence/cycle7-*`

## Evaluation 7 leftovers

- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala` -- wiring moved out (401 to 392 lines)
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalOutcomeService.scala` -- `wired` factory
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalLinks.scala` -- `LinkNames.fromRepositories`
- `frontend/src/features/pipelines/hooks/usePipelineDraftSave.discardStale.test.tsx` -- save-succeeds case
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `files-modified.md`, `evaluation-7.md`, `evidence/cycle7b-*`

## Cycle 8 (skeptic-final-2 CR1)

- `frontend/src/features/panels/state/outputFreshness.ts` -- `subscribeOutputRefresh`, `refreshHeldOutputs`
- `frontend/src/features/panels/state/outputMetaCache.ts` -- clears held metadata on refresh
- `frontend/src/features/panels/hooks/useOutputMeta.ts` -- mounted panels re-read on refresh (no loading flash, newest read wins)
- `frontend/src/features/panels/provenance/provenanceCache.ts` -- evicts held provenance on refresh
- `frontend/src/features/patchSets/state/refreshListsForEdits.ts` -- the one call site (apply "all" and Undo)
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` -- the listener set (no user data)
- `frontend/src/features/panels/hooks/useOutputMeta.refresh.test.tsx`, `.../panels/state/outputMetaCache.refresh.test.ts`, `.../panels/provenance/provenanceCache.refresh.test.ts`, `.../patchSets/state/refreshListsForEdits.test.ts`, `.../assistant/state/proposalOutcomeListeners.outputs.test.ts` -- new jest
- `e2e/hel2043-output-board.spec.ts`, `e2e/support/hel2043-output-board.ts` -- new e2e (default run: one cell)
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `files-modified.md`, `skeptic-final-2.md`, `evidence/cycle8-*`

## Cycle 9 (evaluation-8: tables and Home)

- `frontend/src/shared/ui/useSortedRows.ts` -- also returns `setSort`
- `frontend/src/features/panels/ui/renderers/useTableRows.ts`, `useTablePersistedState.ts`, `TableRenderer.tsx`, `tableRendererProps.ts` -- adopt a saved sort, filter and pins that change after mount; refresh never writes
- `frontend/src/features/panels/ui/OutputPanelContent.tsx`, `state/outputMetaCache.ts` -- `configFromRefresh` (WeakSet of refresh-delivered Outputs)
- `frontend/src/features/panels/hooks/useOutputMeta.ts` -- the mount read is numbered with the refresh reads
- `frontend/src/features/panels/state/filterCapabilitiesStore.ts` -- dropped on refresh
- `frontend/src/features/patchSets/state/editsApplied.ts` (new), `refreshListsForEdits.ts` -- the notification a mounted screen with its own copy subscribes to
- `frontend/src/features/home/ui/HomePage.tsx`, `hooks/useShelfContent.ts` -- an open Home reads again after an apply or an Undo, in place
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` -- two entries (no user data)
- tests: `TableRenderer.appliedConfig.test.tsx`, `HomePage.followsApply.test.tsx`, `useOutputMeta.refresh.test.tsx`, `filterCapabilitiesStore.test.ts`; e2e `e2e/hel2043-table-board.spec.ts` (default run: pins cell and Home pipeline cell)
- `.claude/skills/helio-api-contract/SKILL.md` -- rows for the proposal apply and reject routes (no env var was added on this branch)
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `files-modified.md`, `evidence/cycle9-*`

## Cycle 10 (review of cycle 9)

- `frontend/src/features/panels/ui/renderers/useSavedConfigTracker.ts` (new), `useAdoptRefreshedConfig.ts` (new), `useTablePersistedState.ts` -- the table knows what the server holds, per field; refresh adoption; own writes registered
- `frontend/src/features/panels/ui/renderers/tableRendererPersistence.ts` -- the persist functions answer whether the server holds the value
- `frontend/src/features/panels/ui/renderers/TableRenderer.tsx`, `tableRendererProps.ts`, `ui/OutputPanelContent.tsx`, `state/outputMetaCache.ts` -- `refreshSeq` (a number per refresh delivery) replaces `configFromRefresh`
- `frontend/src/features/panels/state/filterCapabilitiesStore.ts` -- a load owns its entry object
- `frontend/src/features/panels/state/panelStatusStore.ts`, `frontend/src/features/pipelines/hooks/useSavedOutputRows.ts` -- follow an apply
- `frontend/src/features/home/hooks/useShelfContent.ts` -- an apply during the first load starts it over
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` -- one entry
- tests: `TableRenderer.ownWrites.test.tsx`, `TableRenderer.appliedConfig.test.tsx`, `filterCapabilitiesStore.test.ts`, `panelStatusStore.refresh.test.ts`, `useSavedOutputRows.refresh.test.tsx`, `useOutputHistory.compare.test.tsx`, `HomePage.followsApply.test.tsx`; e2e `e2e/hel2043-table-own-writes.spec.ts`, `e2e/hel2043-table-board.spec.ts` (three Home cells added, opt-in)
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `files-modified.md`, `evidence/cycle10-*`

## Cycle 11 (skeptic-final-3)

- `frontend/src/features/pipelines/state/allOutputsThunks.ts` (new), `outputsSlice.ts`, `outputsState.ts`, `ui/pipelineSpineTestKit.tsx` -- `refreshAllOutputs`, newest read wins (`allRequestId`)
- `frontend/src/features/patchSets/state/refreshListsForEdits.ts` -- re-reads the all-Outputs list (apply and Undo) when it was loaded or is loading
- `frontend/src/features/panels/hooks/useDashboardMeta.ts` -- follows an apply and an Undo
- tests: `refreshListsForEdits.allOutputs.test.ts` (new), `refreshListsForEdits.test.ts`, `useDashboardMeta.refresh.test.tsx` (new); e2e `hel2043-card-output-names.spec.ts` (new), `hel2043-output-board.spec.ts` (palette cells), `support/hel2043-palette.ts` (new), `support/hel2043-proposal-card.ts` (exports `proposingTurns`)
- `backend/src/main/scala/com/helio/api/AssistantRouteGroup.scala` (new), `ApiRoutesTree.scala` -- the assistant routes moved out, same order
- `openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md`, `design.md`, `tasks.md`, `files-modified.md`, `evidence/cycle11-*`

Delivery (orchestrator): exact full paths for files the lines above declare only as globs, brace lists or bare names. The squash guard needs one exact path per file. Every file here is in this branch's own diff against the merge-base (22acce070 = origin/main), checked before the squash.

- `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalService.scala`
- `backend/src/main/scala/com/helio/services/proposals/CombinedProposalService.scala`
- `backend/src/main/scala/com/helio/services/proposals/DashboardProposalService.scala`
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantConversationRoutesFixture.scala`
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeApplySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeDecisionSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeSeamSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeSpecBase.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/AssistantProposalOutcomeRlsSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/assistant/AssistantConversationRepositorySpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantConversationServiceSpec.scala`
- `e2e/hel2043-card-output-names.spec.ts`
- `e2e/hel2043-dashboard-proposal-card.spec.ts`
- `e2e/hel2043-table-board.spec.ts`
- `e2e/hel2043-table-own-writes.spec.ts`
- `e2e/support/hel2043-palette.ts`
- `frontend/src/app/test/AppFixtures.tsx`
- `frontend/src/features/assistant/proposalExtraction.multiple.test.ts`
- `frontend/src/features/assistant/proposalExtraction.test.ts`
- `frontend/src/features/assistant/services/proposalOutcomeService.test.ts`
- `frontend/src/features/assistant/state/proposalOutcomeListeners.outputs.test.ts`
- `frontend/src/features/assistant/state/proposalOutcomeListeners.pendingLayout.test.ts`
- `frontend/src/features/assistant/state/proposalOutcomeListeners.test.ts`
- `frontend/src/features/assistant/state/proposalOutcomesSlice.test.ts`
- `frontend/src/features/assistant/test/proposalCardHarness.tsx`
- `frontend/src/features/assistant/ui/ActiveConversationPanel.test.tsx`
- `frontend/src/features/assistant/ui/proposalCard/DashboardCardBody.tsx`
- `frontend/src/features/assistant/ui/proposalCard/OutcomeView.tsx`
- `frontend/src/features/assistant/ui/proposalCard/PatchCardBody.tsx`
- `frontend/src/features/assistant/ui/proposalCard/ProposalCard.css`
- `frontend/src/features/assistant/ui/proposalCard/ProposalCard.poll.test.tsx`
- `frontend/src/features/assistant/ui/proposalCard/ProposalCard.tsx`
- `frontend/src/features/assistant/ui/proposalCard/ProposalFrame.tsx`
- `frontend/src/features/assistant/ui/proposalCard/proposalPlacement.test.ts`
- `frontend/src/features/assistant/ui/proposalCard/proposalPlacement.ts`
- `frontend/src/features/assistant/ui/proposalCard/reasonText.ts`
- `frontend/src/features/assistant/ui/proposalCard/useApplyingPoll.ts`
- `frontend/src/features/assistant/ui/proposalCard/useOnApplied.ts`
- `frontend/src/features/dashboards/services/authoringService.test.ts`
- `frontend/src/features/dashboards/types/authoring.ts`
- `frontend/src/features/dashboards/ui/ProposalReviewBody.tsx`
- `frontend/src/features/dashboards/ui/ProposalReviewPage.names.test.tsx`
- `frontend/src/features/dashboards/ui/ProposalReviewPage.test.tsx`
- `frontend/src/features/dashboards/ui/useDashboardProposalReviewData.ts`
- `frontend/src/features/dashboards/ui/useProposalDraft.ts`
- `frontend/src/features/home/ui/HomePage.followsApply.test.tsx`
- `frontend/src/features/panels/history/useOutputHistory.compare.test.tsx`
- `frontend/src/features/panels/hooks/useDashboardMeta.refresh.test.tsx`
- `frontend/src/features/panels/hooks/useStoredLayoutRepair.pending.test.tsx`
- `frontend/src/features/panels/provenance/provenanceCache.refresh.test.ts`
- `frontend/src/features/panels/state/filterCapabilitiesStore.test.ts`
- `frontend/src/features/panels/state/outputMetaCache.refresh.test.ts`
- `frontend/src/features/panels/state/panelStatusStore.refresh.test.ts`
- `frontend/src/features/panels/ui/renderers/TableRenderer.appliedConfig.test.tsx`
- `frontend/src/features/panels/ui/renderers/TableRenderer.ownWrites.test.tsx`
- `frontend/src/features/panels/ui/renderers/useAdoptRefreshedConfig.ts`
- `frontend/src/features/patchSets/state/patchSetsSlice.invalidate.test.ts`
- `frontend/src/features/patchSets/state/refreshListsForEdits.allOutputs.test.ts`
- `frontend/src/features/patchSets/state/refreshListsForEdits.test.ts`
- `frontend/src/features/patchSets/ui/PatchSetReviewBody.tsx`
- `frontend/src/features/patchSets/ui/usePatchSetPreview.ts`
- `frontend/src/features/pipelines/hooks/usePipelineDetailPage.keys.test.tsx`
- `frontend/src/features/pipelines/hooks/usePipelineDetailSaveWiring.ts`
- `frontend/src/features/pipelines/hooks/usePipelineDraft.staleExits.test.tsx`
- `frontend/src/features/pipelines/hooks/usePipelineDraft.ts`
- `frontend/src/features/pipelines/hooks/usePipelineDraftSave.outsideChange.test.tsx`
- `frontend/src/features/pipelines/hooks/usePipelineDraftUndo.sessionEpoch.test.tsx`
- `frontend/src/features/pipelines/hooks/useSavedOutputRows.refresh.test.tsx`
- `frontend/src/features/pipelines/state/outputsSlice.ts`
- `frontend/src/features/pipelines/state/pipelinesSlice.exports.test.ts`
- `frontend/src/features/pipelines/state/pipelinesSlice.test.ts`
- `frontend/src/features/pipelines/test/PipelineDetailPageFixtures.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.createPlacement.createdIdDelta.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.createPlacement.differentGaps.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.createPlacement.immediateInsert.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.createPlacement.inFlightDuplicate.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.createPlacement.sameGap.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.createPlacement.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.creatingStep.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.deepLink.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.draftCreate.enableToggle.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.draftCreate.inlineError.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.draftCreate.saveDuringCreate.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.draftCreate.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.outputSwap.test.tsx`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.shapeReparent.test.tsx`
- `frontend/src/features/pipelines/ui/pipelineSpineTestKit.tsx`
- `frontend/src/features/proposals/ui/ReviewDetails.chevron.test.tsx`
- `frontend/src/features/proposals/ui/ReviewDetails.css`
- `frontend/src/features/proposals/ui/ReviewDetails.tsx`
- `frontend/src/shared/chrome/BottomNav.test.tsx`
- `frontend/src/shared/chrome/pickerEmptyState.test.tsx`
- `frontend/src/shared/chrome/sections.devOnly.test.ts`
- `frontend/src/shared/chrome/sections.test.ts`
- `frontend/src/shared/chrome/sections.ts`
- `frontend/src/shared/resourceNames/summaryFormat.nested.test.ts`
- `frontend/src/test/renderWithStore.tsx`
- `scripts/check-schema-drift/panel-types.mjs`
- `scripts/check-schema-drift/paths.mjs`
- `shared-test-fixtures/assistant-proposal-outcomes/apply-200.json`
- `shared-test-fixtures/assistant-proposal-outcomes/conflict-outcome.json`
- `shared-test-fixtures/assistant-proposal-outcomes/conflict-replaced.json`
- `shared-test-fixtures/assistant-proposal-outcomes/conversation-outcomes.json`
