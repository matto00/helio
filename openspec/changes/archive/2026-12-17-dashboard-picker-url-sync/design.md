## Context

Verified on main cad3fc26e (and by design-gate rounds 1-2). Routes (`app/AppRoutes.tsx:132,135`): `/dashboards`
renders `PanelList`; `/dashboards/:id` renders `DashboardRoute`, which dispatches `setSelectedDashboardId(id)` only
when the route id changes or first becomes known, and shows "Dashboard not found" for an unknown id. Selection lives
in `state.dashboards.selectedDashboardId`; the tab listeners (`tabs/dashboardTabsListeners.ts`) mirror selection
into tabs and the active tab back into selection. Selection is written by pickers (`DashboardListRow:127`,
`usePickerSelection:114`, `DashboardChipRow:111`, `resourceNavigation:68`), tabs (`DashboardTabBar`,
`useOpenTabActions`, the neighbour rule), reducers (`dashboardsSlice.ts:277,294,303,349,366,375,382,386`),
`combinedProposalsSlice:42`, first-run and build-own. Only the chip row and first-run also navigate.

**Render ordering (round-2 finding).** The app uses react-router 7.18.6 with a plain `<BrowserRouter>`
(`main.tsx:118`), which applies location updates inside `startTransition`, while a Redux dispatch renders at once.
`history.push` itself is synchronous. So in a handler that dispatches then navigates (chip row, palette, first run),
React first renders the new selection with the OLD route location, and `window.location.pathname` is already the new
path during that render. Any rule keyed on `useLocation()` alone sees a stale route for one render.

HEL-1209 ("Selection stays Redux-only"): its design.md Context records "selected dashboard is Redux-only" as the
state of main before `/dashboards/:id` existed. The one real rule in `DashboardRoute`'s comment is that the route must
not re-select its id on every selection change, or it would undo a selection made elsewhere. That rule is kept.

## Goals / Non-Goals

**Goals:** whenever the dashboard view shows a dashboard, the URL is `/dashboards/<that id>`; picks push one history
entry so Back returns to the previous dashboard; reload and copied links open what was shown.

**Non-Goals:** redirecting a stale or unknown deep link on load; `hrefFor("dashboard")`; any backend change.

## Decisions

1. **"Follow on leave" effect in `DashboardRoute`.** A hook `useRouteFollowsSelection()` keeps a ref of the
   previous `selectedDashboardId`. Every judgement uses the **committed** URL id, `committedId =
   deepLinkDashboardId(window.location.pathname)`, never the possibly stale `useParams()` id (round-3 finding: two
   quick picks B then C, with C made before the router renders B, were lost when judged against the stale route id;
   on main that sequence ends on C). It acts when the selection changes to `next !== committedId` and either the
   previous value equalled `committedId` (URL in step) or `committedId` is a settled "not found" with a non-null
   previous value (a pick on the not-found page, dead on main). It does nothing when `next === committedId` (the
   caller already navigated; the router's transition has not rendered yet). Otherwise: `next` non-null and
   `committedId` still in `items` → push `/dashboards/<next>`; `committedId` gone from `items` → replace
   `/dashboards/<next>`; `next` null → replace `/dashboards`. Cases:
   - **Back/Forward:** the route id changes first; the route's select effect then moves the selection to it, so the
     transition ends equal to `routeId`. No navigation. When the Back arrives before the router rendered the location
     the last pick pushed, the route id does not change at all; the hook's `popstate` listener selects the committed URL's
     dashboard (when it is in `items`) so URL and view stay in step.
   - **Chip row / palette / first run:** dispatch then navigate; the hook sees the new selection with the stale
     route but `window.location.pathname` already names it, so it skips. One history entry per pick.
   - **Unknown deep link on load:** the first selection is written by `fetchDashboards.fulfilled` with HEL-1624's
     load target (`dashboardsSlice.ts:293-305`), previous value null, so "Dashboard not found" stays.
   Alternatives rejected: explicit `navigate` at every picker (eight sites, misses reducer-driven selection);
   removing the dispatch from chip row/palette/first run (touches HEL-1209/HEL-1634 epoch-guarded code); turning
   router transitions off (app-wide timing change).
2. **Bare `/dashboards` redirects when something is selected.** `DashboardRoute` serves `/dashboards` too (same element
   type as `/dashboards/:id`, so the redirect does not remount the grid; see Risks) and runs `useBareRouteRedirect`. In
   an effect, when `selectedDashboardId` is non-null and in `items` AND `window.location.pathname` is
   still `/dashboards` (the app has not already left), it navigates `replace` to `/dashboards/<id>` forwarding
   `location.state`; it always renders `PanelList`. A first run from the bare drop zone has already pushed
   `/dashboards/<new>` with `state.firstRun`, so the guard skips and the refine bar shows. Back from `/dashboards/B`
   returns to `/dashboards/A` (the replaced entry). Empty workspace, "No dashboard open", build-your-own and
   step-by-step with nothing selected keep a null selection and stay bare.
3. **Push for every view change, replace only for disappearance and emptiness.** Tab close to a neighbour pushes:
   Back returns to the closed dashboard's URL, which re-selects it by replacing the active (neighbour's) tab — the
   existing `replaceActiveTab` rule. Delete/remove/revoke replace, because the old URL is dead.
