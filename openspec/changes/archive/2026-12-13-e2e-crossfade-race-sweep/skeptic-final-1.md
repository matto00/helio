## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `42eb694cc1eaa1a6f50eb46518d99e4693775be9` against the live-resolved base `9795cc61ac7b5cf06ccfe0396edde32ef9783aa0`
(`resolve-review-base.sh`, exit 0; that is origin/main's tip, which the branch merged in `caca625f8`). Code diff:
`e2e/hel1260-orphan-owner-repair.spec.ts` (+5/-2) and `e2e/support/panelGridReady.ts` (JSDoc only). Everything else is
in the change dir.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` gave `READY ... branch=task/e2e-crossfade-race-sweep/HEL-2068`.
- **Mechanism behind site (b), checked in the product code rather than taken from decisions.md**: `createPanel`
  (`frontend/src/features/panels/state/panelThunks.ts:~104-109`) dispatches `markDashboardPanelsStale` and then
  `fetchPanels`. `showPanelGridSkeleton` (`ui/panelListGates.ts:53-58`) needs `!panelsMatchDashboard(items, ...)`. On a
  dashboard that was empty, `items` is `[]`, so the skeleton re-mounts after the first create. On a dashboard that
  already has panels it does not. This confirms that the sweep's classification rule is sound. The live layer holds 0
  items until `fetchPanels.fulfilled`, so step 1 of `waitForPanelGrid(page, 1)` cannot pass vacuously before the
  re-mount. Step 2 cannot pass while the skeleton is mounted, because `aria-label="Loading panels"` sits on
  `PanelGridSkeleton.tsx:30` and `getByLabel` sees nodes marked aria-hidden.
- **Red on pre-change logic, re-run by me** (probe copied into `e2e/`, run once against lane DB `helio_hel2068` with
  servers from `start-servers.sh`, then removed; `git status --untracked-files=all` was clean afterwards). The run gave
  `1 failed, 3 passed`, exit 1:
  - `[site b gated] bare count==1 and that element is inside skeleton=true`. The soft assertion at probe :137 FAILED
    (Expected false, Received true). So the old `:169` bare `toHaveCount(1)` is satisfied by the skeleton stub.
  - `[site b released+held] bare count=2 first inside skeleton=true`. The soft assertion at :143 FAILED. So the old bare
    `.first()` in `settledGridItemBox` resolves to the stub.
  - The gate is order-keyed on the `POST /api/panels` response, and the precondition requires exactly 1 skeleton stub.
    That satisfies standing constraint C1. decisions.md states plainly that this is not a claim that the spec itself
    went red ("silent false green"). C1 is honoured.
- **Green with the hold still applied** (same run): `[green gated] waitForPanelGrid: TIMED_OUT`,
  `[green held] live box={"x":328,"y":121,"width":515,"height":308}`, and
  `[green held] waitForPanelGrid: TIMED_OUT; Loading panels=1`. So the new `:172` wait cannot resolve while the
  skeleton is gated or held, and `LIVE_GRID_ITEMS.first()` stays outside the skeleton with a real box. The change
  closes the window.
- **Verdicts for the unchanged sites, reproduced**:
  - hel1260 orphan navigation: the bare first element is inside the skeleton, but `waitForPanelGrid` TIMED_OUT under the
    hold. So the reads at `:121`/`:125` run only after the skeleton has unmounted.
  - Warm reload: no skeleton is mounted at all (`cls:null`), and the wait RESOLVED.
  - hel1028: the bare `:74` anchor is satisfied by the skeleton alone, but `Loading panels -> 0` TIMED_OUT under the
    hold. So `openDashboard` cannot return while the skeleton is mounted. That is the right call to leave the spec
    unchanged.
- **AC3, re-run by me**: `npx playwright test e2e/hel1260-orphan-owner-repair.spec.ts --repeat-each=10 --workers=2`
  gave `40 passed (2.9m)`, exit 0. This matches the executor's `repeat-each-hel1260.txt`.
- **AC2, JSDoc accuracy**: checked against `Crossfade.tsx`. Both layers carry `crossfade__layer`, and the skeleton layer
  also carries `crossfade__skeleton` and comes first in the DOM. `RouteSuspense` (`SuspenseFallback.tsx:53`) is a
  non-skeleton `Crossfade`, and today it wraps only the admin and proposal routes, not `/dashboards/:id`
  (`AppRoutes.tsx:122`). An ancestor content layer would indeed match the inner skeleton's items through the descendant
  combinator. `PanelContent`'s Crossfade is a descendant of the grid items. The caveat is accurate on both `LIVE_GRID_ITEMS`
  and `LIVE_GRID`.
- **Sweep honesty**: I ran `grep -rn "react-grid-item\|react-grid-layout" e2e` myself.
  - Every listed candidate exists at the cited line: `hel1575:45`, `hel968:165`, `hel910:193,260`, `hel1392-remount-staleness:59`
    and `hel1230:108`.
  - The sites it does not list individually are `hasText`/`has` filtered, or come after `waitForPanelGrid` and the
    "Edit layout" button (`hel1573-motion-grid-chart-grid:114`, `hel1584-surface-matrix:77`), or are count-0 or
    guard-spec reads. None is a box read on an unguarded bare locator.
- **Gates for the changed files**: `eslint --max-warnings=0` exit 0, and `prettier --check` reports "All matched files
  use Prettier code style!". No `frontend/**` or `backend/**` file changed.
- **UI judgment (step 4)**: not applicable. The change is test-only, with no `frontend/**` change, so there is no view to
  judge.
- **Cleanup**: servers stopped (`STOPPED ports=7500,10407`), the probe file was removed, and the tree is clean.

### Verdict: CONFIRM

### Non-blocking notes
- The line citations in decisions.md are off by one. It says the orphan reads are at `:120`/`:124`; they are actually at
  `:121`/`:125`. The substance is unaffected.
- `probe-red.txt` is an annotated transcription rather than raw output. It drops the `hold` field and the `after-release`
  dbg lines. My raw re-run matches it on every recorded line, so it is substantively true, but raw output would
  authenticate itself.
- The sweep could list `hel1457:84,186` and `hel1573-motion-grid-chart-grid:114` under "Safe" so that it is exhaustive.
  Under the sweep's own rule all three are safe.
