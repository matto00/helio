## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit cdb50a8c7fbaa35a56b3feecb80c5322dc279f98 against base b0e998b594f6868d9edc98e5ec956bab6333ff71 (resolved live).
Evidence files are in `/home/matt/Development/helio/.concertino/runs/HEL-2206/evidence/.concertino/scratch/HEL-2206/skf/` (prefix `skeptic-final-`).

### What I verified (with evidence)

- **The change.** One effect in `DashboardRoute.tsx` goes from `useEffect` to `useLayoutEffect`, with the same condition and dependencies, plus one jest file. No e2e timeout or retry changed.
- **The race is real in the browser, and the fix closes it.** The earlier runs never reproduced it there; mine did. A scratch Playwright script clicks two dashboards 0-30 ms apart in the real app, 300 pairs per run:

  | Code | 1280 px, Dashboards list: pairs lost | 412 px, chip row: pairs lost |
  | --- | --- | --- |
  | base `DashboardRoute.tsx` (`pw-base.txt`) | 13 of 300 | 0 of 300 |
  | branch (`pw-fix.txt`) | 0 of 300 | 0 of 300 |
  | branch, second run (`pw-fix2.txt`) | 0 of 300 | not run |

  On the base a lost pair left both the row and the URL on the wrong dashboard, as in the ticket. The chip row recovers on the base because it navigates itself.
- **Random picks in jest.** Real router and store, mixed list, chip, palette and tab picks, at random moments and right after commits, some with a slow panel tree. Checked at the end: the last pick is selected, the URL and router agree with it, and the history count matches the picks. Base: 85 of 700 sequences bad. Branch: 0 of 700 (3042 picks fired after a DOM change, plus the timed ones). Files `probe-base-serial.txt`, `probe-fix-serial.txt`.
- **Other selection writers.** `hydrateTabs` writes the selection after a wait. With that wait held for 2.5 s, a list pick made meanwhile stayed, from bare `/dashboards` and from a deep link. `useRouteFollowsSelection` and `useBareRouteRedirect` keep passive effects; React flushes them with the pick's own synchronous render, and the random run covers them.
- **Layout-effect side effects.** A layout effect runs again when a Suspense boundary above it is hidden and shown. `AppRoutes.tsx` has no boundary above the dashboard routes, and the lazy chart and markdown renderers have their own below it.
- **HEL-2185 behaviour.**
  - One history entry per pick, Back and reload: `hel2185-*` specs, plus my own title-sheet run (two picks, Back twice, Forward, reload, no page errors).
  - Grid stays mounted on the bare redirect: `DashboardRoute.bare.mount.test.tsx` passes.
  - First-run landing: `hel2185-picker-url-lifecycle` and `hel1782-viewer-shell` pass.
  - Sidebar "Dashboards" link does not flush staged edits: checked by reading only. Both routes still share one element type, so the link does not unmount the grid, and the flush is on unmount. This diff does not touch it.
- **Gates, my own runs.**
  - 74 of 74 e2e tests pass: `hel2185*`, `hel2079*`, `hel1624*`, `hel1782*`, `hel1230*`, `hel1457*`, `hel1028*`, `hel1573-motion-grid-chart-grid` (`pw-specs.txt`).
  - Jest for dashboards, layout, onboarding, panels, app and chrome: 572 suites, 5600 tests pass.
  - Typecheck, eslint and prettier on the dashboards folder, and `openspec validate --strict`: pass.
  - The full jest suite was not rerun; I read the evaluator's saved output (1347 suites, 13496 tests passed).

### Acceptance criteria

1. Cause known, with a reproduction: met. Shown in jest, and in the real browser as above.
2. Product fixed, with a test that fails on today's code, other pickers checked: met. The committed red run is 8 of 8 failed. Pickers covered: list, chip, palette and tab in jest; list, chip and title sheet in the browser. There is no breadcrumb picker on screen.
3. Test-only fix: does not apply. The product was at fault.

UI design review: no visual change.

### Verdict: CONFIRM

### Non-blocking notes

1. An earlier version of my random test still lost 6 of 700 on the branch (`probe-fix-tick.txt`). There, two picks could run in one JavaScript turn, before React rendered the first. Separate clicks and key presses cannot do that, and with one pick per turn the count was 0. Code that selects two dashboards in one turn could still meet it.
2. `verification-summary.md` says the race did not show in the real browser. That is true of its own runs. The PR body can cite the 13 of 300 against 0 of 300 instead.
3. `origin/main` is one commit ahead (c3779558d, HEL-2205). It changes only backend and openspec files, so nothing overlaps this diff. The lane rule asks for a merge from main before this gate; that is the orchestrator's call.
