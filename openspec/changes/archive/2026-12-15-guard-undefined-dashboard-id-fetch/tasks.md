## Standing Constraints

- [C1] The bug was not reproduced and its cause is unknown: never claim it is fixed, only that such a request cannot leave through the guarded call sites.
- [C2] AC1 (find the path) and AC3 (a test drives that path) are waived by the owner (2026-12-15); say so in the PR body.

## 1. Reproduce (closed: not reproduced, AC1 and AC3 waived by the owner)

- [x] 1.1 Run the recorded navigation matrix and list tried and untested paths in design.md

## 2. Tests first (red)

- [x] 2.1 Write jest tests: each guarded service with each missing-id form sends no request and rejects; `fetchPanels` skips, logs and keeps state; `dashboardsSlice` never selects a missing id; after an id-less response the rendered panel area shows the "No dashboard open" empty state, starting both from `idle` with no items and from `succeeded` with another dashboard's items (both red before 3.3)
- [x] 2.2 Add the new guard-check cases and selftest mutation (full failing-case-set comparison) and keep the new selector in mutation (f); run all of it red and commit the verbatim output as .txt before implementing

## 3. Frontend

- [x] 3.1 Add `dashboardApiPath` and `isRealDashboardId`; route every raw site through it; verify the service tests pass with unchanged paths for real ids
- [x] 3.2 Add the `fetchPanels` condition and console error (D2); verify its thunk test passes
- [x] 3.3 Normalise every `selectedDashboardId` write (D3); verify the slice and render tests pass
- [x] 3.4 Record each caller's outcome on refusal in design.md (D4); fix any that would load forever

## 4. Static check

- [x] 4.1 Add the D5 selector, narrow `askService.ts`'s disable region; verify guard and selftest pass, and that one raw literal put back in a real file makes `npm run lint` fail
- [x] 4.2 Run `test-gate-in-isolation.sh` for both guard scripts; verify both transcripts record PASS and exit code 0

## 5. Verification

- [x] 5.0 Merge origin/main, re-grep for raw call sites and re-run the lint guard; verify no new raw site remains

- [x] 5.1 Run lint, typecheck, format check, the full frontend jest suite and existing dashboard e2e specs; verify green
- [x] 5.2 Verify no file created or grown by this change exceeds about 400 lines

## 6. Evaluation cycle 1 changes

- [x] 6.1 Write red tests with `DashboardList` mounted: after id-less create, duplicate, import and proposal responses the rail still renders and no row is added; commit the verbatim red output as .txt
- [x] 6.2 Make `upsertDashboardById` ignore a dashboard with no real id and report it on the console outside the reducer; verify 6.1 passes
- [x] 6.3 Add a `getMostRecentDashboardId` case that fails without its normaliser, and complete design.md's D4 table; verify by mutation
