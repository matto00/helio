## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed: the worktree at HEAD cad3fc26e91f2ab10de97668e14259095c016872 (the change dir is untracked), covering ticket.md,
proposal.md, design.md, tasks.md and specs/frontend-dashboard-selection-flow/spec.md. I read the whole plan again against
the code, not only the round-3 delta.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/dashboard-picker-url-sync/HEL-2185`.
- **Round-3 CR1 (judge on the committed id): done.**
  - design.md D1 now judges every case against `committedId = deepLinkDashboardId(window.location.pathname)`.
  - The "already there" skip is folded into `next === committedId`.
  - Risks says `window.location` is the only committed location during a router transition.
- **Round-3 CR2 (double-pick test): done.**
  - D7 has the double-pick test: B then C before the router renders, final URL and selection C, two entries, one Back
    gives B.
  - D7 says this test is red against a rule judged on `useParams()`. tasks.md 1.8 names it.
  - The lossy "out-of-step no-op" case is gone.
- **What `deepLinkDashboardId` returns** (`frontend/src/features/dashboards/tabs/loadTarget.ts:10-13`, read in full).
  - The regex is `^\/dashboards\/([^/]+)\/?$`, and the match is passed through `decodeURIComponent`.
  - `/dashboards/A` and `/dashboards/A/` give `A`.
  - `/dashboards`, `/dashboards/`, `/dashboards/:id/panels` and every other route give `null`.
  - D1 relies on these cases:
    - Bare `/dashboards` gives null. So when build-own navigates to `/dashboards` and then dispatches `null`
      (`useBuildOwnDashboardAction.ts:31-33`), `next === committedId` and the hook does nothing. That is correct.
    - The hook only acts after a selection change, and DashboardRoute is mounted only on `/dashboards/:id`. A null
      committedId therefore only happens while the app is leaving the route. See non-blocking note 1.
- **Every case in the brief, measured.** I adapted round 3's fix-variant probe into
  `skeptic-d4-null-committed-probe.cjs`. It calls `deepLinkDashboardId` verbatim and runs on real react, react-router-dom
  `BrowserRouter`, react-redux, RTK and jsdom from the worktree's `frontend/node_modules`.
  - Output: `skeptic-d4-strict-all.out.txt`.
  - Chip row: one entry, and one Back gives A.
  - Palette (D4, dispatch then navigate to `/dashboards/B`): one entry, and Back gives A.
  - List pick: the hook pushes B, and Back gives A.
  - Double list pick: the hook pushes B, then pushes C while committed is `/dashboards/B`. That is two entries, and Back
    gives B, which fixes the round-3 hole.
  - Double chip pick: ends on C with two entries.
  - First run from the bare page: the index route skips because the committed URL is already `/dashboards/N`. `usr`
    keeps `firstRun`.
  - Unknown deep link: the load selection goes from null to A, the previous value is null, and "not found" stays.
  - Pick on the not-found page: the URL is replaced with `/dashboards/B`.
  - Delete of the routed dashboard: the URL is replaced with the neighbour.
  - Close the last tab: the URL is replaced with `/dashboards`.
  - Bare `/dashboards` with a selection: the URL is replaced with `/dashboards/A`.
  - Build-own: the URL is `/dashboards` and the selection is null.
- **Back/Forward:** after a list pick, Back moves `window.location` first. The route's select-on-id effect then writes A,
  so `next === committedId` and the hook does nothing. This is measured in the chip, list and palette runs.
- **Tab rules match the code** (`tabs/dashboardTabsListeners.ts:60-105`).
  - Delete: the reducer reselects, then the listener closes the removed tab and the neighbour rule reselects. A is
    already gone from `items`, so the hook replaces. This matches D3.
  - Tab close: the neighbour is selected and A is still in `items`, so the hook pushes. This matches D3.
- **Hydration matches the code** (`tabs/hydrateTabs.ts:120-200`).
  - Hydration re-plans when the deep link changes while it waits. D2's redirect therefore takes the re-plan branch that
    design.md Risks describes.
  - On an unknown deep link, `fetchDashboards` (`dashboardsThunks.ts:50-55`) and hydration apply the same
    `resolveLoadTarget`. Hydration's write repeats the same value and cannot trigger the not-found clause.
- **Site enumeration** (`git grep setSelectedDashboardId`): it matches proposal.md. First run (build and template) still
  dispatches and then navigates with `state.firstRun`. The palette is at `resourceNavigation.ts:66-72`.
- **Spec delta:** ADDED to the existing `openspec/specs/frontend-dashboard-selection-flow/`, and the requirement name
  does not collide (0 hits).
- **The four bare-URL e2e lines exist at the cited lines.** `hel1577:99`, `hel1578:57` and `hel1782:277` call
  `toHaveURL`; `hel1572…no-flash:83` calls `waitForURL("/dashboards")`.
- **Placeholders, contradictions, scope:** none. Every acceptance criterion maps to tasks 1.2-1.7 and 2.1-2.6.

### Verdict: CONFIRM

D1 now covers every case the brief named, and I confirmed each by measurement. The one gap I found, a null committed id,
is not reachable in the current code (see note 1), so it does not block.

### Non-blocking notes

1. **State D1's null case explicitly, and test it.** "committedId is a settled not found" does not say what happens when
   `committedId === null`. An obvious implementation is `!items.includes(committedId)`, and round 3's fix-variant probe
   does exactly that. That implementation treats null as "not found", and so does the "previous equalled committedId"
   test when both values are null. A selection change made while DashboardRoute is still mounted but the URL has already
   left would then replace the user's new URL with `/dashboards/<next>`.
   - **Measured** in `skeptic-d4-away-probe.out.txt`, with a lazy route behind a top-level Suspense:
     - Loose reading: a list pick or a removal of A during the pending transition replaces `/review` with
       `/dashboards/B`.
     - Strict reading (`committedId === null` never acts): the URL stays on `/review`.
   - **Not reachable today:**
     - Every lazy route has its own `RouteSuspense` boundary (`shared/ui/SuspenseFallback.tsx:49-58`, `AppRoutes.tsx:148-172`).
       With that shape the transition commits at once and DashboardRoute unmounts. The local-Suspense variant
       (`skeptic-d4-null-committed-probe-localsuspense.cjs`) gives `/review` under both readings.
     - No handler navigates away from `/dashboards/:id` and then dispatches a non-null selection in the same tick.
   - **Recommendation for the executor:** start the effect with "`committedId === null` → never act". Add one jest
     case: from `/dashboards/A`, `navigate("/review")`, then dispatch B in the same handler. Assert that the URL stays
     `/review`.
2. **Compute `committedId` after the `previous === next` early return.** `decodeURIComponent` throws `URIError` on a
   malformed escape such as `/dashboards/%E0`. On main, such a URL only rejects `fetchDashboards`, inside its try. In the
   hook's mount effect the same throw would reach the error boundary.
3. **The round-3 note is still not in Risks.** A Back onto a bare `/dashboards` entry (left by a first run from the drop
   zone, or by the sidebar "Dashboards" link) is redirected to the current selection. The refine bar is lost, and a
   second Back is needed. What is shown does not change from main; only the URL does. The evaluator should judge this
   as intended.
4. **Picking from "No dashboard open" on bare `/dashboards` replaces the URL; it does not push.** D2's redirect does
   this, which I measured with the index route. The spec's "a change of shown dashboard SHALL push one history entry"
   reads more broadly than that.
   - Replace is the better behaviour: a pushed bare entry would be redirected on Back anyway.
   - The spec sentence "Visiting `/dashboards` while a dashboard is selected SHALL replace" covers this case.
   - The evaluator should not flag it.

### Evidence files (scratch, main checkout)

- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d4-null-committed-probe.cjs` (variants `loose` and
  `strict`)
- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d4-null-committed-probe-localsuspense.cjs`
- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d4-strict-all.out.txt`
- `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skeptic-d4-away-probe.out.txt`
