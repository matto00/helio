## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: HEAD ca6cec4d31a671391847ea9546cf250dfe2cc33a. The change dir is untracked (`git status --short` shows
only `openspec/changes/e2e-crossfade-race-sweep/`). I read `constraints.md` in full. I only read code: I started no
servers and no processes.

### What I verified (with evidence)

- **Round-2 CRs are addressed in the text.**
  - D3 now defines a green that can run under the hold: (a) `LIVE_GRID_ITEMS .first()` has `closest(skeleton) === null`
    and a non-null box; (b) a bounded `waitForPanelGrid(page, 1)` fails and `Loading panels` still has count 1. Both
    are taken with the hold in place, and the design says a green without the hold proves nothing.
  - D2 keys the gate on order (the first panels GET after the `POST /api/panels` response), not on request count, and
    asserts a precondition: exactly 1 skeleton stub while the gate is held.
  - Tasks 2.2 and 3.1 mirror both.
- **Site (b) mechanism, re-derived from the tree.**
  - `panelThunks.ts:99-110`: `createPanel` awaits the POST, then runs `adoptPlacedLayouts`,
    `markDashboardPanelsStale`, and then `await dispatch(fetchPanels)`. So the post-create GET is strictly ordered after
    the POST response, and the order-keyed gate is well-defined.
  - `fetchPanels` (`panelThunks.ts:51-60`) always calls `fetchPanelsRequest`, which is `httpClient.get` of
    `/api/dashboards/:id/panels` (`panelService.ts:33-37`). There is no cache path, so the gated request really is the
    one that ends the loading state.
  - Its `condition` skips any second dispatch while it is `loading` for the same dashboard. The only other dispatcher
    (`useAppShellLifecycle.ts:53-62`) needs `!onDashboardView` and `status !== "loading"`. So there is no second,
    un-gated GET that could end the loading early and undermine the hold.
  - `fetchPanels.pending` (`panelsLifecycleCases.ts:41-43`) sets `loading` and leaves `items` (`[]`) alone. That makes
    `showPanelGridSkeleton` (`panelListGates.ts:53-58`) true, and `Crossfade.tsx:47-51` re-mounts the skeleton
    (`setSkeletonGone(false)`).
- **Green (b) is executable.**
  - `aria-label="Loading panels"` sits on the skeleton's own root (`PanelGridSkeleton.tsx:30`), so it stays mounted
    while the leaving layer is held.
  - `waitForPanelGrid` takes a `timeout` option (`panelGridReady.ts:34`), so the "short bounded attempt" needs no new
    helper.
  - Under the hold, step 1 can pass (one live item) but step 2 cannot. Before release, step 1 cannot pass because the
    live layer is unmounted. So the wait cannot resolve on the stub.
- **hel1260 read-site enumeration.** `settledGridItemBox` (`:36-52`) is called at `:120`, `:124`, `:174` and `:178`.
  - `:120` and `:124` follow `waitForPanelGrid` (`:104`, `:123`). `:178` follows `:177`. These are sites (a)/(c) and
    are safe.
  - `:174` follows only the bare `toHaveCount(1)` at `:169`. This is site (b), and the enumeration is complete.
- **hel1028 enumeration.**
  - `openDashboard` (`:70-81`) has a bare anchor at `:74` and `Loading panels` -> 0 at `:79`.
  - The `boxOf` (`:84`), `settledBox` and `expectBox` reads (`:208-230`, `:256-259`, `:284-291`) all follow it.
  - The xs test (`:310-315`) asserts 0 grid items and reads no box.
  - D6 records the unmount-then-remount limit and asks the executor to check for refetches. That is the right scope.
- **D4 JSDoc premise still holds.** `<Crossfade` is used only at `PanelList.tsx:296`, `PanelContent.tsx:129` and
  `SuspenseFallback.tsx:53` (`RouteSuspense`). `RouteSuspense` wraps `/admin/usage` and the proposal-review routes
  (`AppRoutes.tsx:135-155`), not `/dashboards/:id` (`:122`). The wording mirrors the `LIVE_STACK_ITEMS` note
  (`panelGridReady.ts:44-46`).
- **Red artifact** (D3): the probe's failing `closest(".crossfade__skeleton") === null` assertion against the bare
  locator. It never claims the spec went red, and it follows the `hel2064-live-grid-locator.spec.ts:46-50` precedent.
- **Sweep (D5)** covers reads after a navigation and after a skeleton-re-mounting mutation, and notes bare positive
  anchors. **Placeholders and contradictions:** none found. **AC coverage:** AC1 is tasks 2.x and 3.1, AC2 is 3.2, AC3
  is 4.1 (non-vacuous if site (b) changes), and the sweep is 3a.1.

### Verdict: CONFIRM

### Non-blocking notes

1. "At the moment of the ~:169 count" (D2) means the GATED window, before release. That is the only window where a bare
   count of 1 is the stub alone. After release under the hold, the bare count is 2. In the red run, the executor should
   assert the bare `.react-grid-item` count == 1 and that its element is inside `.crossfade__skeleton` while the gate is
   held. It should then release and check `.first()` for the `:37` read.
2. Green (a): the live item may have a null box for a frame or two during the HEL-1584 grid entrance. Poll for the
   non-null box, as `settledGridItemBox` does, rather than reading it once.
3. The probe's `page.route` glob should match only `/api/dashboards/<id>/panels` (plus any query), not
   `/panels/<panelId>/...` sub-routes.
