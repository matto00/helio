## Standing Constraints

(none yet — the run's driver constraints C1–C14 are restated in every sub-agent brief)

## 1. Probe and red tests (commit red output as .txt before implementation)

- [x] 1.1 Probe: a beta user with ONLY a viewer grant on a dashboard (no pipeline grant) gets `404` from
      `POST /api/outputs/:id/ask` for an Output a panel of that board binds (proves D1). Record in a spec test.
- [x] 1.2 Red backend tests (`AskRoutesSpec`/`AskDataServiceSpec` or a new `AskPanelScopeSpec`): the panel route admits
      owner/editor/viewer grantees (dashboard-only grantee `200`), `404` for stranger, public-grant stranger, non-Output
      panel, panel of another board, unknown panel and removed Output (same body as unknown dashboard); free `403`;
      beta charged once at the server-default weight (including after a corrective retry); `list_board_outputs` lists
      only the asked panel's Output; `get_output_rows` with another panel's Output id is an error result with no rows;
      the filter is gated to the asked panel's controls only; panel removed between hops turns hop 2 into an error;
      pin non-null only for an owner/editor of the pipeline.
- [x] 1.3 Add the panel route to `ExistenceNotLeakedRows`, and one panel-scope case (dashboard-only grantee, non-
      `BYPASSRLS` app pool) to `AskGranteeRlsSpec`.
- [x] 1.4 Red frontend tests: `PanelCardHeader` menu orders exactly per design D6 (owner/editor, viewer, removed) with
      "Ask about this panel" only for a live Output panel; `PanelDetailModal` view mode has the "Ask about this panel"
      button for a live Output panel and not for markdown/image/form/removed panels; neither entry renders without the
      provider (public viewer); the meta row and the command bar have no "Ask about this dashboard"; `askService` posts
      to the panel route; drawer title "Ask about this panel"; focus returns to the panel's ⋮ trigger (selector unique
      per panel id) or to the detail-modal button; scope change (different panel) clears the question; a non-owner's
      citation chip on a panel ask uses the public per-panel provenance source (no `/api/outputs/*`); an owner's pin
      from a panel ask places a panel with today's "Pinned..." copy; with the ask sheet open above the detail modal,
      `e` on an ask-sheet button leaves the detail modal in view mode (and `e` inside the detail modal still edits).
- [x] 1.5 Commit the red runs as `.txt` evidence.

## 2. Backend

