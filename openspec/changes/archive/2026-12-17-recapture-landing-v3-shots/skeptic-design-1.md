## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: `ticket.md`, `proposal.md`, `design.md`, `tasks.md`, `specs/marketing-landing-page/spec.md` (untracked in the
worktree; HEAD = main `4f6e98b312a8ecfc7d91b72570c7c8554dda783c`), against the live tree.

### What I verified (with evidence)

**(a) Breakpoint and D2.**
- `frontend/src/features/panels/ui/grid/panelGridConfig.ts:37-42`: breakpoints lg 1440, md 1100, sm 768. `rglBreakpoints`
  makes them inclusive. Correct as the design states.
- `frontend/src/app/App.shell.css:7-9`: rail `--rail-width: 56px`, list `var(--context-list-width, 248px)`. 1440-56-248 =
  1136 before page padding, as claimed. Whether padding takes it under 1100 is not derivable from CSS alone. D1 measures it
  first, which is the right order.
- D2 is real and reachable: `PATCH /api/users/me/preferences` (`backend/.../routes/auth/UserPreferencesRoutes.scala:17-33`)
  accepts `contextListCollapsed` (boolean) and `contextListWidth` (200..400). The app writes the same field
  (`frontend/src/app/shell/useContextListLayout.ts` `setCollapsed` -> `saveShellPreferences`). With the list collapsed,
  `App.tsx:105-110` adds `app-shell--no-list` and `App.layout.css:2-4` makes the list column 0. 1440-56 = 1384 is below lg,
  so the board renders at md. D2 holds.
- The pipeline's `makeRest` (`scripts/landing-captures/lib/api.mjs`) sends the CSRF header, and `run.mjs` already has a
  session-cookie `sessionRest`, so the PATCH is a one-liner.

**(b) D3, the tab strip.** The premise is partly right, but the mechanism is under-specified in a way that matters (CR 2).
- Tabs persist server-side, in `users.preferences.dashboardTabs`, through the same PATCH endpoint
  (`frontend/src/features/dashboards/tabs/tabsPersistence.ts:1-4`, 1000 ms debounced write, keepalive flush on pagehide).
  D3 leaves "where do tabs persist" to the executor. It is answerable now and changes the plan.
- `capture.mjs` navigates with `page.goto('/dashboards/<id>')`, a full-load deep link. `hydrateTabs.ts` `planHydration`
  sends a deep link through `openTabActivate`, which inserts after the saved active tab. So today's light pass shows 1, 2,
  ... 6 tabs and the dark pass shows 6. D3's "six different strips" is correct for this path.
- In-app navigation does not open tabs. `dashboardTabsListeners.ts` dispatches `replaceActiveTab` when the selection moves
  to a known dashboard that is not open, and that replaces the active tab in place (`dashboardTabsSlice.ts:103-112`).
  Under D2 the context list is collapsed anyway. So "open the six through the app's own navigation" works only through
  deep-link full loads, or through the server preference. Clicking through the app would leave one tab.
- The change dot: `DashboardTabBar.tsx:68` and `dashboardTabsSelectors.ts:8-15` put a dot on an inactive tab whose
  pipeline produced data after its `lastViewedAt`. Pre-opening stamps `lastViewedAt`, but any pipeline run that finishes
  after that point would add a dot to some captures and not others. Dataset writes auto-run pipelines
  (`steps/enhance.mjs`), and `build-replicas.mjs` also runs pipelines. D3 does not mention this.
- Opening all six tabs also makes `assertDashboard` (`capture.mjs:27-39`) weaker. Its `named` check is
  `body.innerText().includes(name)`, and every dashboard name will be in the tab strip, so that check always passes.
  Only the URL check would still guard a wrong capture. D3 and D4 do not mention this.

**(c) D5, the test.** It cannot fail on a moved rectangle, and its pixel check depends on a card edge that no longer
exists (CR 1).
- `.hot` buttons are built from `PANEL_RECTS` (`reel.ts:40`) and positioned by `placeOverPanel` from the same
  `rects.json` (`rectStyle.ts`). So "exactly four `.hot` buttons" counts `rects.json` entries, not panels in any capture,
  and it is the same single number for every case and theme. "Its box equals the matching `rects.json` rectangle" is
  circular: shift a rectangle by 30px and the button shifts with it, so that assertion still passes. Only the pixel check
  links the committed JPGs to `rects.json`.
- The pixel check's premise is false on current main. Since HEL-2030 (`7c81adeb0`), view-mode panels are flat:
  `PanelGrid.layout.css:65-77` gives `.panel-grid-card` `background: var(--panel-surface-override, transparent)`,
  `border: 1px solid transparent` and `box-shadow: none`. Only edit mode paints a surface and border (lines 87-92). None of
  the pipeline's panels sets a surface override: the replica fixtures' `appearance` is `[null,null,null,null]` for both
  `helio-panels.json` and `news-panels.json`, and the use-case steps set none. Just inside the rectangle edge is the card's
  20px padding (`clamp(12px, 2vw, 20px)` at 1440), which is canvas. Just outside is the 12px gutter, also canvas. In both
  themes the two bands match, not only in light. A threshold that passes the correct file will also pass a shifted one.
  D5's fallback ("say so with contrast numbers") then leaves AC2 with no check that can fail on a wrong rectangle.
- Task 3.2 "run it red against the old assets" is not a valid red. The old captures and old `rects.json` came from one run
  and agree with each other. The old captures also predate flat panels, so a band check would probably pass on old assets
  and fail on new ones, the opposite of what a red is for.

