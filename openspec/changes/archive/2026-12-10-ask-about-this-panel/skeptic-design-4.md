## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f` (planning artifacts untracked in the change dir). Cold review:
I checked every claim against the code and did not rely on earlier reports' narratives. Read-only. No servers, sbt, jest
or Playwright were run.

### What I verified (with evidence)

**Premise (D1: a new route, not the Output route).**
- `AskAccess.gate` for `OutputScope` is `pipelineGrant` -> `OutputReadAccess.readablePipelineId`
  (`AskAccess.scala:34-35,61-62`). For `DashboardScope` it is `accessChecker.requireAccess("dashboard", ...)` (`:32-33`).
  A dashboard-only grantee therefore gets 404 from the Output route. AC3 rules out reusing it, so the new route is
  justified. Task 1.1 turns this into a red probe.
- The board route has a real non-web caller: helio-mcp `ask_dashboard` (`helio-mcp/src/tools/askHandlers.ts:2`,
  `helioApi.insight.test.ts:55`). Keeping it, as the Non-Goals say, is correct.

**Backend design (D2-D5) against the code.**
- `resolve` for the dashboard already builds `ScopeSnapshot` from `findAllByDashboardId(..., accessAlreadyGranted = true)`
  plus `outputRepo.liveOutputIds` (`AskAccess.scala:45-55`). A panel branch that filters this to one `OutputPanel` with
  `panelId` gives exactly the one-Output, one-panel snapshot D2 describes. Because `snapshot.panels` holds only the
  asked panel, `AskReads.dashboardRows` (`AskReads.scala:30-52`) gates a filter to that panel's controls alone. The
  "Filter through one of several panels" scenario is sound.
- `AskToolExecutor` re-resolves on every call (`withOutput` and `listOutputs`, `:63-97`). Its `rows` match on
  `AskScope` (`:100-103`) must gain a `PanelScope -> dashboardRows` case. `AskScope` is a sealed trait, so the compiler
  forces every match site (`AskAccess.gate`, `resolve`, `AskToolExecutor.rows`) to handle the new case.
- D2 puts the panel qualification inside `gate`. `AskRoutes.askRoute` calls only `access.gate` before the 503 check,
  body validation, tier check and charge (`AskRoutes.scala:38-70`). So a non-Output, foreign, unknown or removed panel
  is a 404 before any charge or model call, which matches the ask-your-data "Panel that does not qualify" scenario.
- Route mounting: `PublicDashboardRoutes` uses `pathPrefix("dashboards"/Segment/"panels")` with named sub-prefixes
  (rows, filter-capabilities, distinct-values, output-meta, history, insight, form-schema, provenance) and no catch-all
  (`PublicDashboardRoutes.scala:71-260`). `POST .../panels/:pid/ask` is rejected there and falls through to
  `AskRoutes` on the authenticated tree (`ApiRoutesTree.scala:140,332`). An unauthenticated caller gets 401.
- `OutputPanel.outputId` is optional (`p.outputId.isDefined` at `AskAccess.scala:48`). The other panel kinds (Text,
  Markdown, Image, Divider, Form; `domain/panels/*`) are excluded by construction (D3).
- Billing and tier (D5) reuse the same `askRoute`, so `chatAccess.guard` and `checkConverseCap` are shared code, not
  copies.

**Frontend design (D6) against the code.**
- Client `AskScope` is `{kind:"dashboard"|"output", id}` (`types/ask.ts:3`). The board-kind sites the design lists are
  all of them: `askService.ts:56,66`, `useAsk.ts:46`, `useAskPin.ts:28,55`, `AskAnswerCard.tsx:53` (and its
  `insightPanelId`, `source` and pinned copy), and `AskDrawer.tsx:56`.
- D6 calls for a scope key of `panel:<dashboardId>:<panelId>`. Today the key is `${scope.kind}:${scope.id}`
  (`AskPanel.tsx:25`, `useAsk.ts:18`), which would not include `panelId`. The design names the right key, and task 1.4
  has a red test for "a different panel clears the question".
- `PanelCardHeader` menus (`:76-99`) match D6's baseline orders: owner/editor Rename, Customize, Duplicate, [Inspect],
  Delete; viewer View details, [Inspect]; removed Rename, [Bind], Delete. `ActionsMenu` takes only
  `label/items/align` (`ActionsMenu.tsx:54-64`), so the per-panel focus selector needs a prop or a wrapper, as D6 says.
- `MobilePanelStack` has no ⋮ menu. A tap opens `PanelDetailModal` (`:371,386`). Removed panels go to
  `RemovedPanelStackItem` and never open the modal (`:355`). The detail modal's view-mode `headerActions` exist
  (`PanelDetailModal.tsx:219-236`), so the phone entry point there is real.
