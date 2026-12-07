## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 74500902eeabe44a9c37c364fdc9b545434f459a (change dir untracked; artifacts read from the worktree).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`.
- Lane constraints read; no .env, no servers, no env dumps.
- Owner rulings (escalation `HEL-1863-1796589911895-79079a`) are implemented by proposal, D1/D2, spec requirement 1 and
  tasks C1-C3. Not re-litigated.
- Backend (spot re-check of rounds 1-2): `findByIdInternal`/`findByIdsInternal` under `api/routes/dashboards`,
  `services/dashboards`, `services/ask` = `PublicPanelOutputResolver.scala:35`, `PublicPanelRowsResolver.scala:62`,
  `PublicPanelListResolver.scala:43,63`, `DashboardPanelStatusService.scala:56-57`, `AskAccess.scala:62`; provenance goes
  through `PublicPanelOutputMetaResolver` (-> `resolvePanelOutput`). Matches D2's list (the `:130` and
  `DashboardLayoutRepairWrite` hits are dashboard rows, not Outputs). No backend objection.
- Round-2 CR1a (branch above every data-hook owner): addressed. D4 now branches in `DesktopPanelGrid` (instead of
  `<PanelCard>`, `DesktopPanelGrid.tsx:236`), `MobilePanelStack`, `PublicPanelGrid` and `PublicDashboardViewerPage`'s stack,
  via one hook-free chooser. Title/delete/detail state already lives in `DesktopPanelGrid` (`title.*`, `detail.*`,
  `:222-253`) so a removed card can take it as props. Drag uses the `.panel-grid-card__handle` selector
  (`DesktopPanelGrid.tsx:211`), which `PanelCardHeader` renders for editors. Round-2 CR1c: addressed (spec entry-point list,
  task 4.5). Round-1/2 non-blocking notes (owner `output` scope, OutputControlsEditor) were folded in.
- Round-2 CR1b (affordances hook-free): `PanelCardHeader.tsx` itself is hook-free apart from `useCanEditPanels` (context),
  so drag, title, rename and delete are achievable. **Rebind and the "no fullscreen/detail actions" prop set are not**, see
  the Change Requests:
  - The only rebind UI is "Swap output" in `OutputPanelSection.tsx:61-81` (mounts `OutputPicker mode="swap"`), rendered
    only inside `PanelDetailModal` edit mode (`PanelDetailModal.tsx:307-316`), and only when
    `canUseOutputRoutes = scope.kind === "output"` (`:85`), i.e. for the dashboard OWNER. An editor today sees
    "Bound to an Output" (`:317-320`, HEL-1773), no rebind.
  - `PanelDetailModal.tsx:78` calls `usePanelDetailData(panel)` unconditionally, which mounts `useOutputMeta(viewOutputId)`
    (`usePanelDetailData.ts:51`) and `usePanelData(panel, ...)` (`:69`). `OutputPanelSection.tsx:17,22` calls
    `useOutputMeta(outputId)` and `listOutputPanels(outputId)` for the bound Output.
  - `OutputPicker` in swap mode reads only the caller's Output list (`useOutputPickerData` -> `listAllOutputs`,
    `fetchPipelines`) and dispatches `swapPanelOutput`; it never reads the currently bound Output. So a hook-free rebind
    path exists, but it is not the one D4 names.
  - `PanelCardHeader.tsx:156` renders Fullscreen whenever `isFullscreenEligible(panel)` (no prop controls it); the editor
    menu (`:69-79`) always lists Rename, Customize (`handleDetail` -> detail modal), Duplicate and Delete; the viewer menu
    (`:80-83`) always lists "View details" (`handleDetail`). "outputId: null" removes only Refresh.

### Verdict: REFUTE

### Change Requests

1. **D4's rebind path contradicts D4's own detail-modal rule and would fetch the removed Output.** D4 says rebind is "the
   existing panel edit flow with its Output picker" where "the edit modal does not mount `OutputControlsEditor`", and in
   the same section that the detail modal's entry is "not offered for a removed panel" and renders the removed state
   "before mounting data hooks". The edit flow IS `PanelDetailModal`: its rebind lives in `OutputPanelSection`, and
   reaching it mounts `usePanelDetailData` (rows + output-meta) and `OutputPanelSection`'s `useOutputMeta` +
   `listOutputPanels`, all for the removed Output; skipping only `OutputControlsEditor` does not prevent those. Revise
   D4, task 2.3b and the spec's "the panel edit view" entry to one consistent rule, e.g.:
   a. `PanelDetailModal` never mounts for a removed panel (chooser/grids do not open it; if reached, a hook-free guard
      above `usePanelDetailData` renders the removed state);
   b. the removed card's own action mounts `OutputPicker mode="swap" swapPanelId={panel.id}` directly (hook-free with
      respect to the bound Output), and the `swapPanelOutput` fulfilment drops the marker per task 2.4;
   c. state WHO gets rebind. Today only the dashboard owner can swap (`canUseOutputRoutes`, HEL-1773); D4/spec promise
      "delete or rebind" to "owner and editors". Either limit rebind to the owner (matching today) and word the editor copy
      accordingly ("Delete the panel." without "or bind it to another Output"), or escalate under C7 before giving editors
      a rebind they do not have today. Do not let the executor decide this silently;
   d. task 4.5: "rebind from the removed card issues no request for the old Output and the next render is the live card".

2. **"Reuse `PanelCardHeader` with a hook-free prop set ... no fullscreen/detail actions" is not expressible with the
   current props.** Fullscreen is gated on `isFullscreenEligible(panel)` (`PanelCardHeader.tsx:156`), not a prop, and the
   menus always contain Customize/Duplicate (editor) or View details (viewer), all wired to handlers that open the
   detail modal or duplicate the panel. Passing no-op handlers ships dead focusable controls; passing the real ones opens
   the modal CR1 forbids. Revise D4 / task 2.3 to name the header change (e.g. an optional `removed`/`menuItems`-style prop
   that suppresses Fullscreen and Refresh and limits the menu to Rename + Delete (+ the CR1b rebind action for whoever
   gets it); the viewer gets no menu or a menu with no data-opening items), state that Duplicate and Customize are not
   offered (duplicating would re-bind another panel to an Output that is not live), and that the removed card does not wire
   `onCardClick`/`handleDetail`. Add a jest assertion that the removed card renders no Fullscreen button and no menu item
   that opens the detail modal, for editor and viewer.

### Non-blocking notes

- The phone stack has no `PanelCardHeader`; say what header the removed card uses there (title only is fine).
- `MobilePanelStack.tsx:289` also mounts `PanelDetailModal`; CR1a's guard covers it if placed in the modal entry.
- Carried: the viewer copy discloses a grant change; left to the final gate.
