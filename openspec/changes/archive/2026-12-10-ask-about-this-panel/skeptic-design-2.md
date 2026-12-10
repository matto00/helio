## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f`. The planning artifacts are uncommitted in the change dir.
This was a read-only review: no servers, sbt, jest or Playwright were run.

### What I verified (with evidence)

- **Round-1 CRs addressed.** D6 now names the phone surface, which is a button in `PanelDetailModal`'s view-mode
  header. It also names one shell-owned opener, `PanelAskContext` plus `useOpenPanelAsk()` returning `null` without a
  provider, with the `{open, dashboardId, panelId, restoreFocusSelector}` state held in `App.tsx`. Round-1 notes are
  addressed too: the story-composite exclusion is stated, the menu orders are listed per case, and the `AskRoutes`
  doc comment is planned.
- **D1 premise (Output route needs a pipeline grant).** `AskAccess.gate` sends `OutputScope` through
  `OutputReadAccess.readablePipelineId`, and `DashboardScope` through `accessChecker.requireAccess("dashboard", ...)`
  with "Dashboard not found". Confirmed.
- **D2 is feasible.** `AskAccess.resolve` for `DashboardScope` already builds `ScopedOutput(oid, panels)` from
  `findAllByDashboardId(..., accessAlreadyGranted = true)` plus `liveOutputIds`, so filtering it down to one panel is a
  small change. `AskToolExecutor.rows` matches on scope at line 100. `withOutput` and `listOutputs` re-resolve on every
  call. `IdParsing.PanelIdSegment` exists. `PublicDashboardRoutes` only matches `get` under
  `dashboards/<id>/panels/<id>/<suffix>`, so a POST to `.../panels/:panelId/ask` is not shadowed.
- **The context reaches both entries, and the public viewer is outside it.** In `AppRoutes.tsx:104`, the public viewer
  `/dashboards/:dashboardId/panels` is a top-level route outside `ProtectedRoute`/`AppShell`. It renders
  `PublicPanelGrid`/`PublicPanelBody` and never renders `PanelCardHeader` or `PanelDetailModal`. `PanelList`
  (`AppRoutes.tsx:119`, and via `DashboardRoute`) renders under `AppShell`'s `<Outlet/>` (`App.tsx:213`).
  `PanelCardHeader` is rendered from `PanelCard` inside `DesktopPanelGrid`. `PanelDetailModal` is rendered from
  `DesktopPanelGrid.tsx:321` and `MobilePanelStack.tsx:386`, all inside the Outlet. A provider wrapped around the Outlet
  reaches both. The null-without-provider exclusion is sound.
- **D6 menu orders** match today's `PanelCardHeader.tsx` `menuItems` branches (removed, editor, viewer), with Ask
  inserted before Delete or after Inspect. `ActionsMenu` takes no data-attribute prop today
  (`ActionsMenuProps = {label, items, align}`). The design allows a prop or a wrapper. That is acceptable.
- **Stacking a BottomSheet above the detail Modal (native dialog).** Checked against `shared/ui/Modal.tsx`,
  `shared/motion/BottomSheet.tsx` and `shared/ui/modalDialogRegistry.ts`:
  - Both go through `Modal`'s single `showModal()` site. A second `showModal()` on a dialog outside the first modal is
    legal and puts it on top of the top layer. The registry (`open[]`, `getTopOpenModal`) is a stack, so the toast
    portal follows the top dialog.
  - Escape fires `cancel` only on the topmost modal dialog. `Modal` intercepts it per dialog, so only the ask sheet
    closes.
  - Focus return: the ask `Modal` captures `document.activeElement` (the "Ask about this panel" button, which is
    outside the ask dialog) on open. It closes and then calls `focus()`. The detail dialog is then the top modal again,
    so the button is not inert. This works.
  - No body scroll-lock or manual `inert` logic exists. I grepped `frontend/src` for scroll-lock, `overflow = "hidden"`
    and `inert`. The only hits are `Crossfade`'s own inert, comments, and `CommandBar`'s sheet trigger.
  - Backdrop clicks and `useSheetSwipe` are scoped to their own dialog element. `ActionsMenu` portals into the closest
    `dialog[open]`.
  - **One real hazard, found (CR3):** a document-level keydown listener in the detail modal assumes it owns focus.
- **Frontend scope plumbing (CR2).** Several behaviours are keyed on `scope.kind === "dashboard"`, and the design calls
  them "unchanged".
- **e2e enumeration (CR1).** `grep -rln "Ask about this dashboard" e2e` shows more consumers than tasks 5.1 and D8
  name.
- **Placeholders, contradictions, scope.** I found no TODO or TBD. AC1 maps to 1.4, 4.3, 4.3a and 4.4. AC2 maps to 1.2.
  AC3 maps to 1.2 and D5. AC4 maps to 3.1 and 5.1, but 5.1 is incomplete (CR1). The HEL-2032 items,
  SourceDetailPanel and warning CSS are untouched.

