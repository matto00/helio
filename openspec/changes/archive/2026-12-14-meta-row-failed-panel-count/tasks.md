## Standing Constraints

## 1. Red first

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree.
- [x] 1.2 Add a jest/RTL test file for the meta row's panel-list load states (new file, e.g.
      `frontend/src/app/dashboardMeta/DashboardMetaRow.loadStates.test.tsx`; keep it under ~400 lines) rendering
      `DashboardMetaRow` against a real store: (a) `fetchPanels.pending` then `fetchPanels.rejected` for the selected
      dashboard shows no `/\d+ panels?/` text in the meta row AND the facts element's `title` does not match
      `/\d+ panels?/` (owner, wide tier and `countOnly` tier); (a2) the same for a viewer, with the panel-status fetch
      RESOLVED with an item that ran, so "View only" and the refresh fact show while the count is absent;
      (b) `pending` then `fulfilled([])` reads "0 panels"; (c) the loading state (`pending` only) renders as it does
      on main today (pin the current output); (d) a failure followed by a successful retry with 3 panels reads
      "3 panels"; (e) a failure recorded for dashboard A, then dashboard B selected WITHOUT dispatching `pending(B)`,
      renders B's pre-dispatch frame exactly as on main (today a count text, like the loading state), i.e. A's failure
      does not hide B's count (this is what makes the `loadedDashboardId` scope observable).
- [x] 1.3 Run the file on unmodified code; (a) must fail. Save the run as
      `openspec/changes/meta-row-failed-panel-count/red-run.txt` (Write tool) and commit `red-run.txt` ALONE before any
      implementation change (the hook runs the whole jest suite, so the failing test cannot be committed red, and
      `-n` is forbidden for a real gate failure). Commit the test file together with the fix in section 2.

## 2. Fix

- [x] 2.1 `DashboardMetaFacts.tsx`: add an optional `showCount` prop (default `true`); when `false`, render no count
      span and leave the count out of the facts `title`; omit the `title` attribute when the joined text is empty.
- [x] 2.2 `DashboardMetaRow.tsx`: compute `panelListFailed` (status `failed` and `loadedDashboardId` equal to the
      selected dashboard) and pass `showCount={!panelListFailed}`.
- [x] 2.3 Run the new file green and the existing `DashboardMetaRow*` / `DashboardRefreshLine*` test files green.

## 3. Mutations

- [x] 3.1 Mutation A: pass `showCount` always `true` -> test (a) red. Mutation B: drop the `loadedDashboardId` scope
      -> test (e) red. Mutation C: keep the count text in the `title` join while hiding the span -> test (a)'s title
      assertion red. Record all three in
      `openspec/changes/meta-row-failed-panel-count/mutations.txt` and restore.

## 4. Running app

- [x] 4.1 Start servers with the lane DB (C14), force the panel list request to fail in the browser (route
      interception), and capture the meta row with the error banner in light and dark themes; also capture a real
      empty dashboard ("0 panels"). Save screenshots under the main checkout's `.concertino/scratch/HEL-2121/`.
      Stop the servers with `stop-servers.sh`.

## 5. Gates

- [x] 5.1 `npm run lint`, `npm run typecheck`, `npm run format:check` (frontend) pass; commit with the hook running.
