## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: worktree HEAD cad3fc26e91f2ab10de97668e14259095c016872. The planning artifacts (ticket.md, proposal.md,
design.md, tasks.md, specs/frontend-dashboard-selection-flow/spec.md) are untracked; I read them from disk and
checked them against the code at that HEAD. No servers were started and no code was modified.

### What I verified (with evidence)

**Probe.** I built `skeptic-d3-guard-probe.cjs` in `/home/matt/Development/helio/.concertino/scratch/HEL-2185/`. It
implements D1 (`useRouteFollowsSelection` as written: a previous-selection ref, "in step" means `previous === routeId`,
the settled not-found clause, and the `window.location.pathname === target` guard) and D2 (`DashboardsIndexRoute`:
redirect only while `window.location.pathname === "/dashboards"`, forwarding `location.state`). It also has
`DashboardRoute`'s existing select-on-id effect. It runs against the installed react 19.3.1, react-router-dom 7.18.6
`BrowserRouter`, react-redux, RTK and jsdom. Output is in `skeptic-d3-guard-probe.out.txt` in the same directory. To
run it: `cd <worktree>/frontend && NODE_ENV=development node <script> "$PWD/node_modules" <scenario>`.

- **Round 2 CR1 is fixed.** With the guard:
  - A chip-row pick (dispatch, then navigate) adds exactly one history entry (`HOOK skip (committed=/dashboards/B)`).
    One Back gives `/dashboards/A` with selection A.
  - A palette pick (D4: dispatch, then navigate straight to `/dashboards/<id>`) behaves the same way.
  - A list or sheet pick (dispatch only) pushes once, and Back returns to A.
- **Round 2 CR2 is fixed.** A first run from the bare drop zone (dispatch after an await, then navigate with state)
  gives `INDEX skip (committed=/dashboards/N)` and ends at `/dashboards/N` with
  `history.state.usr={"firstRun":{"dashboardId":"N"}}`. The refine bar's state survives.
- **The not-found pick clause cannot fire on an unknown deep link at load.**
  - In the probe, `/dashboards/X` stays NOT-FOUND at `/dashboards/X` after the load selection and the identical
    hydration write.
  - In the code, `fetchDashboards.fulfilled` (`dashboardsSlice.ts:287-306`) sets `status = "succeeded"` and the first
    selection in the same reducer. So the first render that sees a settled not-found also sees `previous = null`.
  - `fetchDashboards`'s condition (`dashboardsThunks.ts:69-72`) never refetches after success, so a later list load
    cannot move the selection.
  - Hydration's write (`hydrateTabs.ts:197`) uses the same `resolveLoadTarget`. For an unknown X the deep-link branch
    is skipped (`loadTarget.ts:50`) in both places, and `latestDeepLink === startDeepLink`, so there is no re-plan.
    The value written is therefore the same.
  - A later pick on that page replaces `/dashboards/B` (0 entries added). That is correct for a dead URL.
- **Other D1 cases hold in the probe.**
  - Delete of the routed dashboard: replace, 0 entries added.
  - "Build your own" from `/dashboards/A` (`useBuildOwnDashboardAction.ts:31-33`, navigate then clear): guard skip,
    bare `/dashboards`.
  - A bare `/dashboards` load with A selected: a replace to `/dashboards/A`.
- **Round 2 CR3 and CR4 are addressed in the artifacts.**
  - The causal claims are corrected: D1's "Unknown deep link" now names `fetchDashboards.fulfilled` and HEL-1624, and
    the Risks section names the hydration re-plan branch.
  - The D7 hydration test is specified.
  - Every spec scenario maps to a task (1.2-1.7).
  - All four bare-URL asserts are listed, and I confirmed each line on disk: `hel1577:99`, `hel1578:57`,
    `hel1572-...-no-flash:83` and `hel1782:277`.
  - `main.tsx:118` is a plain `<BrowserRouter>`, as the new Context paragraph says.
