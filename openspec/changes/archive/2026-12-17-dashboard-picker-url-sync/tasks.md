## Standing Constraints

- [C1] useRouteFollowsSelection never acts when the committed URL id is null (the URL has left `/dashboards/:id`); one jest test proves the new route URL is kept.
- [C2] Compute the committed id only after the "selection unchanged" early return and never let a malformed URL (`/dashboards/%E0`) throw out of the effect; one jest test.
- [C3] Back onto a bare `/dashboards` entry is redirected to the current selection (first-run refine bar not restored); list it in design.md Risks and the PR body, do not "fix" it.

## 1. Tests (red first, before any implementation)

- [x] 1.1 Reproduce on main at 412x915 (title sheet), 915x412 and 1280x800 (list); record URL before/after
- [x] 1.2 e2e: sheet and list pick from `/dashboards/A` -> URL `/dashboards/B`, one Back -> A, reload stays on B
- [x] 1.3 e2e: chip-row pick then one Back -> A; bare `/dashboards` -> `/dashboards/A`, pick B, Back -> A
- [x] 1.4 e2e: delete routed A -> neighbour URL (replace); create C -> `/dashboards/C`
- [x] 1.5 e2e: close a tab -> neighbour URL, Back reopens the closed one in the active tab; close last tab -> bare
- [x] 1.6 e2e: unknown deep link stays "Dashboard not found"; background-tab open keeps the URL
- [x] 1.7 e2e: first run from bare drop zone shows the refine bar at `/dashboards/<id>`; drag A then pick B saves A
- [x] 1.8 Jest on a real router for every case in design.md D7, including the hydration and double-pick tests
- [x] 1.9 Run them red on main; commit the raw runner output as .txt before implementation

## 2. Frontend

- [x] 2.1 Add `features/dashboards/hooks/useRouteFollowsSelection.ts` (design.md D1, D3; judged on the committed URL id)
- [x] 2.2 Call it from `DashboardRoute`; correct the HEL-1209 comment (select-on-id logic unchanged)
- [x] 2.3 Add `features/dashboards/ui/DashboardsIndexRoute.tsx` (design.md D2: guarded, state-forwarding redirect)
- [x] 2.4 Use `DashboardsIndexRoute` for the `/dashboards` element in `app/AppRoutes.tsx`
- [x] 2.5 `useResourceNavigator` dashboard case navigates to `/dashboards/<id>`; correct its doc comment
- [x] 2.6 Re-check the four bare-URL e2e asserts (hel1577:99, hel1578:57, hel1572-type-style-no-flash:83, hel1782:277)

## 3. Tests (green)

- [x] 3.1 Jest and the new e2e green; mutation-check each guard and the push/replace branches
- [x] 3.2 Existing first-run, tab, chip, sheet, palette and hydration specs still pass
- [x] 3.4 CI finding (grid remounted by the bare-to-id redirect): red jest committed first, `/dashboards` now renders `DashboardRoute` (one element type), redirect moved to `useBareRouteRedirect`, mount-count guard mutation-checked
- [x] 3.5 Route-table guard made real: `/dashboards` and `/dashboards/:id` declared once in `app/dashboardViewRoutes.tsx` (AppRoutes and the jest harness both mount it); a `<div>` wrapper on the bare route is red (`red-route-table-mutation-jest-output.txt`), real code green
- [x] 3.6 Owner-accepted behaviour change recorded in design.md (sidebar "Dashboards" no longer flushes on the spot); `hel2043-open-page` panel-update spec repointed to `/home` (red then green); every e2e spec reaching bare `/dashboards` run (`e2e-bare-dashboards-spec-list.txt`, `green-bare-dashboards-e2e/`)
- [x] 3.3 Fast Back (a Back before the router renders a pushed pick or tab close): red jest + e2e committed first, `popstate` reconcile in `useRouteFollowsSelection`, green, known-id guard mutation-checked