4. **Palette goes straight to `/dashboards/<id>`** (`useResourceNavigator`), and its doc comment is corrected.
5. **`DashboardRoute` select-on-id logic unchanged;** only its comment changes.
6. **`hrefFor("dashboard")` stays `null`.** Middle-click opens a background in-app tab (`openInBackgroundTab`), a
   different contract from a browser link. `pipeline-proposal-review/spec.md:108` ("navigates to `/dashboards`")
   still holds: it lands there and is redirected.
7. **Tests.** Jest on a real router (`BrowserRouter` on jsdom history, plus `MemoryRouter`; no mocked `navigate`):
   one history entry per list, chip-row and palette pick from `/dashboards/A` and one Back returns to A; delete /
   remove replace; null → bare; a double pick (B then C before the router renders B) ends at URL and selection C
   with two entries and one Back gives B (red against a `useParams()`-judged rule); Back/Forward no-op; unknown deep
   link stays; pick on not-found navigates; bare
   redirect forwards state and skips after a first-run push; hydration on bare `/dashboards` with saved tabs
   [A, C active], D the landing default, change signals held: final URL `/dashboards/C`, tabs [A, C], no preference
   write, selection only null or C. Mutation: removing each guard turns a test red. E2E (new spec, per-test users)
   covers every spec scenario in the delta (see tasks.md). Red on main first, raw output committed.

## Risks / Trade-offs

- **Reading `window.location`** couples the hook to the browser history; it is the only committed location during
  a router transition. Under `MemoryRouter` the guard sees jsdom's own URL, so tests that need it use
  `BrowserRouter`.
- **Grid remount on the bare-route redirect (found in CI, fixed).** The first version gave `/dashboards` its own element
  (`DashboardsIndexRoute`), so the redirect unmounted one `PanelList` and mounted another. Under CI timing the grid had
  already rendered cards when that happened (CI trace: the cards resolve about 100 ms after the URL changes), and four
  chart specs failed with "Element is not attached to the DOM". Not reproduced locally (fast machine, CPU throttling
  up to 8x, one core), so the evidence is the CI trace plus a deterministic jest witness (`PanelList` mounts 2, unmounts
  1 on the old code). Fix: `/dashboards` and `/dashboards/:id` render the SAME element type, `DashboardRoute`, so
  react-router keeps the instance and the grid under it across the redirect. The redirect effect lives in
  `useBareRouteRedirect` (D2 unchanged otherwise); `DashboardRoute` skips its loading / failed / not-found branches when
  there is no id. Both routes are declared once in `app/dashboardViewRoutes.tsx`, mounted by `AppRoutes` and by the jest
  harness, so the guard cannot test a copy; mutation: giving the bare route a `<div>` wrapper there turns
  `DashboardRoute.bare.mount.test.tsx` red (`red-route-table-mutation-jest-output.txt`). The first e2e witness
  (`hel2185-picker-url-grid-mounted`) was dropped in f86c3a4f6 because it counted the loading-placeholder cards as well as
  real ones, so it was red for the wrong reason; the shared route declaration plus the mount-count test replaced it. (An
  unkeyed `<>...</>` wrapper is NOT a mutation: React unwraps it, so it changes nothing.)