- **There is a hole in D1: a second dispatch-only pick that lands before the hook's own navigation has rendered is
  reverted.** I reproduced it three times with the same result (scenario `doublelist`; reruns in
  `skeptic-d3-doublelist-reruns.out.txt`):
  ```
  render byId route=A sel=B shows=B
  HOOK push /dashboards/B (route=A)
  --- second pick C (before transition commit)
  render byId route=A sel=C shows=C        <- previous B != routeId A, so "out of step": no action
  render byId route=B sel=C shows=C        <- the transition commits /dashboards/B
  render byId route=B sel=B shows=B        <- DashboardRoute's select-on-id effect re-selects B
  after action: url=/dashboards/B sel=B
  ```
  - The user picked C, saw C, and the view snapped back to B. Pick C is lost.
  - The cause is that D1 judges "in step" against `routeId`, which is stale for as long as the hook's own
    `navigate(B)` transition is pending. Meanwhile the committed location is already `/dashboards/B`.
  - When the transition commits, the route-id change fires the select-on-id effect. That effect is exactly the
    "fight the pickers" behaviour HEL-1209's rule exists to prevent.
  - On main the same sequence ends on C, because list picks never navigate. So this is a regression.
  - Only dispatch-only pickers hit it: the Dashboards list (`DashboardListRow.tsx:127`), the phone sheet and the
    desktop breadcrumb picker (`usePickerSelection.ts:114`), and the tab strip.
  - Rapid clicks through the list, or an impatient second tap while a heavy dashboard renders, give exactly this
    timing. Chrome processes queued input before the Scheduler's posted task that renders the transition.
  - The planned "out-of-step no-op" test (D7) asserts the very branch that drops the pick.
- **The fix is cheap and I verified it.** In `skeptic-d3-guard-probe-fixvariant.cjs` (output in
  `skeptic-d3-guard-probe-fixvariant.out.txt`), "in step" and "already there" are judged against the committed id
  `deepLinkDashboardId(window.location.pathname)` instead of `routeId`. Results:
  - The double pick ends at `/dashboards/C` with selection C. Two picks add two entries, and one Back gives B.
  - chip, palette, list, doublechip, firstrun, unknown, delete, bare and build-own all give the same results as the
    design as written.
  - The separate "target equals committed path" guard becomes a special case of the same comparison.

### Verdict: REFUTE

The revision fixes everything round 2 raised. I checked each fix by measurement, not by reading the text. One
narrow defect remains in D1's guard, and it is the hole the brief asked me to look for. A selection change made
while the hook's own navigation is pending is treated as "out of step" and then undone by the route's select-on-id
effect. It is reproducible and is a regression against main. The planned tests would certify it, because the
"out-of-step no-op" case is the defect. This is a one-paragraph design fix plus one test.

### Change Requests

1. **D1: judge "in step" against the committed history location, not `routeId`** (design.md Decisions, item 1;
   tasks.md 2.1).
   - Let `committedId = deepLinkDashboardId(window.location.pathname)`. The helper is already exported from
     `tabs/loadTarget.ts:10`.
   - Act when the selection changes to `next !== committedId` and either `previous === committedId`, or the
     committed id is a settled not-found and `previous !== null`.
   - Choose push or replace by whether `committedId` is still in `items`.
   - This keeps every case the round-3 guard handles, which I verified in the fix-variant probe. It also stops the
     lost second pick.
   - Keep or fold the "target already committed" guard as the planner prefers, but state the rule in terms of the
     committed location.
   - Note in Risks that `routeId` lags the committed location for the whole of a pending transition, including the
     hook's own navigation, not only the caller's.
2. **Add a test for it** (design.md D7; tasks.md 1.8 and 3.1).
   - A jest test on a real `BrowserRouter`: from `/dashboards/A`, list-pick B, then list-pick C before the router
     transition commits. For example, dispatch C in a microtask queued from the first push, or dispatch it
     synchronously after the hook's navigate.
   - Assert: final URL `/dashboards/C`, selection C, two entries added, one Back gives `/dashboards/B`.
   - It must be red against D1 as round 3 wrote it, with `previous === routeId`. That is the mutation check.
   - Restate D7's "out-of-step no-op" case so it does not assert the lossy branch. The remaining no-op cases are
     Back/Forward and a selection that lands on the committed id.

### Non-blocking notes

- **Back from a first-run landing, or after the sidebar "Dashboards" link, can look like it does nothing.**
  - A bare `/dashboards` entry left under `/dashboards/N` (the empty-workspace drop zone before a first run) is
    redirected to the current selection when Back reaches it. The refine bar's state is not on that entry, so the
    refine bar is gone, and a second Back is needed to leave.
  - The sidebar "Dashboards" link from `/dashboards/A` pushes `/dashboards`, which the redirect replaces with a
    second `/dashboards/A` entry.
  - Main shows the same dashboard in both cases (bare `/dashboards` renders the selection), so what is shown does not
    regress; only the URL differs.
  - Worth one sentence in design.md Risks so the evaluator judges it as intended.
- **The not-found pick has a jest test (D7) but no spec scenario.** That is acceptable, because the proposal records
  it as a behaviour change (dead on main).

### Evidence files (scratch, main checkout)

- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d3-guard-probe.cjs` and `.out.txt`
- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d3-doublelist-reruns.out.txt`
- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d3-guard-probe-fixvariant.cjs` and `.out.txt`
