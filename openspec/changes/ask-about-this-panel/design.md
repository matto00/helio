## Context

HEL-1745 shipped two ask routes: `POST /api/dashboards/:id/ask` (scope = every live Output a panel of the board binds)
and `POST /api/outputs/:id/ask` (scope = one Output). HEL-1746 put the web entry for the board ask in the dashboard
meta row and the command bar kebab, opening `AskDrawer` (mounted in `App.tsx`). The owner now wants the ask in each
panel's ⋮ menu (`PanelCardHeader.tsx`), scoped to that panel's Output.

The ticket's agent note suggests reusing the Output route. Premise check (`.concertino/runs/HEL-2031/evidence/premise-validation.md`):
`AskAccess.gate` for `OutputScope` calls `OutputReadAccess.readablePipelineId`, i.e. it requires a PIPELINE grant. A
dashboard-only grantee (a named viewer/editor on the board, no grant on the pipeline) is admitted by the dashboard ask
but would get `404` from the Output route. AC3 requires the dashboard ask's grantee rule to hold, so the Output route
cannot be reused for the panel menu. The executor SHALL prove this with a red probe (task 1.1) before building.

## Goals / Non-Goals

**Goals:** a panel-scoped ask whose tool scope is exactly one Output via one panel, with the dashboard ask's access,
tier, billing, error and pin rules; the panel ⋮ menu entry; removal of the toolbar's "Ask about this dashboard".

**Non-Goals:** removing the board route (helio-mcp `ask_dashboard` calls it) or the Output route (Output sheet uses it);
the conversation button and "Refine with AI" (HEL-2032); any change to the answer card, citations, pin flow or error copy;
a public/share-token ask.

## Decisions

### D1. A new panel route, not the Output route

