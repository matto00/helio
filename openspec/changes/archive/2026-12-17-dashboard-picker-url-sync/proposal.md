## Why

Picking dashboard B from the phone title sheet or the Dashboards list shows B but leaves the URL on A, so Back skips
B and a reload or copied link opens A (HEL-450 D1). The phone chip row already navigates, so the pickers disagree.
Create, duplicate, import, tab switches, tab close and delete have the same gap: the shown dashboard changes and the
URL does not.

## What Changes

- **The URL follows the selection when the selection leaves the routed dashboard.** On `/dashboards/<A>`, when the
  selection changes from A to another dashboard B, the URL moves to `/dashboards/<B>` (push); when A has disappeared
  (deleted, removed by a patch set, share revoked) it is replaced instead; when the selection becomes empty it is
  replaced with `/dashboards`. Back still works because a Back changes the route first and the selection follows it.
- **Bare `/dashboards` with a selection redirects** (replace) to `/dashboards/<selected>`, so the dashboard view
  always has its id in the URL. With no selection (empty workspace, first-run drop zone, "No dashboard open", build
  your own) `/dashboards` stays and renders as today.
- Enumerated selection sites on main cad3fc26e and the result for each (all covered by the two rules above):
  - Dashboards list row click (`DashboardListRow`): navigates (fix).
  - Phone title sheet and desktop breadcrumb picker (`usePickerSelection`, used by `MobileShell` and `CommandBar`):
    navigates (fix).
  - Phone chip row (`DashboardChipRow`): already navigates; unchanged.
  - Command palette / recents (`useResourceNavigator`): now navigates to `/dashboards/<id>` directly (fix; avoids a
    bare `/dashboards` hop).
  - Palette "open in a new tab" (`useOpenTabActions`), tab strip activation, tab close (click or Delete), the tab
    neighbour rule: navigate (fix).
  - Create, duplicate, import, proposal apply (`dashboardsSlice`, `combinedProposalsSlice`): navigate (fix).
  - Delete of the routed dashboard, `dashboardRemoved`, a refetch that drops a revoked share: URL replaced (fix).
  - Background-tab open (middle / modifier click): shown dashboard unchanged, URL unchanged.
  - First-run build and template: already navigate with `state.firstRun`; unchanged.
  - Build your own dashboard: clears selection on bare `/dashboards`; unchanged.
  - Tab hydration: a deep link already wins; on bare `/dashboards` the restored tab is redirected to (replace).
- `DashboardRoute` keeps selecting on a route-id change; its HEL-1209 comment and the `useResourceNavigator` comment
  are corrected.

## Non-goals

- `hrefFor("dashboard")` (middle-click links) stays `null`; see design.md.
- A stale or unknown `/dashboards/<id>` deep link still shows "Dashboard not found" and is not redirected.
- No backend change, no migration.

## Capabilities

### New Capabilities

### Modified Capabilities

- `frontend-dashboard-selection-flow`: adds a requirement that the URL names the shown dashboard after any picker,
  tab, create, delete or bare-route visit, with Back and reload agreeing.

## Impact

Frontend only: `features/dashboards/ui/DashboardRoute.tsx`, a new bare-route component and hook under
`features/dashboards/`, `app/AppRoutes.tsx` (one route element; the HEL-2186 lane touches router setup, so the PR
says so), `shared/chrome/resourceNavigation.ts`, jest and e2e tests. Four existing e2e assertions of a bare
`/dashboards` URL (`hel1577-session-check-failure.spec.ts:99`, `hel1578-home-page.spec.ts:57`,
`hel1572-appearance-preferences-type-style-no-flash.spec.ts:83`, `hel1782-viewer-shell.spec.ts:277`) are re-checked.
A pick on a "Dashboard not found" page (dead on main) now navigates.