- [x] 2.1 `AskScope.PanelScope(dashboardId, panelId)`.
- [x] 2.2 `AskAccess.gate`/`resolve` for the panel scope per design D2 (shared helper with the dashboard branch; the
      dashboard branch's behaviour unchanged).
- [x] 2.3 `AskToolExecutor.rows` reads the panel scope through `reads.dashboardRows`.
- [x] 2.4 `AskPrompts.system` wording (D4).
- [x] 2.5 `AskRoutes`: `path("dashboards" / DashboardIdSegment / "panels" / <panel id segment> / "ask")` through the same
      `askRoute`.
- [x] 2.6 Green: the 1.2/1.3 tests and the existing ask specs (`AskRoutesSpec`, `AskDataServiceSpec`,
      `AskGranteeRlsSpec`, `AskAccessStandingSpec`, `AskSeamSpec`, `InsightSeamSpec`).

## 3. Contract

- [x] 3.1 `AskSeamSpec` drives the panel route for every fixture; regenerate `shared-test-fixtures/ask/*.json` from it
      (`HEL1746_WRITE_FIXTURE=1`) and commit; the committed files must equal the real route's output. Keep one
      board-route 200 equality check in the seam spec (helio-mcp's path) against the same fixture shape.
- [x] 3.2 Update route mentions in `schemas/ask/*` descriptions; `ask.contract.test.ts` green.

## 4. Frontend

- [x] 4.1 Client `AskScope`: replace the board kind with `{kind: "panel", id: dashboardId, panelId}`; rewrite every
      `kind === "dashboard"` site (`AskAnswerCard`, `useAskPin`, `useAsk`, `AskPanel`, `askService`) per design D6;
      `askPanel` replaces `askDashboard`.
- [x] 4.1a `usePanelDetailEditState` `E` shortcut fires only for events inside the detail modal's own dialog.
- [x] 4.2 `PanelAskContext` (provider + `useOpenPanelAsk()` returning `null` without a provider); `App.tsx` owns
      `{open, dashboardId, panelId, restoreFocusSelector}`, provides the context and mounts the one `AskDrawer`;
      `AskDrawer` takes the panel scope and the title "Ask about this panel".
- [x] 4.3 `PanelCardHeader` adds the menu item per design D6 (exact orders; unique per-panel trigger selector for focus
      return).
- [x] 4.3a `PanelDetailModal` view-mode header adds the "Ask about this panel" button (live Output, opener available,
      44 px on phone); the ask sheet stacks above the modal without closing it.
- [x] 4.4 Remove the Ask control/kebab item from `DashboardMetaRow.tsx` and the kebab item from `CommandBar.tsx`;
      update their tests: `DashboardMetaRow.roles.test.tsx`, `DashboardMetaRow.narrowWidth.test.tsx`, every other
      `DashboardMetaRow*`/`DashboardFreshness` test passing the removed `onOpenAsk` prop, `CommandBar.test.tsx`
      (kebab items per role; a phone viewer's kebab, now empty, is not rendered), `AskDrawer.test.tsx`.
- [x] 4.5 lint, typecheck, format, full jest green.

## 5. e2e and UI proof

- [x] 5.0 Update every file listed in design D8's e2e list (`askFixtures.ts` fakeAsk regex, `hel1746-ask-ui.ts`
      helpers, `hel1781-ask-shared-dashboard.spec.ts`, `hel1773-viewer-grantee-dashboard-editor-owner-stranger.spec.ts`,
      `modalScrollExtent/cases.ts`, and `hel1773-viewer-grantee-dashboard-viewer-read-only.spec.ts:309` whose viewer
      Output-panel menu assertion gains "Ask about this panel"); also grep `e2e/` for every `panelMenuItems`/panel-menu
      equality assertion on an Output panel and update it; `grep "Ask about this dashboard" e2e/` leaves only negative
      assertions; a
      public/share view test asserts no "Ask about this panel".
- [x] 5.1 Rewrite `e2e/hel1746-ask-ui-dashboard-drawer.spec.ts`, `...-viewer-free-and-errors.spec.ts` and
      `...-output-sheet-and-narrow.spec.ts` (narrow part) for the ⋮ menu on desktop and the detail
      modal button at 390 px (sheet above the modal, Escape returns focus to the button, toolbar has no dashboard ask);
      the free-tier case needs a board with an Output panel (e.g. a viewer grant on the seeded board), not an empty one;
      split any file past ~400 lines. Run against a keyless backend (C1 exception) on the lane DB.
- [x] 5.2 Running app, both themes, desktop and 390 px: screenshots of the panel ⋮ menu with the item (desktop), the
      detail modal with the button and the ask sheet stacked above it (390 px), the drawer with
      an answer (faked or keyless as the e2e does), a non-Output panel's menu, and the toolbar without the dashboard
      ask. Save in `.concertino/runs/HEL-2031/evidence/`.

## 6. Docs

- [x] 6.1 CLAUDE.md "Key endpoints" ask bullet: add the panel route and note the board route has no web entry (helio-mcp
      `ask_dashboard` uses it).
- [x] 6.2 `DESIGN.md` (~1140-1148): remove the meta row's Ask button and the "below about 680px" "Ask about this
      dashboard" overflow item; document "Ask about this panel" in the panel ⋮ menu (owner/editor: before Delete;
      viewer: after Inspect), the detail-modal header button (also the phone entry), and the focus-return targets.