`POST /api/dashboards/:dashboardId/panels/:panelId/ask`, body `{question}`, same `200`/`400`/`403`/`404`/`422`/`429`/
`503` bodies as the existing routes, in the same order in `AskRoutes.askRoute` (access, then 503, then body, then tier,
then charge). Alternative rejected: the Output route (locks out dashboard-only grantees, see Context). Alternative
rejected: the board route plus a client-side "focus" hint in the question (the scope would still be the whole board, so
AC2's "an id outside it gets an error" would be false).

### D2. `AskScope.PanelScope(dashboardId, panelId)`; `id` = dashboardId

- **Gate:** the dashboard gate exactly (`accessChecker.requireAccess("dashboard", ...)`), then the panel must resolve
  (D3) to one in-scope Output; otherwise `404` with the SAME message/body a stranger gets for that dashboard id
  ("Dashboard not found"), so a grantee cannot distinguish a non-Output panel, a panel of another board, an unknown
  panel id or a removed Output from each other. (Probe: the existence-not-leaked row covers the new route.)
- **Resolve (every tool call):** run the existing dashboard resolution (the panel list read with
  `accessAlreadyGranted = true`, then `outputRepo.liveOutputIds`), and keep only the panel whose id equals `panelId`
  and is an `OutputPanel` with a defined, live `outputId`. The snapshot is `ScopeSnapshot(Vector(ScopedOutput(oid,
  Vector(thatPanel))))` — one Output, through ONE panel, so a `get_output_rows` filter is gated to THAT panel's
  controls only (a second panel binding the same Output does not widen it). Implementation detail for the executor: add
  a private helper shared by the dashboard and panel branches so the dashboard path stays byte-for-byte the same.
- **Rows:** `AskToolExecutor.rows` treats `PanelScope` like `DashboardScope` (`reads.dashboardRows(dashboardId, user,
  scoped.panels, ...)`), never `outputRows` (which needs a pipeline grant).
- **History rows / points:** unchanged rule — `get_history_rows` offered and allowed only with a pipeline grant on the
  scoped Output; point ids only to such a caller.
- **Pin:** unchanged `AskPinBuilder` (non-null only for an owner/editor of the one cited pipeline).
- **Removed between hops:** if the panel is deleted, rebound, or its Output loses standing after hop 1, later tool calls
  get the error result (same as the board path).

### D3. Panel kinds

Only an `OutputPanel` with `outputId` defined and live qualifies. markdown, image, form, (HEL-2028's `group` if merged)
and an Output panel whose Output was removed are `404` on the route and get no menu item on the client.

### D4. Prompt

`AskPrompts.system` says "one question about the data on a dashboard, a dashboard panel or an Output". No panel title
or other user text is added to the instruction channel; `list_board_outputs` already returns the panel title as data
(tool results are data only). The tool set and names are unchanged (`list_board_outputs` keeps its name; on a panel ask
it lists the one Output).

### D5. Billing and tier

The panel route goes through the same `askRoute` function, so `ChatAccessService.guard` (free → `403 TIER_FORBIDDEN`),
`checkConverseCap` at the server default's catalog weight (charged once; the corrective retry is not charged) and the
limit `429` are shared code, not copies.

### D6. Web client

- **Client scope type.** The client's board kind is REPLACED (it has no web entry after this change) by
  `{ kind: "panel"; id: string /* the dashboard id */; panelId: string }`; the Output kind is unchanged. Keeping `id` =
  dashboard id means every existing board-scope site keeps its semantics with `kind === "dashboard"` rewritten to
  `kind === "panel"` — none may silently switch off. The sites (all must be covered by a red unit test in 1.4):
  - `AskAnswerCard.tsx` (`perPanel` grantee provenance, `insightPanelId`, the `dashboardId: scope.id` provenance
    source, the pinned copy): a non-owner's citation chip on a panel ask still uses the public per-panel provenance
    source `/api/dashboards/:id/panels/:panelId/provenance` (never `/api/outputs/*`); the owner path is unchanged.
  - `useAskPin.ts` (owner pin placement via `createPanel` on the dashboard, `dashboardOwnerId`): **decision — an
    owner's pin from a panel ask behaves exactly as today's board-ask pin**: it creates the insight Output, refreshes it
    with `{"trigger":"pin"}`, places a new panel on the dashboard, and shows the same "Pinned..." copy.
  - `useAsk.ts` / `AskPanel.tsx` scope key: `panel:<dashboardId>:<panelId>`, so a different panel resets the question.
  - `askService`: `askPath` for the panel kind is `/api/dashboards/${id}/panels/${panelId}/ask`; `askDashboard` is
    replaced by `askPanel(dashboardId, panelId, question)` and its test updated.
- **Opener mechanism (one, shell-owned).** A new context in `features/ask` (e.g. `PanelAskContext.tsx`) exposes
  `openPanelAsk({ dashboardId, panelId, restoreFocusSelector? })` through a hook (e.g. `useOpenPanelAsk()`) that returns
  `null` when no provider is mounted. `App.tsx` owns the state `{ open, dashboardId, panelId, restoreFocusSelector }`
  (replacing today's `{ open, restoreFocusSelector }`), provides the context around the routed content, and mounts the
  single `AskDrawer` (when `selectedDashboardId !== null` and the state's `dashboardId === selectedDashboardId`). Both
  the desktop ⋮ item and the phone detail-modal action below call this same `openPanelAsk`. A component rendered
  without the provider (the public/share viewer, isolated unit tests) gets `null` and renders no ask entry — this is
  how the public view is excluded; the executor verifies the public viewer route is outside the provider with a test.
- `AskDrawer` takes the panel scope and the title "Ask about this panel"; it remains on the shared `BottomSheet`. The
  question/answer reset-on-scope-change rule keys on `panelId` (a different panel clears the question).
- **Desktop (container ≥ 768 px): `PanelCardHeader` ⋮ menu.** Exact order per case:
  - owner/editor: Rename, Customize, Duplicate, [Inspect], **Ask about this panel**, Delete
  - viewer: View details, [Inspect], **Ask about this panel**
  - removed: unchanged (Rename, [Bind to another Output], Delete) — no ask.
  The item is present only when the panel is an `OutputPanel` with a live, defined `outputId` and the opener is
  available. Focus returns to THAT panel's ⋮ trigger on close via `restoreFocusSelector`, using a selector unique per
  panel id (e.g. a `data-panel-actions-for="<panelId>"` attribute on the trigger, added through `ActionsMenu`'s props or
  a wrapper — not the title, which is not unique). If a wrapper element carries the attribute, the selector must target
  the focusable trigger `button` inside it, not the wrapper.
- **Phone (container < 768 px): `PanelDetailModal` view-mode header.** `MobilePanelStack` is read-only with no ⋮ menu;
  a tap on a stack card opens `PanelDetailModal`. Its view-mode `headerActions` gain an "Ask about this panel" button
  under the same conditions (live Output, opener available), at every width (the desktop "View details"/"Customize"
  path reaches the same modal, which is harmless and consistent). Activating it calls `openPanelAsk` WITHOUT closing the
  detail modal: the ask `BottomSheet` opens stacked above it (both are native top-layer dialogs; the later one is on
  top), Escape/close dismisses only the ask sheet, and `Modal`'s own focus return puts focus back on the "Ask about
  this panel" button. The executor proves the stacking (top layer, Escape closes only the top sheet, focus return) in
  the running app at 390 px and in an e2e test; if the stacking misbehaves, that is a finding to fix, not a reason to
  close the detail modal silently. The button meets the 44 px touch floor on phone.
  **Known stacking hazard, fixed in this change:** `usePanelDetailEditState.ts` installs a `document` keydown listener
  for the `E`-to-edit shortcut that assumes focus is trapped in the detail dialog, excluding only input/textarea/select
  targets. With the ask sheet on top, `e` on a sheet button (Submit, Close, a chip, Pin) would flip the detail modal to
  edit mode, unmount its view-mode header and destroy the focus-return target. Fix: the shortcut fires only when the
  event target is inside the detail modal's own dialog element (a ref to it, or `getTopOpenModal()` is that dialog).
  Red test: with the ask sheet open above the detail modal, an `e` keydown on an ask-sheet button leaves the modal in
  view mode; `e` on the detail modal's own non-text content still enters edit mode.
  The public share viewer renders `PublicPanelGrid`, which renders neither `PanelCardHeader` nor this button; a
  route-level test asserts the public/share view has no "Ask about this panel".
- Free-tier users see the entry; the drawer shows the existing upsell and sends no request (unchanged `AskPanel`).
- Remove the meta row's Ask control and kebab item and the command bar's kebab item (the phone entry is now the
  detail-modal action). Update their role and narrow-width tests.
- Story composites (`StoryMemberBody.tsx`, behind the off-by-default `isStoryPanelsEnabled` localStorage POC flag)
  keep their Inspect-only member menu: excluded from this change and stated in the PR; AC1 is read against the
  shipped (flag-off) grid.
- Grantee citation provenance: unchanged logic (the first loaded panel of the board binding the cited Output; with
  two panels bound to the same Output that may be the other one, which is equally correct).
- `AskRoutes.scala` class doc comment is updated to name all three routes.

### D7. Contract and fixtures

Request/response/error shapes are unchanged, so `schemas/ask/*` need no shape change; the description fields that name
routes are updated to include the panel route. `AskSeamSpec` drives the PANEL route for the 200 (pin and no-pin),
both 422s, 403 and 429 fixtures the web client and e2e read (the committed files are regenerated from the real panel
route and must match). `ask.contract.test.ts` keeps reading them.

### D8. e2e

`e2e/hel1746-ask-ui-dashboard-drawer.spec.ts` and `...-viewer-free-and-errors.spec.ts` are rewritten to open Ask from a
panel's ⋮ menu on desktop and from the panel detail modal's "Ask about this panel" button at 390 px (tap the stack
card, then the button; the sheet stacks above the modal and Escape returns focus to the button), and assert exactly one `POST /api/dashboards/:id/panels/:panelId/ask`; they also
assert the toolbar has no "Ask about this dashboard". They run against a backend WITHOUT a model key (the specs fake
`/ask` at the browser from the fixtures). If a spec file grows past ~400 lines it is split.

Every e2e file that drives or asserts the removed toolbar entry is updated (grep `Ask about this dashboard` across
`e2e/` must return zero hits except negative assertions):
- `e2e/support/askFixtures.ts` `fakeAsk`: the route regex must match `/api/dashboards/:id/panels/:panelId/ask` (and
  still `/api/outputs/:id/ask`); a faked panel ask must never fall through to the keyless backend's `503`.
- `e2e/support/hel1746-ask-ui.ts`: the drawer locator ("Ask about this panel") and the open helpers (desktop: panel ⋮
  menu; phone: stack card tap, then the detail-modal button).
- `e2e/hel1746-ask-ui-dashboard-drawer.spec.ts`, `...-viewer-free-and-errors.spec.ts`,
  `...-output-sheet-and-narrow.spec.ts` (its narrow-width part opens from the detail modal; the Output-sheet part is
  unchanged): rewritten as above, including the owner "real pin placed" assertion (D6 pin decision).
- `e2e/hel1781-ask-shared-dashboard.spec.ts`: the grantee ask opens from a panel; asserts exactly one panel-route
  `POST`, per-panel provenance, and no `/api/outputs/*` or `/api/pipelines/*` request.
- `e2e/hel1773-viewer-grantee-dashboard-editor-owner-stranger.spec.ts`: the toolbar ask assertions for editor and
  owner flip to absence, and the panel ⋮ item is asserted present for owner, editor and viewer.
- `e2e/support/modalScrollExtent/cases.ts`: the ask case opens the drawer from a panel instead of the toolbar.

## Risks / Trade-offs

- [The board route has no web caller] → kept for helio-mcp; documented in CLAUDE.md and the ask-your-data spec.
- [A grantee probes panel ids] → every failure is the dashboard's single `404` body.
- [HEL-2028 adds a `group` panel kind touching the menu] → merge main before the final gate; a group panel is not an
  `OutputPanel`, so D3 excludes it by construction; add a test once it is on main.

## Gate-Chain Implications Checklist

Not applicable: this change touches no `.husky/**` file and no script the pre-commit hook invokes.
