## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD ca6cec4d31a671391847ea9546cf250dfe2cc33a (change dir untracked). Read only, no servers started.

### What I verified (with evidence)

- **Crossfade structure (D4 basis).** `frontend/src/shared/ui/Crossfade.tsx:97-115`: the skeleton layer
  (`crossfade__layer crossfade__skeleton`, `--leaving` + aria-hidden + inert once loading ends) renders BEFORE the
  content layer, and stays until transitionend/transitioncancel/no-running-animation. When `loading` flips back to true
  it sets `skeletonGone=false` (:49-51), so the skeleton **re-mounts** on any later load.
- **One ancestor layer on `/dashboards/:id`: true.** `<Crossfade` is used in three places
  (`PanelList.tsx:296`, `PanelContent.tsx:129`, `SuspenseFallback.tsx:53` `RouteSuspense`). `RouteSuspense` wraps only
  `/admin/usage` and the three proposal-review routes (`AppRoutes.tsx:135-163`), not `/dashboards/:id`
  (`AppRoutes.tsx:122`, `DashboardRoute`). `PanelContent`'s Crossfade sits inside grid items, a descendant, not an
  ancestor. So D4's premise holds today, and the caveat mirrors `LIVE_STACK_ITEMS`'s note
  (`e2e/support/panelGridReady.ts:44-46`).
- **Skeleton stub counts.** `DesktopPanelGridSkeleton.tsx:48-76` renders one `.react-grid-item` per stub;
  `panelGridSkeletonStubs.ts`: tier 1 reuses the active breakpoint's saved entries (one stub per entry, at that entry's
  exact position), tier 3 (all breakpoints empty) gives `FALLBACK_STUB_COUNT = 3`.
- **hel1260 site (a)/(c)** (`hel1260-orphan-owner-repair.spec.ts:104,120` and `:122-124,176-178`): preceded by
  `waitForPanelGrid`, whose step 1 is the live-only anchor and step 2 means the skeleton is unmounted. After that, items
  match the dashboard, so `showPanelGridSkeleton` (`panelListGates.ts:53-58`) cannot re-arm on the repair POST. Design's
  read is correct.
- **hel1028** (`hel1028-layout-undo-redo-visual-revert.spec.ts:70-81`): `openDashboard` waits `Loading panels` -> 0 and
  then re-asserts the count. Later reads follow drag/resize/undo/Save now, with no panel refetch. The container read
  (`:201-204`) runs after the skeleton is gone. Design's read is correct. One weakness (note 2 below): its step-1 anchor
  is bare, unlike `waitForPanelGrid`'s.
- **hel1260 site (b), UI-create (`:161-174`): the design misses the actual mechanism.** Traced in the tree:
  1. `createPanel` (`panelThunks.ts:~100-110`) calls `adoptPlacedLayouts` (`panelPlacement.ts:18-45`). That writes the
     new panel's item into the dashboard's local layout (1 entry per breakpoint). It then calls
     `markDashboardPanelsStale` and `await dispatch(fetchPanels(dashboardId))`.
  2. `fetchPanels.pending` (`panelsLifecycleCases.ts:41-43`) sets `status = "loading"` and leaves `items` untouched,
     and on this empty dashboard `items` is `[]`.
  3. So `showPanelGridSkeleton` is true again (`selectedDashboardId !== null && status === "loading" &&
     !panelsMatchDashboard([])`), and the Crossfade **re-mounts the skeleton**. Its layout now holds exactly 1 entry, so
     it is tier 1 with **exactly one stub**. The live layer holds nothing while loading.
  4. For the whole post-create `GET /panels` round trip, bare `.react-grid-item` has count 1, and it is the skeleton
     stub. `toHaveCount(1)` at `:169` can pass on the stub alone.
  5. When the fetch resolves, the stub stays mounted (leaving) and precedes the real item. `settledGridItemBox`'s bare
     `.first()` (`:37`) can resolve to the stub. Its box is non-null and stable, because the stub is at the saved
     position by construction.
  6. Because tier-1 stubs are "pixel-exact by construction" (`DesktopPanelGridSkeleton.tsx` docblock), the stub's box
     equals the real panel's box. The post-reload comparison (`:179-182`) **still passes**. This race is a silent false
     green, not a red.
  The design's Context and D2 frame site (b) around the *initial-load* skeleton ("no skeleton-unmount wait between goto
  and the read", "whether the empty dashboard's skeleton renders any stub", 3 tier-3 stubs). D1 says to apply "HEL-2064's
  hold on the spec's own navigation path". The HEL-2064 hold (`hel2064-live-grid-locator.spec.ts:28-42`) gates the
  panel-list response of the navigation. Applied to the initial navigation, the outcome at `:169` depends on timing: the
  1-stub window during the second, un-gated fetch may or may not be sampled. A wrong "cannot measure" verdict is
  reachable.
