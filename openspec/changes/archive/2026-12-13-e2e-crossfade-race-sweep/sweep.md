# HEL-2068 sweep: bare grid-locator reads in `e2e/**` (reads after a navigation, or after a skeleton-re-mounting mutation)

Method (D5): `grep -rn "react-grid-item\|react-grid-layout" e2e`, then classify. The skeleton re-mounts after a
mutation only when `items` is empty for the dashboard (`showPanelGridSkeleton` requires `!panelsMatchDashboard`), so
only the FIRST create/duplicate on an empty dashboard is the site (b) pattern. A bare locator with `hasText`/`has: card`
cannot match a skeleton stub (stubs carry no text), so those are safe and not listed individually.

## Fixed in this change
- `e2e/hel1260-orphan-owner-repair.spec.ts` `:169` count and `settledGridItemBox` (`:37`): site (b), see decisions.md.

## Safe: preceded by `waitForPanelGrid` / `Loading panels -> 0`, or use the LIVE_ constants
- `hel1028-layout-undo-redo-visual-revert.spec.ts` (`openDashboard`, bare `:74` anchor then `Loading panels -> 0`; see decisions.md).
- `hel1457-stale-tab-layout-save.spec.ts:42-45,118-119`: bare count, then `Loading panels -> 0` before any box read (comment at `:43`).
- `hel1392-remount-request-burst.spec.ts:74,86`, `hel1575-reload-after-edit.spec.ts:48-49`, `hel1657:28`, `hel1584-motion-surfaces-surface-matrix.spec.ts:68`, `support/hel1023-breakpoint-layout-derivation.ts:268` (before `settledRects`' bare count/`querySelector(".panel-grid")` at `:210-224`, whose callers go through the `:268` open helper).
- `hel1572-appearance-preferences-density-numerals.spec.ts:57` already takes items from the live layer.

## Follow-up candidates (bare count satisfiable by a stub; assertion-only, no box measured, so no false-red risk today)
- `e2e/hel1575-reload-after-edit.spec.ts:45`: bare `toHaveCount(1)` after the first Add panel on an EMPTY dashboard (site (b) pattern); the next step is a reload + `waitForPanelGrid`, so the weak count only proves the stub. Identical one-line swap to `waitForPanelGrid(page, 1)`.
- `e2e/hel968-multi-root-editor-flow.spec.ts:165`: bare `toHaveCount(1)` after the first Add panel (the dashboard has no panels yet, per the flow); assertion-only. Same swap.
- `e2e/hel910-pipeline-to-dashboard-flow.spec.ts:193,260`: bare count 3 / 1 after adds; the 3-count is reached only after items exist (stubs cannot reach 3 of an unchanged layout while items are non-empty), but `:260` count 1 matches the same empty-items pattern.
- `e2e/hel1392-remount-staleness.spec.ts:59`: bare count 2 after a viewport change (no navigation); a stub count could satisfy it if the skeleton is mounted at that moment; assertion-only.
- `e2e/hel1230-drag-then-create-persists.spec.ts:108`: bare count 2 after a create on a dashboard that already has a panel: items non-empty, so no re-mount; safe, listed for completeness.
- `.panel-grid > .react-grid-item` reads (`hel1584-motion-perf.spec.ts:218`, `hel1584-motion-surfaces-grid-entrance-and-feedback.spec.ts:91,304`): the skeleton also renders `.panel-grid`, so the child selector can match stubs in principle, but each is preceded by the `Edit layout` button click, which mounts only with the real grid (hel1457's comment at `:43`), so they are behind a real-grid anchor. Not a candidate unless that anchor changes.

Not changed in this PR: none of the candidates measures a box; the swap is the same one-line change but each needs its own
red-first probe (C12), so they are left as follow-ups.