### Verdict: REFUTE

### Change Requests

1. **Task 5.1 and D8 leave out e2e files that the toolbar removal breaks (AC4: "the ask e2e specs are updated, and
   they pass").** Grep evidence, each still driving the removed control:
   - `e2e/hel1781-ask-shared-dashboard.spec.ts:116,121,124` (the grantee ask and provenance spec, 321 lines)
   - `e2e/hel1773-viewer-grantee-dashboard-editor-owner-stranger.spec.ts:257,347` (these assert the toolbar button is
     visible for editor and owner; they must flip to its absence, and the panel item must be asserted instead)
   - `e2e/support/modalScrollExtent/cases.ts:274-277` (a modal scroll-extent case opened from the toolbar button)
   - `e2e/support/hel1746-ask-ui.ts:161-177` (the drawer locator and the open helpers)
   - `e2e/hel1746-ask-ui-output-sheet-and-narrow.spec.ts:42-46`. This one definitely touches the entry, so "adjust if
     it touches" must become "rewrite".

   In addition, `e2e/support/askFixtures.ts:84` `fakeAsk` matches `/\/api\/(dashboards|outputs)\/[^/]+\/ask$/`, which
   does NOT match `/api/dashboards/:id/panels/:panelId/ask`. Unchanged, every faked panel ask would fall through to the
   keyless backend's `503`. Name every one of these files in task 5.1 and say what each must assert after the change.

2. **D6 says "Grantee citation provenance: unchanged logic", but that logic is gated on `scope.kind === "dashboard"`.
   With a new `kind: "panel"` it would silently switch off.** The sites:
   - `features/ask/ui/AskAnswerCard.tsx:53`: `perPanel = scope.kind === "dashboard" && !selectIsDashboardOwner(...)`.
     For a panel scope this is false, so a grantee's chip falls back to `source={{variant: "authenticated"}}`, which is
     `/api/outputs/:id/provenance`. That breaks the ask-ui spec's "Grantee opens a citation's provenance" scenario and
     the no-`/api/outputs/*` invariant. Also `:49` `insightPanelId`, `:77` `dashboardId: scope.id`, and `:103`
     pinnedText.
   - `features/ask/hooks/useAskPin.ts:27-30,55-63`: owner pin placement (`createPanel` on the dashboard) and
     `dashboardOwnerId` exist only for `kind === "dashboard"`.
   - `features/ask/hooks/useAsk.ts:18,46-47` and `ui/AskPanel.tsx:25`: `scopeKey` and the request branch use
     `scope.id`, and the proposed panel variant has no `id`.

   Revise D6 to state, for the panel scope: grantee per-panel provenance stays on (keyed on `dashboardId`); whether an
   owner's pin from a panel ask still places a new panel on the dashboard, and with which "Pinned..." copy (decide it;
   today's `hel1746-ask-ui-dashboard-drawer.spec.ts:53` asserts "real pin placed"); and the scope key. Add red unit
   tests for these in task 1.4: the grantee chip uses the public per-panel provenance source, and owner pin placement
   follows the decided rule.

3. **Stacking defect: `PanelDetailModal`'s E-to-edit shortcut is a `document` keydown listener that assumes focus is
   trapped in the detail dialog (`features/panels/ui/detailModal/usePanelDetailEditState.ts:93-112`; its comment says
   "focus is always trapped inside the open dialog").** With the ask sheet stacked above, pressing `e` or `E` while
   focus is on a non-text control in the ask sheet (Submit, Close, a citation chip, Pin, a cited-Output entry) switches
   the detail modal underneath to edit mode. `PanelDetailModal.tsx:225` then unmounts the view-mode header. The
   "Ask about this panel" button that the ask `Modal` captured for focus return is gone, so on close focus lands on
   `body`. That breaks the ask-ui "Keyboard and focus" requirement. Only `<input>`, `<textarea>` and `<select>` targets
   are excluded today. The design says the stacking "works" and leaves misbehaviour to be found later. Name this hazard
   in D6. Plan the fix, for example: ignore the key unless the event target is inside this modal's dialog, or unless
   that dialog is `getTopOpenModal()`. Add a red test in 1.4: with the ask sheet open above the detail modal, an `e`
   keydown on an ask-sheet button leaves the detail modal in view mode.

### Non-blocking notes

- Task 1.4's "neither entry renders without the provider (public viewer)" is a unit-level proof. The public viewer
  never renders these components anyway (`PublicPanelGrid`). A route-level assertion that `/dashboards/:id/panels` has
  no "Ask about this panel" would be a stronger guard than testing the provider absence alone.
- The `ActionsMenu` focus-return selector: if a wrapper element is used, the selector must target the trigger
  `button` inside it, not the wrapper, which is not focusable.
- `PanelDetailModal` view mode is `size="full"`. At 390 px, check that the extra header button does not crowd the
  title next to `PanelProvenance`, Edit and Close. This is part of the 5.2 screenshot review.
