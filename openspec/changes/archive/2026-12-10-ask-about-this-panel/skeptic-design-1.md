## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f` (planning artifacts are uncommitted in the change dir).

### What I verified (with evidence)

- **Key claim: the Output route needs a pipeline grant. CONFIRMED.**
  `backend/src/main/scala/com/helio/services/ask/AskAccess.scala` `gate`: `OutputScope` -> `pipelineGrant` ->
  `OutputReadAccess.readablePipelineId`, which releases the pipeline id only when
  `PipelineService.findSummaryById(pipelineId, user)` admits the caller (owner or pipeline grant row). The
  `DashboardScope` branch uses `accessChecker.requireAccess("dashboard", ...)`. A dashboard-only grantee therefore gets
  `404 Output not found` from `/api/outputs/:id/ask`. D1's rejection of the Output route is grounded. Task 1.1's red
  probe is the right proof.
- **Output-route reads would also fail for that grantee.** `AskToolExecutor.rows` routes `OutputScope` to
  `reads.outputRows` -> `OutputService.rows`. D2 sends `PanelScope` through `reads.dashboardRows` (the panel-scoped
  public rows resolver). Consistent.
- **Charge ordering.** `AskRoutes.askRoute`: gate, then 503, then body, then tier, then `checkConverseCap`, then
  `service.ask`. D2 puts the panel-qualification check inside `gate`, so a non-qualifying panel is a `404` before any
  charge. Consistent with the spec's "no model call or charge".
- **One-Output scope.** `AskToolExecutor.withOutput` and `listOutputs` re-run `access.resolve(scope, user)` on every
  call, and `snap.find(id)` rejects any id outside the snapshot. A `PanelScope` snapshot holding one `ScopedOutput` with
  one panel gives AC2's "id outside gets an error". `AskReads.dashboardRows` only tries the panels it is given, so the
  "filter gated to the asked panel's controls only" scenario holds by construction.
- **Pin and history.** `AskPinBuilder.build` requires owner/editor on the cited pipeline. `historyRows` and
  `offersHistoryRows` check `pipelineGrant`. Neither changes. Consistent with D2.
- **Existing callers kept.** `helio-mcp/src/tools/askHandlers.ts` passes through `POST /api/dashboards/:id/ask`
  (`ask_dashboard`), so keeping the board route is justified. `ExistenceNotLeakedRows.scala:145,148` has rows for both
  ask routes, so task 1.3 has an established place to go.
- **Panel kinds.** `domain/panels/` has Text, Markdown, Image, Divider, Form and Output panels. Only `OutputPanel`
  carries `outputId`. D3's `case p: OutputPanel if outputId.isDefined` excludes the rest by construction. The spec lists
  markdown, image and form "and other non-Output panels", which also covers text and divider.
- **Web entry sites.** `DashboardMetaRow.tsx:135,150` and `CommandBar.tsx:97` hold the "Ask about this dashboard"
  entries. `App.tsx:70,269-276` mounts `AskDrawer` with local `ask` state. `PanelCardHeader.tsx` builds `menuItems`
  for three cases: removed, editor and viewer. `PanelCardHeader` is rendered only by `PanelCard` (used only by
  `DesktopPanelGrid`) and `RemovedPanelCard`.
- **Phone width: the design's premise FAILS (see CR1).**
  - `features/panels/ui/grid/PanelGrid.tsx`: `isPhone = width < panelGridConfig.breakpoints.sm` (768). Below that
    width, `MobilePanelStack` renders instead of `DesktopPanelGrid`.
  - `MobilePanelStack.tsx` (comment above `MobileStackPanelBody`) says: "This stack is read-only (no header actions)".
    It renders `PanelCardBody` directly. There is no `PanelCardHeader` and no ⋮ `ActionsMenu`.
  - A tap on a phone card opens `PanelDetailModal`. `grep ActionsMenu features/panels/ui/detailModal/` returns no hits.
  - `App.tsx:160-168`: the phone shell renders `CommandBar` instead of `DashboardMetaRow`, and the `CommandBar` kebab
    item at line 97 is the only phone entry to the ask today.

  So at 390 px (and at any container under 768 px) no panel ⋮ menu exists. Removing the command bar item (task 4.4)
  therefore leaves phone users with no way to ask at all. Yet D8, task 5.1 and task 5.2 say to open Ask "from a
  panel's ⋮ menu (desktop and 390 px)", and the ask-ui spec's "Ask from the dashboard" and "No dashboard-level entry"
  scenarios assume that menu. As written, the plan cannot be implemented at phone width.
