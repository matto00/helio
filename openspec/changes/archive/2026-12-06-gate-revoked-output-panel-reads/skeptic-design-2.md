## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 74500902eeabe44a9c37c364fdc9b545434f459a (change dir untracked; artifacts read from the worktree).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`.
- Owner rulings: `.concertino/runs/HEL-1863/events.jsonl` line 5, `escalation.answered`, id `HEL-1863-1796589911895-79079a`,
  `sub_answers ["a-read-time-gate","editor-only","include-pipeline-check"]`, `answer_source: human`. Proposal, D1/D2,
  spec requirement 1 and tasks C1-C3 implement them. Not re-litigated.
- Round-1 CR1 (writes ignore the marker): addressed. D3, spec ("ignored on every panel write ... never persisted"),
  task 1.9 and 4.5 now agree. Re-checked `PanelProtocol.scala:253` (`createPanelRequestFormat` = `jsonFormat5`) and the
  update/batch readers at :268-302 (named keys only). `PanelResponse` is `jsonFormat12`; a 13th field fits.
- Round-1 CR2a (marker survives writes): addressed in D4 / task 2.4. `replacePanelFromServer`
  (`panelsSliceState.ts:90-95`) is the single replace point for every write fulfilment in `panelsLifecycleCases.ts:72-122`
  incl. `updatePanelsBatch`. Rebind is `patchPanelOutputId` (`panelService.ts:61`, `config.outputId`), so "outputId
  unchanged" is checkable via `config.outputId`.
- Round-1 CR2b (`feedingOutputIds`): addressed (D4, task 2.5).
- Round-1 CR2c (detail/fullscreen): addressed (D4, task 2.6).
- Round-1 CR2d (where to branch): NOT correctly addressed, see CR1 below.
- Round-1 CR3a/3b (anonymous public viewer, public+revoke case, NULL-grant mutation, re-stated non-BYPASSRLS purpose,
  `withUserContext(caller)` mutation): addressed in D5, spec scenario "A public dashboard does not keep...", tasks 4.1-4.3, C8.
- Backend paths: `PublicPanelOutputResolver.scala:29,48` (`resolvePanelOutput`, `panelIdsByOutput` used by
  `PublicPanelInsightResolver.scala:27`) exist as cited; `DashboardChangesRepository.dataQuery` joins
  `panels.output_id -> outputs` in system context, so adding the D1 predicate keeps it one query. D1's SQL now names the
  `dashboards d` row. No backend objection.
- Client data-hook ownership (the basis of CR1): `PanelCard.tsx:113-152` calls `useOutputRetention(outputId)`,
  `usePanelData(panel, ...)` (the sole desktop call site per its own comment), `useInsightChrome`, `usePanelCardInspect`
  (-> `useOutputMeta`, `usePanelCardInspect.ts:38`), `useDataInvalid` and `usePanelStatus`, all unconditionally at the
  top of the component. The phone stack has its own owner: `MobilePanelStack.tsx:67-74` `MobileStackPanelBody` calls
  `useOutputRetention` + `usePanelData`. The public viewer mounts `PublicPanelBody` from two places:
  `PublicPanelGrid.tsx` and `PublicDashboardViewerPage.tsx:147` (stack list, alongside `PublicPanelTitleRow`).
  `PanelCard` is rendered by `DesktopPanelGrid.tsx:236`.

### Verdict: REFUTE

### Change Requests

1. **D4's branch point is wrong and misses an entry point.** D4 says to branch "in the PARENT before `PanelCardBody` /
   `PublicPanelBody` mounts (both call their data hooks unconditionally)". On desktop the parent of `PanelCardBody` is
   `PanelCard`, and `PanelCard` itself owns the data hooks (`usePanelData`, `useOutputRetention`, `useDataInvalid`,
   `usePanelStatus`, `usePanelCardInspect`/`useOutputMeta`, `PanelCard.tsx:113-152`). An early return inside `PanelCard`
   after those hooks still fires the requests, and one before them breaks the rules of hooks. Revise D4 to state:
   a. the branch sits ABOVE every data-hook owner: in `DesktopPanelGrid` (instead of `<PanelCard>`, or a thin wrapper that
      picks `PanelCard` vs the removed card), in `MobilePanelStack` (instead of `MobileStackPanelBody`), and for the public
      viewer at both `PublicPanelGrid` and `PublicDashboardViewerPage.tsx:147` (or inside a hook-free wrapper they both use);
   b. how the removed card keeps what owners/editors need without mounting `PanelCard`: the grid drag handle
      (`onMouseDown`), title, and the delete and rebind actions D4 promises ("Existing panel menu ... stays available"),
      e.g. by reusing `PanelCardHeader` with a hook-free prop set, or by stating which actions are dropped (an escalation
      under C7 if that changes the promised affordance);
   c. add the phone stack (`MobilePanelStack`) and the public stack list to task 4.5's "no data request" list (currently
      card, `useDashboardMeta`, detail, fullscreen) and to the spec's entry-point list ("the panel card, dashboard-level
      meta fetchers, the detail view and fullscreen"), and add the public title row (`PublicPanelTitleRow`) if it reads
      anything for the panel.

### Non-blocking notes

- The panel edit modal's `OutputControlsEditor` calls `useOutputMeta(panel.config.outputId)` (`OutputControlsEditor.tsx:38`);
  if "edit binding" opens that editor for a removed panel it issues an output-meta request. Worth naming next to rebind.
- The dashboard owner reads panels in `output` scope (`panelReadScope.ts:25-33`, `/api/outputs/*`), not through the
  gated panel routes, so on the owner's client the list marker (not the server gate) is what stops the reads; if the owner
  also holds a pipeline grant on the creator's pipeline, `/api/outputs/:id/*` still serves them by their own caller rule.
  Consistent with C4; worth one sentence in Risks so the evaluator does not treat it as a missed path.
- Carried from round 1: the viewer copy discloses a grant change; left to the final gate.