- **Hydration on bare `/dashboards`.** The redirect runs while hydration may still be waiting on change signals, so
  hydration takes its re-plan branch (`hydrateTabs.ts:170-196`); it converges on the same target with nothing new
  to save. Covered by the D7 hydration test.
- **Back onto a bare `/dashboards` entry (C3).** An entry that is the bare URL (for instance the one a first run left
  behind) is redirected to the current selection when Back lands on it, so the first-run refine bar is not restored. Not
  "fixed" here; it is listed for the PR body.
- **Fast Back after a pick (found in implementation, fixed in D1).** react-router renders a pushed location in a
  transition while Redux has already switched the view. A Back pressed before that transition rendered pops to an entry
  whose route id never changed (probe: `DashboardRoute` renders id A with the same location key, and its select effect
  does not re-run, so keying it on `location.key` cannot fire). The URL then named A while B stayed shown (reproduced
  about 1 in 2 with Playwright, deterministically in jest). D1 now also listens for `popstate`: when the committed URL
  names a dashboard in `items` that is not the selection, it selects it at once. D5 stands (the route's select-on-id logic
  is unchanged); the listener lives in `useRouteFollowsSelection`. A Back onto a URL naming a dashboard the user cannot
  see selects nothing (the not-found page stays).
- Four e2e assertions expect a bare `/dashboards` URL: `hel1577-session-check-failure.spec.ts:99`,
  `hel1578-home-page.spec.ts:57`, `hel1572-appearance-preferences-type-style-no-flash.spec.ts:83`,
  `hel1782-viewer-shell.spec.ts:277`. Each is re-checked: it stays bare only if nothing is selected at that moment.
- Accepted behaviour change (owner ruling, escalation `HEL-2185-1797586272515-bec096`, answer `extend-final-gate`,
  option (a) "Keep new behaviour"): clicking the sidebar "Dashboards" link while on a dashboard no longer flushes staged
  edits on the spot. Bare `/dashboards` now renders the same `DashboardRoute` and redirects to `/dashboards/<selected>`
  without unmounting the grid (the fix for the CI chart-spec remount), so the unmount flush in `usePanelUpdatesFlush` /
  `useLayoutSave` does not run. This is not data loss: the edit stays staged, "Unsaved changes" and "Save now" stay on
  screen, and the 30 s auto-save, Save now or a real leave writes it. Consequence for the suite:
  `hel2043-open-page.spec.ts` ("panel-update | a title staged on the open page ...") relied on that flush, so it now
  leaves the dashboard view for real (`/home`); its assertions are unchanged (red `red-hel2043-open-page-output.json`,
  green `green-hel2043-open-page-output.json`). The gate defect that let this through (specs reaching bare
  `/dashboards` were not all run) was closed as follows. The executor ran the specs listed in
  `e2e-bare-dashboards-spec-list.txt`, with results in `green-bare-dashboards-e2e/` (447 passed, 108 skipped by
  design, 0 failed, 0 flaky). That list missed three specs: hel2043-proposal-card-refresh,
  hel2078-desktop-unchanged and hel2078-folder-header-pinned. evaluation-5 ran all three green, as did the full PR CI
  on 4a0e85ea0.

## Planner Notes

- Self-approved: the result-based rule covers the ticket's two pickers and every other site the brief asked about.
- Round-1 CR4 asked tab close to replace; Decision 3 pushes, and round 2 accepted the reason.
- No migration; V164 unused. Touches `app/AppRoutes.tsx` (one element) — noted for the HEL-2186 lane.
