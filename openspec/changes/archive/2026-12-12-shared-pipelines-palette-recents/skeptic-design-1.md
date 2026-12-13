## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD dac1cf6760a16f95ead73d914a59fab989437c9c (worktree == main tip; planning artifacts uncommitted).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ... branch=feature/shared-pipelines-palette-recents/HEL-2094`.
- Owner ruling: Linear `get_issue HEL-2094` shows only the original description (status In Progress). My tools
  cannot read comments, so I **could not verify** the driver-relayed ruling. It is recorded in ticket.md as relayed and
  stays a claim. The design follows it faithfully; whether it was really made is for the orchestrator/driver to settle.
- Design's "current readers" inventory matches the live tree:
  - `useResourceSearchActions.ts:138`, `useRecentPaletteActions.ts:75`, `RecentVisitsRouteObserver.tsx:42`,
    `state/recentVisitsListeners.ts:125` all read `selectOwnedPipelines` (grep).
  - `useRecentPaletteActions.resolveTitle` prefers the persisted `entry.title` (confirmed).
  - `fetchPipelines` `condition` refuses once `succeeded` (`pipelinesThunks.ts:79-82`), and `useResourceIndexing`
    dispatches only on idle/failed, so a revoke mid-session would never be seen today. The premise for D2 holds.
  - `getPipelines()` already sends `include=shared` (`pipelineService.ts:38-39`). `isSharedPipeline` is the fail-closed
    rule (`pipelineListAccess.ts:25`). The phone picker marks shared pipelines `subtitle: "Shared"`
    (`usePickerSelection.ts:147`).
  - Palette option is a `<button>` whose subtitle `<span>` is a descendant (`CommandPalette.tsx:360-364`), so the
    accessible name already includes "Shared". D5's hedge is fine.
  - The palette's only pipeline command is create (`CreateCommandActions.tsx:59`). No rename/delete/share/schedule
    command exists, so 4.7 is a pin, not a build.
- Scope vs AC: both ACs are covered (marker -> 3.4/3.5/3.7; re-check and revoke drop, including pre-revoke recents ->
  D2/D3/D4, 4.5/4.6, 6.1). No backend change is needed (server re-checks per request, HEL-2077). No contract delta is
  needed (client-only; the spec delta updates `pipeline-grantee-list`).
- The D3 trade-off (owned pipeline recents stop rendering instantly from the persisted title) is stated openly and
  its reasoning holds: the client cannot tell owned from shared without the live list.

### Verdict: REFUTE

Two concrete defects in the plan. Both are cheap to fix now and expensive to discover mid-execution.

### Change Requests

1. **D2 contradicts itself and task 4.1 on the create-during-refresh race.** D2 says `refreshPipelineList.fulfilled`
   "replaces `items` wholesale like `fetchPipelines.fulfilled`, preserving the HEL-1119/F-104 push-or-replace
   guarantee (a pipeline created after the request started stays)". The design's Risks section repeats it ("wholesale
   replace keeps the HEL-1119 merge"). That is false. HEL-1119 (`pipelinesSlice.ts:253-267`) only covers the order
   *list-replace then create.fulfilled*: the create reducer pushes-or-replaces afterwards. Take the other order: the
   refresh GET reads before the create commits, `createPipeline.fulfilled` lands, then the refresh's wholesale replace
   lands. That erases the new pipeline from `items`. D4 also prunes on `refreshPipelineList.fulfilled`, so its
   recent-visit entry is deleted from storage too. The mirror case does the same: a `deletePipeline.fulfilled` during
   the refresh is resurrected by a stale payload. Today `fetchPipelines` runs about once per session, so this was
   theoretical. Under D2 it runs on every palette open, and the palette's own "New pipeline" action starts from an
   open palette. Task 4.1 ("a pipeline created mid-refresh survives") will be red against the design as written, and
   the implementer would have to invent the merge rule. Required: specify the reconcile rule in D2. For example, the
   slice records ids created or deleted after the refresh's `pending` (by `requestId`). On fulfilled, created ids are
   kept and deleted ids are dropped. The prune listener uses the reconciled `items`, not the raw payload. Add the
   deleted-during-refresh case to 4.1, and add a 4.6 case that the prune never removes a pipeline created during the
   refresh.

2. **The plan omits existing tests that pin the behaviour this change deliberately reverses.** Tasks must name them
   and state the replacement assertion, so the rewrite is reviewed as a decision and not passed off as "a fixture
   changed to make tests pass":
   - `frontend/src/features/commandPalette/sharedPipelineReaders.test.tsx`: all four tests (lines 80, 105, 117, 134)
     assert the palette readers stay owned-only. This is the exact inverse of the new requirement. Replace, don't
     delete. The file's header comment (lines 1-2) must change too.
   - `frontend/src/features/commandPalette/ui/CommandPalette.recent.test.tsx:244` ("renders all three kinds on / with
     NO slice loaded (skeptic-final-1.md CR1)") asserts a pipeline row "My Pipeline" renders from the persisted title
     with the pipelines slice unloaded, and `getPipelines` is mocked to reject (`CommandPaletteMockFactories`). Under
     D3 that row will not render. The test is a prior skeptic's regression guard. The plan must say how it changes:
     dashboard and source still render from the persisted title, and the pipeline row renders only after the open's
     read lands.
   - Also check `RecentVisitsRouteObserver.test.tsx` and `state/recentVisitsListeners.test.ts` for owned-only
     pipeline assertions, and list any hit.
   Add these as explicit tasks (inside group 4) and include them in the red run (1.1).

### Non-blocking notes

- tasks.md 1.1 cites "groups 4-5" but there is no group 5. Section numbering jumps 4 -> 6. The `## Standing
  Constraints` heading is empty.
- 4.3 says "each open edge issues exactly one refresh request". On the first open with status idle/failed, D2 sends
  two GETs (`fetchPipelines` plus refresh). State that the test counts the refresh thunk, or have the refresh alone
  cover idle (it would also need to set `status` then, which D2 forbids). Either way, say which.
- D2 should state that `refreshPipelineList.pending` sets `paletteReadFresh = false` and `paletteReadId`. "True only
  when THAT request fulfilled" implies it, but put it in words for the implementer.
- Owner ruling unverified (comments not readable from this role). See above.
