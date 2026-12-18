## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: worktree HEAD cad3fc26e91f2ab10de97668e14259095c016872. The planning artifacts are untracked and I read them from disk. I reviewed the revised plan from scratch; I did not just check off round 1's change requests.

### What I verified (with evidence)

- **D1's main ordering claim is false: dispatch and navigate in one handler do not render together.** react-router-dom 7.18.6 `BrowserRouter` (and `MemoryRouter`) wraps every location update in `React.startTransition` unless `useTransitions === false`. See `node_modules/react-router/dist/development/chunk-YDNE64FV.mjs:10571-10580` (MemoryRouter: `:7104-7107`). `frontend/src/main.tsx:118` renders a plain `<BrowserRouter>`. A react-redux 9 store update goes through `useSyncExternalStore` and always renders as a sync update. So React first renders the **new selection with the old route id**, and the location catches up in a later transition render.
  - I built a reduced-model probe with the real installed `react`, `react-dom`, `react-router-dom`, `react-redux`, `@reduxjs/toolkit` and `jsdom`. It has a `/dashboards/:id` route with the existing select-on-id effect and D1's follow-on-leave effect, plus a click that runs the chip row's `dispatch(select B); navigate("/dashboards/B")`. I ran it three times with the same result each time:
    ```
    render route=A sel=A
    --- chip-row style click: dispatch(sel B) + navigate(/dashboards/B)
    render route=A sel=B
    HOOK push /dashboards/B (route=A)
    render route=B sel=B
    history.length before=1 after=3 (one pick should add exactly 1)
    ```
    Script: `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d2-transition-probe.cjs`. Output: `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d2-transition-probe.out.txt`. To re-run: `cd <worktree>/frontend && NODE_ENV=development node <script> "$PWD/node_modules"`.
  - Result: under D1 the phone chip row (`DashboardChipRow.tsx:110-114`, today's one correct picker) would push **two** entries per pick. Back would then need two presses to leave B. The palette after D4 does the same dispatch-then-navigate. So does the first run (`useFirstRunBuild.ts:93,98`, `useFirstRunTemplate.ts:49,53`) whenever a `DashboardRoute` is mounted.
- **D2's redirect wipes the first-run landing state when the first run starts from bare `/dashboards`.** The drop zone renders inside `PanelList` on bare `/dashboards` when nothing is selected (`panelListGates.ts:93-121`). That covers the zero-dashboard user and the shared-only user after "Build your own". The first run then runs `dispatch(setSelectedDashboardId(id))` and then `navigate(/dashboards/id, {state:{firstRun}})`. The sync render sees the selection while the location is still `/dashboards`, so the proposed `DashboardsIndexRoute` renders `<Navigate replace>`. That `Navigate` runs its effect (`chunk-YDNE64FV.mjs:7158-7160`) and **replaces the entry the first run just pushed, dropping `state.firstRun`**. I reproduced this twice with a second reduced-model probe:
  ```
  render index sel=null
  render index sel=N
  render byId path=/dashboards/N state=null
  final url=/dashboards/N history.state.usr=null
  ```
  Script: `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d2-firstrun-probe.cjs`. Output: `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d2-firstrun-probe.out.txt`. `firstRunResultFor` (`DashboardRoute.tsx:13-16`) would return null, so the refine bar would not show. That breaks the ticket's AC 4 ("the HEL-1209 first-run flow ... keeps working"), which the proposal marks "unchanged".
- **Back/Forward under D1 holds.** Back arrives as a transition render (route A, selection still B, so no selection change). The route effect then selects A. The previous value B is not route A, so nothing navigates. My probe uses the same mechanism; the logic is sound.
- **Delete and remove under D1 hold.** `deleteDashboard.fulfilled` (`dashboardsSlice.ts:364-368`) changes the selection, and the tab listener (`dashboardTabsListeners.ts:72-80`) closes the tab, after which the active-id listener re-selects the neighbour. RTK listener effects run synchronously inside the dispatch, so React only sees A → neighbour. Since A is not in `items`, the URL is replaced. Correct.
- **Tab close push (D3, overriding round-1 CR4).** The stated reason holds. Back to `/dashboards/A` re-selects A, and A is known but not in tabs, so the listener's `replaceActiveTab` (`dashboardTabsListeners.ts:85-89`) reopens it. Replace would not avoid this, because Back to any earlier dashboard URL goes through the same rule. A push makes Back mean "undo the close". Accepted. See the non-blocking note on the strip outcome.
- **The unknown deep link stays "Dashboard not found".** The outcome is right but the stated reason is wrong. The selection that lands while the route id is unknown comes from `fetchDashboards.fulfilled` applying `resolveLoadTarget` (`dashboardsSlice.ts:301-307`, `loadTarget.ts:42-55`, HEL-1624), not from hydration. Hydration's later `setSelectedDashboardId(plan.target)` (`hydrateTabs.ts:197`) writes the same value. Either way the previous value is never the route id, so there is no navigation.
- **D2 against the hydration requirement.** The outcome holds but the Risks text is wrong. The redirect does not run "after hydration sets the selection". On bare `/dashboards`, the hydration thunk starts synchronously inside the `fetchDashboards.fulfilled` dispatch (`dashboardTabsListeners.ts:42-54`), with `startDeepLink = null`. The same action selects the load target, and the redirect then moves the location to `/dashboards/<target>` while hydration is still awaiting (up to 3 s). Hydration therefore takes its re-plan branch (`hydrateTabs.ts:179-195`, `latestDeepLink !== startDeepLink`). Because the redirect target is the same `resolveLoadTarget` result, the re-plan picks the same target. `openTabActivate` of an already-active tab leaves `dirty` false (`:49`), so the target, tabs and persistence are unchanged. The "never via the landing default" scenarios (`frontend-dashboard-selection-flow/spec.md:18-35`) still hold. None of this is in the design or in a test.
- **Build your own holds.** `useBuildOwnDashboardAction.ts:32-33` navigates to `/dashboards` and then clears the selection. From `/dashboards/A`, D1 replaces with `/dashboards` over the entry just pushed. The resulting history matches what is shown.
- **Bare-URL e2e assertions: there are four, not two.** `git grep` over `e2e` finds `hel1577-session-check-failure.spec.ts:99`, `hel1578-home-page.spec.ts:57`, `hel1572-appearance-preferences-type-style-no-flash.spec.ts:83` (`waitForURL("/dashboards")`) and `hel1782-viewer-shell.spec.ts:277`. I read each one. They survive D2 only because nothing is selected at the moment of the assertion: a failed session check, a new user with no dashboards, a new user, and after "Build your own". The proposal and task 2.6 name only the first two.
- **The picker inventory matches main.** `DashboardListRow.tsx:127` and `usePickerSelection.ts:114` only dispatch. `resourceNavigation.ts:68-70` dispatches and then navigates to bare `/dashboards`. The chip row dispatches and navigates. Tab bar and open-tab actions go through the tab listeners. Reducer writers are at `dashboardsSlice.ts:277,294,303,349,366,375,382,386`.
- **Out of scope for this gate:** no servers were started and no code was modified.

### Verdict: REFUTE

The "follow on leave" rule plus the bare-route redirect is a better design than round 1's per-picker calls. It removes round 1's CR1, CR2 and CR4 at the root. But the decision rests on a premise I have shown to be false: that "select + navigate in one handler render together". Under the router this app actually uses, that premise breaks the one picker that works today (a double history entry) and the HEL-1209 first-run landing (the refine-bar state is wiped). Both are regressions the ticket's ACs forbid, and the planned tests would not catch either unless they are written against a real router.

### Change Requests

1. **Correct D1's ordering claim and choose a mechanism that survives the router's transitions** (design.md D1 "Chip row / palette" bullet; D4; Risks).
   - State the actual ordering: Redux updates render sync, and `BrowserRouter` location updates render in `startTransition`. Cite react-router 7.18.6 and `main.tsx:118`.
   - Pick a guard and write it down. Options:
     - (a) The hook skips when the router's committed history location already names the new selection (for example, `deepLinkDashboardId(window.location.pathname) === next`, since `history.push` is synchronous).
     - (b) The chip row, palette and first run stop dispatching and let `DashboardRoute`'s select-on-id do it.
     - (c) Use `useTransitions={false}`, with its app-wide impact assessed.
   - Add a jest test that uses a **real** `MemoryRouter` (no mocked `navigate`; it has the same transition behaviour). It must assert that a chip-row pick and a palette pick from `/dashboards/A` each add exactly one history entry, and that one Back returns to A.
   - Add a chip-row step to the e2e: pick B, then press Back once, and A is shown at `/dashboards/A`.
   - Mutation-check the guard: removing it must turn the test red.
2. **Keep the first-run landing state through D2's redirect** (design.md D2; proposal "First-run build and template: ... unchanged").
   - `DashboardsIndexRoute` must not replace an entry the app has already left. Guard on the committed history location, for example only redirect while `window.location.pathname` is still `/dashboards`. Or use option (b) above.
   - Any redirect it does make must forward `location.state`. Home's "Set up step by step" navigates to `/dashboards` with `state.stepByStep` (`HomePage.tsx:121`, read at `PanelList.tsx:80-82`), and a shared-only user can arrive with a shared dashboard selected.
   - Add a jest test: the drop-zone build on bare `/dashboards` ends at `/dashboards/<new>` with `state.firstRun` intact, so the refine bar renders.
   - Add an e2e step: a first run from the bare `/dashboards` drop zone shows the refine bar at `/dashboards/<id>`. Make it red against the unguarded redirect.
3. **Fix the two wrong causal claims and test the real hydration path** (design.md D1 "Unknown deep link"; Risks, third bullet).
   - Name `fetchDashboards.fulfilled` with HEL-1624's load target as the writer of the first selection.
   - State that on bare `/dashboards` the redirect happens during hydration and triggers its re-plan branch, which converges on the same target with `dirty` false.
   - Add a jest test on the real store and listeners: load at bare `/dashboards` with saved tabs [A, C active] while D is the landing default, with hydration held on the change signals. The final URL must be `/dashboards/C`, the tabs [A, C] with C active, no preference write (`persist` false), and the selection must never take any value other than null or C.
4. **Complete the acceptance signal in tasks.md and the e2e inventory.**
   - Task 1.2 and D7 must cover every spec scenario in the delta. Missing today: closing the last tab leaves bare `/dashboards` with "No dashboard open"; tab close pushes and Back reopens the closed dashboard; the unknown deep link; the background-tab open.
   - Task 2.6 and the proposal's Impact must list all four bare-URL e2e assertions: add `hel1572-appearance-preferences-type-style-no-flash.spec.ts:83` and `hel1782-viewer-shell.spec.ts:277`. Note for each why it stays bare (nothing is selected at that moment).

### Non-blocking notes

- After a tab close, Back reopens the closed dashboard by **replacing the neighbour's tab** (`replaceActiveTab`), so the neighbour leaves the strip. That is the existing rule and acceptable. Write it into the spec scenario for CR 4 so the evaluator judges it as intended rather than as a bug.
- Pre-existing, not a regression: on a "Dashboard not found" page, a list or sheet pick changes the selection but `DashboardRoute` keeps rendering not-found, so the click is dead. D1 is out of step there by design. Consider having the hook navigate when the route id is unknown and settled. If not, record it as a follow-up via escalation; do not file it.
- `pipeline-proposal-review/spec.md:108` ("navigates to `/dashboards` with the created dashboard selected") now ends at `/dashboards/<id>`. Consider a MODIFIED delta, or a one-line note in design.md saying the wording still holds through the redirect.