- The E-to-edit stacking hazard is real: a document-level keydown listener excludes only input, textarea and select
  elements (`usePanelDetailEditState.ts:96-112`). `getTopOpenModal` exists (`shared/ui/modalDialogRegistry.ts:40`). The
  planned fix and its red test are well-founded.
- In `CommandBar` the kebab already renders only when `dashboardActionItems.length > 0` (`:267`). Removing the Ask item
  therefore hides a viewer's now-empty kebab, which matches task 4.4's statement.
- Isolated unit tests (`PanelCardHeader.roles.test.tsx:44-60`, `removedPanel.mountSites.test.tsx`) render without the
  new provider. Under D6's "`useOpenPanelAsk()` returns null without a provider" rule, their exact-menu assertions do
  not change.

**Spec deltas and binding docs.**
- The MODIFIED requirement headers match the main specs exactly: ask-ui (Ask surfaces, Pin as insight, Keyboard and
  focus, Ask on a shared dashboard, Question resets...), ask-your-data (Ask routes and access, Scope re-checked on every
  tool call) and dashboard-grantee-access (Grantees can ask about a shared dashboard, main `:255`).
- I grepped `openspec/specs/*/spec.md` for the dashboard-level ask. It is required only at `ask-ui` `:8-27,85-137` and
  `dashboard-grantee-access:255-264`, and every one of those is modified by a delta. `dashboard-meta-row/spec.md:48`
  does not list Ask, so it needs no change. The `dashboard-grantee-access` viewer read-only requirement (`:55-67`) does
  not list menu items.
- `DESIGN.md:1140-1148` (the meta-row Ask button and the "Ask about this dashboard" overflow item) is covered by task
  6.2. `DESIGN.md:1353` ("HEL-1746's ask drawer passes `md`") stays true. `MISTAKES.md`, `CONTRIBUTING.md` and `docs/`
  have no dashboard-ask requirement.
- Every in-repo reference to "Ask about this dashboard" or `onOpenAsk` (grep, excluding archive) is in DESIGN.md, a
  spec that is modified, or a file the tasks or D8 list: App.tsx, CommandBar(+test), the six DashboardMetaRow and
  DashboardFreshness tests, AskDrawer(+test), and the e2e files `hel1746-*`, `hel1773-...-editor-owner-stranger`,
  `hel1781`, `support/hel1746-ask-ui.ts` and `support/modalScrollExtent/cases.ts`. `fakeAsk`'s regex
  `/\/api\/(dashboards|outputs)\/[^/]+\/ask$/` (`askFixtures.ts:85`) does not match the panel path. D8 flags this.

**Ticket ACs against the tasks.** AC1 is covered by 4.3, 4.3a, 4.4, 1.4 and 5.x. AC2 by 1.2 (scope is one Output, and
a foreign id gets an error result). AC3 by 1.2, 1.3 and D5. AC4 by 3.1, 3.2, 5.0 and 5.1. The driver constraints are
covered: non-Output panels get no item (D3, 1.4), both themes at desktop and 390 px (5.2), and red-first (1.5). I found
no placeholders or TBDs that block implementation, and no contradiction between the proposal, design, tasks and
deltas.

### Verdict: CONFIRM

### Non-blocking notes

1. **One e2e enumeration gap. Fold it into the executor brief.** `e2e/hel1773-viewer-grantee-dashboard-viewer-read-only.spec.ts:309`
   asserts `panelMenuItems(viewer.page, OUTPUT_TITLE)` equals `["View details"]` for an Output panel in the running app,
   where the provider is mounted. After this change the viewer menu is `View details, [Inspect], Ask about this panel`,
   so this spec goes red. D8 lists only the `hel1773-...-editor-owner-stranger` sibling. D8's grep rule is keyed on the
   toolbar string, so it will not find this one. Task 5.0 should add the file, flipping the assertion to include
   "Ask about this panel".
2. D6 says grantee citation provenance "now always finds the asked panel". `AskAnswerCard` keys on the *first loaded*
   panel that binds the cited Output (`AskAnswerCard.tsx:61-68`). With two panels bound to the same Output, that can be
   a different panel. Provenance through either panel is correct, so behaviour is fine, but the sentence is slightly
   inaccurate.
3. D7 moves every `AskSeamSpec` fixture to the panel route. The board route (helio-mcp's) shares `askRoute`, and
   `AskRoutesSpec` keeps its route-level coverage. Still, consider keeping one board-route 200 equality check in the
   seam spec so a future divergence between the two paths is caught.