- **Red-first for site (b).** Because of (6), the spec's own assertions do not go red under a correctly placed hold. D3
  says "fail **or measure a stub**". That allows instrumented evidence, but the design does not say what the red
  artifact for C12 is.
- **D5 sweep method**: its classification is sound. "Preceded by waitForPanelGrid / Loading panels -> 0" is weaker for
  a site whose positive anchor is bare (note 2).
- No TODO/TBD placeholders. Tasks map to every AC. The JSDoc AC is covered by 3.2, and the repeat-each AC by 4.1, which
  is now non-vacuous given site (b).

### Verdict: REFUTE

### Change Requests

1. **design.md Context + D2: name the real mechanism for site (b).** The race is the skeleton **re-mounting** during
   `createPanel`'s own `fetchPanels` (`panelThunks.ts` createPanel -> `adoptPlacedLayouts` -> `fetchPanels.pending`
   with `items: []`). That skeleton has exactly one tier-1 stub. It can satisfy `toHaveCount(1)` at
   `hel1260-orphan-owner-repair.spec.ts:169` by itself, and it precedes the real item for `.first()` at `:37` during
   its fade. Replace the "initial-load skeleton / 3 stubs" framing with this, citing the code lines above.
2. **D1/D2/tasks 2.2: put the probe's hold on the right request.** For site (b), gate the **post-create**
   `GET /api/dashboards/:id/panels`. That is the second panels request, so the route handler must pass the first one
   through. Wait for the 1-stub `.crossfade__skeleton .react-grid-item`, add the HEL-2064 leaving-hold style, then
   release. At the moment of `:169` and of the `:37` read, the probe asserts whether the bare locator resolves inside
   `.crossfade__skeleton` (an `el.closest(".crossfade__skeleton")` evaluate, as `hel2064-live-grid-locator.spec.ts:48`
   does). State explicitly that a hold on the initial navigation only does not decide site (b).
3. **D3: state what the red-first artifact is for site (b).** The bare spec passes under the hold, because the stub's
   geometry equals the real item's. The committed red `.txt` must therefore come from a failing assertion: either the
   probe's `closest(".crossfade__skeleton") === null` check against the bare locator, or an equivalent assertion that
   fails. Do not claim the spec itself goes red.
4. **D2/D3: specify the exact change for site (b).** Say which lines change. Recommended: replace the bare
   `toHaveCount(1)` at `:169` with `waitForPanelGrid(page, 1)`, which anchors on live items and waits for the skeleton
   to unmount. Also switch `settledGridItemBox` (`:37`) to `LIVE_GRID_ITEMS`, per D3. If only `:37` is switched,
   `:169` stays an assertion that a skeleton stub can satisfy. Either justify leaving it or change it.

### Non-blocking notes

- D4 wording: "exactly one `.crossfade__layer` **ancestor**" is more precise than "around the grid". The Crossfade
  renders two sibling layers, and `PanelContent` adds descendant layers inside each item. Name `RouteSuspense` as the
  concrete hazard: it already exists and wraps other routes.
- D1's hold covers the leaving window only. hel1028's `openDashboard` step 1 (`:74`) is a **bare** anchor that the
  skeleton can satisfy (its own comment says so). Its `Loading panels -> 0` is therefore sound only if the skeleton never
  unmounts and later re-mounts before the real grid arrives. The hold cannot show that. The executor should record this
  as part of the hel1028 verdict, and could optionally note `waitForPanelGrid(page, 2)` as the stricter equivalent in
  sweep.md. This is not a requirement to change hel1028.
- The sweep should explicitly look for **post-mutation re-mounts**: a create/delete/duplicate on a dashboard whose
  `items` is empty or does not match. This is the pattern site (b) shows, and the sweep should not cover only
  post-navigation reads.
