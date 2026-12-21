## Context

`DashboardRoute` (`frontend/src/features/dashboards/ui/DashboardRoute.tsx`) has a passive effect that dispatches `setSelectedDashboardId(id)` when the route id changes or first becomes known. React runs passive effects in a later task than the commit, or at the start of the next render.

**Root cause (confirmed).** A selection-only pick (Dashboards list, title sheet, tab strip) that lands after the commit of route id A and before the flush of that effect goes like this:

1. The pick dispatches C. The store says C.
2. React starts the render for that change and first flushes the pending passive effects. The route effect dispatches A. The store says A.
3. `useRouteFollowsSelection` sees selection A and URL A: nothing to do. The pick is gone for good.

Evidence:

- **CI trace**, main run 50773124978 attempt 1. Enter at 1015.114 s. `GET /api/dashboard-changes?ids=<Filed board>` at 1015.250 s, so the pick took. `...ids=<Spare board>` at 1015.288 s, so it was undone 39 ms later. Every page snapshot has the URL at Spare board.
- **Deterministic probe** (real `BrowserRouter`, real store, no `act` batching; a `MutationObserver` microtask clicks right after the commit). Today: `A > click C > C > A`, final A, both for the bare `/dashboards` load and for a quick second pick (A, then B, then C at B's commit; final B). Chip row and palette pick also bounce C > A > C, and recover only because they navigate themselves. This bounce is the same order as in the CI trace.
- **The other window is safe.** With a slow panel tree, a pick at 0-158 ms after the redirect or the first pick, in 2 ms steps, while the router transition was still rendering: 160 of 160 kept on today's code.
- **History.** Three known CI failures of this test: main 50773124978, the HEL-527 PR run 50762362004, and Dependabot PR run 50573870947. All are after 572f9d54a (HEL-2185). None of the other failed e2e jobs checked, back to 2026-12-14, has it. Before HEL-2185 bare `/dashboards` did not mount `DashboardRoute`, so this test could not meet the effect.

## Goals / Non-Goals

**Goals:** no pick is undone by the route it replaces, for every picker; one history entry per pick; HEL-2185's behaviour unchanged.

**Non-Goals:** a change to the pickers, to `useRouteFollowsSelection`, to `useBareRouteRedirect`, or to the e2e test's timeouts.

## Decisions

1. **The select-on-id effect becomes a `useLayoutEffect`.** Layout effects run inside the commit, synchronously, so no event handler can run between the route's commit and its write. The write then always precedes any later pick. Probe with this one change: all six cases (bare load and quick second pick, for list, chip and palette) end on C with the right number of entries and no bounce; 129 related jest suites (1163 tests) pass.
   Alternatives rejected:
   - Compare the committed URL with the route id before the write: in the losing window both say A, so it does not help.
   - Remember who caused the route change and skip the write: new state to keep in step across Back, reload, first run and deep links, for the same result.
   - Make each selection-only picker navigate itself: eight sites, rejected in HEL-2185 D1, and it leaves the bounce.
   - `flushSync` in the picks: forces a synchronous render of the panel tree on each pick.
2. **The dependencies and the condition stay the same** (`[dispatch, id, known]`, `known` only), so the rule "never on every selection change" holds. The comment states why the effect must be a layout effect.
3. **The regression test is jest, at the exact moment.** A new file next to `DashboardRoute.bare.test.tsx` uses the shared harness, `IS_REACT_ACT_ENVIRONMENT = false` during the pick, and a `MutationObserver` that picks when the router's new path is in the DOM. Cases: bare load and quick second pick, times list, chip, palette and tab strip (`activateTab` through the real tab listener; the title sheet has the list's shape, `dispatch(setSelectedDashboardId)` only). Each asserts final selection, final URL, the exact number of history entries, and the sequence of selections (no bounce), and that the pick really fired. Mutation: `useEffect` turns it red.
4. **Real-browser evidence, not a new flaky e2e.** The window is a few milliseconds and no DOM hook marks it in the app, so an e2e for it would be a matter of luck. The existing `hel2079-move-focus-lists.spec.ts:131` stays as it is, and is run repeatedly under CPU throttling before and after the fix from a scratch config. The counts are reported as they are, also when the race does not show locally.

## Risks / Trade-offs

- A dispatch in a layout effect makes React render again before paint. It only happens when the route id changes, and `setSelectedDashboardId` with the same id leaves the state unchanged. On Back it removes one painted frame of the old dashboard.
- Layout effects of a parent run after those of its children. `PanelList`'s own effects do not depend on this write having happened; the full jest suite and the selection and routing e2e specs check it.
- The two hooks above keep passive effects. A pick before `useBareRouteRedirect`'s effect flushes: the redirect replaces to the old id, then the follow effect pushes the pick. End state and entries are right (part of the sweep above).

## Planner Notes

The driver brief and HEL-2185's requirement name a "desktop breadcrumb picker". It is not rendered: `CommandBar.tsx` shows the breadcrumb as text. The new requirement leaves it out.

Self-approved: one-effect fix, no new dependency, no API change, no migration.
