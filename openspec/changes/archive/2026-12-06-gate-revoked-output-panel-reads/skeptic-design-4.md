## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 74500902eeabe44a9c37c364fdc9b545434f459a (the change dir is untracked; I read the artifacts from the worktree).

### What I verified (with evidence)

- Spawn-cwd guard printed `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`. I read the lane constraints. I read no .env file, started no servers and ran no env dumps.
- I read ticket.md, proposal.md, design.md, spec.md, tasks.md, premise-validation.md and skeptic-design-3.md.
- **Owner rulings.** The rulings are covered as follows:
  - Read-time gate: D1/D2.
  - Editor-only dashboard standing, with viewer and public grants excluded: D1's `role='editor'` and `grantee_id = o.owner_id` predicates, and spec requirement 1.
  - Pipeline clause: D1.
  - Caller rules unchanged: C4.
  - No ids added: C5 and D3.
  - No migration: C1 and the Migration Plan.
  - Re-grant restores: the spec scenario.
  - Owner, viewer and share states: D4 copy and spec requirement 4.
- **Round-3 CR1 (rebind consistency) is addressed.**
  - D4 now states that `PanelDetailModal` never mounts for a removed panel. It adds a hook-free guard above `usePanelDetailData` at the modal entry, which also covers the `MobilePanelStack` mount.
  - Rebind mounts `OutputPicker mode="swap" swapPanelId` directly. I checked `OutputPicker.tsx:129-134`: swap dispatches `swapPanelOutput`. That thunk (`panelThunks.ts:133-150`) PATCHes `outputId` and then re-runs `fetchPanels`, so the list becomes authoritative and the marker drops.
  - Task 2.3b and task 4.5 ("owner rebind from the card makes no request for the old Output and then renders the live card") match.
- **D4's owner-only rebind is consistent with the owner ruling.**
  - The ruling grants the owner "delete or rebind" and gives viewers "the same with no rows". It does not extend rebind to editors.
  - Today swap exists only when `canUseOutputRoutes = scope.kind === "output"` (`PanelDetailModal.tsx:85,308`). `output` scope is owner-only (`panelReadScope.test.tsx`: owner -> output, editor/viewer -> panel).
  - D4 gives the owner both actions and gives editors Rename and Delete, which they already have. Editor copy omits the rebind sentence. No new capability is invented, and C7 covers escalation for anything further.
- **Round-3 CR2 (header props) is addressed.**
  - D4 and task 2.3 name a new optional `PanelCardHeader` `removed` prop. It suppresses Fullscreen (today gated on `isFullscreenEligible`, `PanelCardHeader.tsx:164`), Refresh and inspect. The menu is Rename and Delete, plus Bind for the owner only. A viewer gets no menu.
  - Duplicate and Customize are explicitly not offered, and the removed card wires no `onCardClick` or `handleDetail`.
  - Task 4.5 asserts no Fullscreen button and no detail-opening item for editor and viewer.
- **Round-3 non-blocking notes are folded in.** The phone stack shows the title row only. The modal guard covers `MobilePanelStack.tsx`'s modal mount.
- **Backend coverage, independent re-check.**
  - I grepped `findByIdInternal|findByIdsInternal` and the Output `*Internal` reads across `backend/src/main/scala`. The panel-bound Output reads are the ones D2 lists. The other hits are pipeline/patch-set/insight-render/run paths keyed by pipeline, not by dashboard panel.
  - `DashboardPanelStatusService.scala:56-57` and `AskAccess.scala:62` are in D2.
  - `OutputReadAccess` is caller-based (pipeline owner or grantee via `findSummaryById`). That supports the design's risk note that the owner's `output`-scope reads are not an ungated path.
- **Referenced client files exist.** I checked:
  - `DesktopPanelGrid.tsx`, `MobilePanelStack.tsx`, `PublicPanelGrid.tsx`, `PublicDashboardViewerPage.tsx`, `PublicPanelTitleRow`, `PanelCardHeader.tsx`
  - `feedingOutputIds` (`dashboardMeta.ts:36`, used by `useDashboardMeta`, `DashboardRefreshLine` and `usePipelineFedFlagSync`)
  - `replacePanelFromServer` (`panelsSliceState.ts:90`)
  - `useCanEditPanels`
- **No placeholders or contradictions found.**
  - Every spec requirement has a task: group 1 for backend, group 2 for client, group 4 for proof.
  - Each AC is traced: (a) read-time gate plus the "access removed" state; (c) revoke followed by owner and share-link reads (tasks 4.1 and 4.6). AC (b) is declined by the owner ruling.

### Verdict: CONFIRM

### Non-blocking notes

- D4 says to use "the shared status/empty-state component per DESIGN.md (`shared-status-message`)". DESIGN.md names the components `StatusMessage` and `EmptyState` (DESIGN.md:580,595). The executor should use one of those, not search for a `shared-status-message` component.
- `usePipelineFedFlagSync.ts` also calls `feedingOutputIds`. D4's "skip removed panels in `feedingOutputIds`" covers it automatically. The final gate should confirm that the refresh line's "pipeline-fed" flag behaves sensibly when every Output panel is removed.
- Carried from earlier rounds: the viewer copy discloses that a grant changed. This is within the ruling and is left to the final gate.