- **Story composites (flag-off POC).** `StoryMemberBody.tsx:62` builds each member's own menu (Inspect only), and
  `DesktopPanelGrid` skips `PanelCard` for story members. Gated by `isStoryPanelsEnabled()`, a localStorage flag that
  is off by default, so this does not block the design (see note).
- **Placeholders, contradictions, scope.** I found no TODO or TBD. All four ACs map to tasks: AC1 to 1.4, 4.3 and 4.4;
  AC2 to 1.2; AC3 to 1.2 and D5; AC4 to 3.1 and 5.1. The scope stays out of the HEL-2032 items and avoids
  SourceDetailPanel. A contract delta is planned (spec deltas plus `schemas/ask/*` description updates).

### Verdict: REFUTE

### Change Requests

1. **Plan the phone-width (< 768 px container) entry point. The current plan assumes a panel ⋮ menu that does not exist
   there.** Evidence: `PanelGrid.tsx` (`isPhone` branch), the `MobilePanelStack.tsx` "read-only (no header actions)"
   comment, no `ActionsMenu` under `detailModal/`, and `CommandBar.tsx:97` as the only phone entry today. Revise
   design D6/D8, tasks 4.3/4.4/5.1/5.2, and the ask-ui spec (the "Ask surfaces" requirement and its scenarios, plus
   "Keyboard and focus", where focus returns to "that panel's ⋮ menu trigger"). Name the concrete phone surface and its
   focus-return target. Examples: an "Ask about this panel" action in the phone `PanelDetailModal`, or a ⋮ menu added
   to phone stack cards. Add a red test for it and an e2e assertion at 390 px. If the planner judges that choosing the
   phone surface, or dropping ask on phone, is outside the ticket's authority, raise it as an ESCALATION to the owner
   rather than shipping a silent phone regression. In either case, removing the `CommandBar` item must not leave the
   phone shell with no ask entry unless the owner explicitly rules that.
2. **Specify how a panel menu item opens the shell-mounted drawer.** `AskDrawer` state is local `useState` in
   `App.tsx:69-70`, and it is reached today only through the `onOpenAsk` props of `CommandBar` and `DashboardMetaRow`.
   `PanelCardHeader` sits under `PanelList` -> `PanelGrid` -> `DesktopPanelGrid` -> `PanelCard`. It has no path to that
   state. D6 says "executor's call". Pick one mechanism (for example a small context provided in `App.tsx` with
   `openAsk({dashboardId, panelId, restoreFocusSelector})`, or a drawer mounted beside the grid) and state which
   component owns the `{dashboardId, panelId}` state. The phone surface from CR1 must reach the same opener. Without a
   chosen mechanism, the "one mount, scope keyed on panel" rule and the reset-on-scope-change test in 1.4 are
   ambiguous.

### Non-blocking notes

- Story composites (`StoryMemberBody.tsx:62`, behind the off-by-default `isStoryPanelsEnabled` flag) give member
  Output panels their own ⋮ menu without the new item. Consider adding it there or recording the POC exclusion in D6,
  so AC1's "every Output panel's ⋮ menu" is not read literally against a flag-on run.
- The spec scenario title "Dashboard switch with the drawer mounted" now describes a panel switch. Rename it.
- D6's menu placement wording ("after the View details/Customize group" and then "after Inspect, before Delete") is
  consistent but redundant. List the exact order for each of the three menus (editor and owner, viewer, removed) once.
- The CLAUDE.md doc task (6.1) is right. Also update the `AskRoutes.scala` class doc comment, which lists two routes.
