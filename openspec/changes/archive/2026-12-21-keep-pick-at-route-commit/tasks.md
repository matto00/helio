## Standing Constraints

- [C1] Red first: the new jest test's failing run on today's code is saved verbatim as .txt and committed before the fix.
- [C2] No longer timeout and no retry in any e2e spec.
- [C3] HEL-2185 behaviour is kept: one history entry per pick, Back and reload agree with the screen, the grid stays mounted on the bare redirect, first-run landing unchanged, the sidebar "Dashboards" link does not flush staged edits.

## 1. Red

- [x] 1.1 Write the jest test of design.md D3 (bare load and quick second pick, times list, chip, palette, tab strip) and check it fails on today's code for the right reason
- [x] 1.2 Save the raw failing output as `red-pick-at-commit-jest-output.txt` in this change directory and commit test and output
- [x] 1.3 Run `hel2079-move-focus-lists.spec.ts:131` repeatedly under CPU throttling on today's code from a scratch config; record the counts

## 2. Fix

- [x] 2.1 Make the select-on-id effect in `DashboardRoute.tsx` a layout effect and state why in its comment
- [x] 2.2 Run the new test green, then the mutation (back to `useEffect`) red, and restore

## 3. Verify

- [x] 3.1 Repeat the throttled run of 1.3 on the fix; record the counts
- [x] 3.2 List and run the e2e specs that exercise dashboard selection or routing: 38 files by the executor, 77 more by the evaluator (evaluation-1.md, which also names what was left to PR CI)
- [x] 3.3 Run lint on the changed files, typecheck, format check, the check scripts, the full jest suite and the frontend build