**(d) Runnable on current main.**
- Every MCP tool the steps call exists in `helio-mcp/src`: create_content_panel, create_dashboard, create_pipeline,
  place_outputs, run_pipeline, set_pipeline_schedule, update_panel_appearance. `/api/workspace/teardown`
  (`WorkspaceRoutes.scala:34`) and `/api/auth/register` (201 plus cookie, `AuthRoutes.scala:43-50`) are unchanged.
  `e2e/support/userCleanupRun.cjs` exports `deleteUsersAndFolders`. HEL-2049 (`bd51630fc`) already updated the landing
  captures for its DB guard. The theme key `helio-theme` still holds (`theme/theme.ts:5`).
- **HEL-1715 (`5743ea184`, merged 2026-12-16) is not in the plan.** `App.tsx:181-182` renders `EmailVerificationBanner` as
  a flow row above `<main>` for any unverified user. A password sign-up is unverified (`V160__email_verification.sql:4`),
  and that includes the pipeline's throwaway `register()`. The banner text names the address ("Verify
  landing-captures-...@example.test to unlock Beta access..." or the `unavailable` variant). As planned, all twelve
  marketing captures would show a verification nag with a throwaway email address, and the grid would sit one row lower.
  D7's "whatever renders is what ships; nothing is hidden" would ship it. Neither the ticket's surface list nor D7
  mentions HEL-1715.
- D4 checks the count and agreement between captures, but not that every rectangle lies inside the 1440x720 viewport.
  `getBoundingClientRect` is not clipped. If the tab bar, meta row or banner pushes the h=5 row past y=720, the bottom
  panels would be cut off in the JPG while `rects.json` records their full height.

**Other checks.**
- Scope matches the ACs. AC1 maps to D1-D3 and task 2.9, AC2 to D4 and D5, AC3 to D6. The driver additions (byte delta in
  D10, surfaces in D7, the HEL-1588 note in D8) are covered. No contract delta is needed: no API or schema change.
- File size: `capture.mjs` is 131 lines and `run.mjs` 136, so the planned additions stay well under 400.

### Verdict: REFUTE

### Change Requests

1. **D5 / tasks 3.1-3.3, and the "Rectangles match every capture" spec scenario: make the capture-to-rectangle check able
   to fail on flat v3 panels.** Replace the edge-contrast band premise with a check keyed to something visible in a flat
   panel. One option is an empty-margin / non-empty-content test: for each rectangle, a band from the edge inward (inside
   the 20px card padding) must be near-uniform canvas, and the content box must contain non-canvas pixels, for example the
   title at its top-left. A 30px shift then puts content into a band that must be empty. Another option is a different
   independent signal of the planner's choosing. Specify:
   - the band geometry in device pixels (captures are 2x, gutter 12 CSS px, padding 20 CSS px);
   - how the threshold is derived from the real captures, and which numbers are recorded;
   - for each mutation (shift 30px, delete one), which assertion is expected to fail.

   Re-label the `.hot` count and box assertions as a rendering guard, because they cannot detect a wrong `rects.json`.
   Make sure the "four panels per case and theme" requirement is met by something that looks at each capture, or by the
   D4 run measurement, and name which one. The `.hot` count is one number from `rects.json`. Remove the "if unreliable,
   just report numbers" escape unless an alternative check that can fail is named for that case.
2. **D3 / task 2.4: replace "the executor checks where open tabs persist" with the facts and a concrete mechanism.** Tabs
   persist server-side in `preferences.dashboardTabs`. Deep-link full loads open tabs (`openTabActivate`, inserted after
   the active tab). In-app selection of a known, unopened dashboard replaces the active tab. Choose and state one mechanism:
   either six deep-link loads in a fixed order with a wait for the 1000 ms debounced write, or one `PATCH
   /api/users/me/preferences {dashboardTabs}`, the same preference the app writes, as D2 already does for the list. Then:
   - Address the change dot: either settle all pipeline runs before the pre-open and stamp after them, or assert there is no
     `.dashboard-tab__dot` in any capture.
   - Add a pre-save assertion in `capture.mjs`: six tabs, in the expected order, and the active tab's name equals the case.
3. **D4 / `assertDashboard`: replace the now-vacuous `body.innerText().includes(name)` check.** Once six tabs are open it
   always passes. Check the active tab's or meta row's name instead. Also refuse a capture whose measured rectangles extend
   outside the 1440x720 viewport.
4. **D7 / the plan: handle HEL-1715's `EmailVerificationBanner`.** It will appear in every capture for the throwaway
   password user, naming its `@example.test` address. Decide and document how the captures avoid shipping it. One option
   is to dismiss it through its own Dismiss button before each screenshot, since it stays dismissed only until reload and
   the pipeline reloads per case. Another is to mark the throwaway user verified through a supported, exact-id path. Add
   HEL-1715 to the D7 surface list. If the planner believes the banner should ship on the marketing page, that is a product
   call to escalate, not decide.
5. **Task 3.2: define a real red.** The old assets agree with the old `rects.json` (one run), so they are not a red for a
   rectangle check. State the red as the mutated `rects.json` (and, if the check keys on content, a capture in which a panel
   is moved), recorded verbatim as `.txt` per C12.

### Non-blocking notes

- D2 alternative worth one line in the design: the list's minimum width is 200 (`ContextListMinWidth`). If D1 measures
  `1440 - 56 - 200 - padding >= 1100`, setting `contextListWidth: 200` keeps the expanded list, a fuller v3 shell, without
  leaving md. Collapsing is still acceptable under AC1 (rail plus tabs).
- If the deep-link route is chosen in CR 2, pre-opening per theme adds 12 paced navigations (about 4 minutes). Because tabs
  persist server-side, one pre-open before the light pass is enough. Then assert the strip at the start of the dark pass.
- D5 iterating six cases adds little for the `.hot` part, since the buttons are identical DOM across cases. The per-capture
  pixel or content check is where the six cases and two themes matter.
