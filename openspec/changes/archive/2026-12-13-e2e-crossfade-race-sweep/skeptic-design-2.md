## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: HEAD ca6cec4d31a671391847ea9546cf250dfe2cc33a (change dir untracked). I only read code. I started no
servers and no processes. Constraints file read in full.

### What I verified (with evidence)

- **Round-1 CRs 1-4 are addressed in the text.** The Context and D2 now name the post-create re-mount. D2 gates the
  post-create GET. D3 names the red artifact and the exact change. D4 and D5 adopt the round-1 notes.
- **Site (b) mechanism: confirmed in code.**
  - `panelThunks.ts:107-109` runs `adoptPlacedLayouts`, then `markDashboardPanelsStale`, then `await fetchPanels`.
  - `panelPlacement.ts:29-48` appends one item per breakpoint locally.
  - `panelsLifecycleCases.ts:41-43` (`fetchPanels.pending`) sets `status="loading"` and leaves `items` (`[]`) alone.
  - `panelsMatchDashboard` (`panelsSlice.ts:220`) is false for `[]`, so `showPanelGridSkeleton`
    (`panelListGates.ts:53-58`) is true.
  - `Crossfade.tsx:47-51` sets `skeletonGone=false` on the loading restart. The skeleton layer renders before the
    content layer (`:97-115`), and the content layer unmounts while loading (`keepContentMounted` is not passed at
    `PanelList.tsx:~296`).
  - Tier-1 stubs come from the active breakpoint's saved entries (`panelGridSkeletonStubs.ts` docblock, tier 1). The
    re-mounted skeleton therefore holds exactly one stub at the saved position.
  - The bare `toHaveCount(1)` at `hel1260-orphan-owner-repair.spec.ts:169` can pass on that stub alone, and
    `settledGridItemBox` `.first()` (`:37`) can read it while it fades. The design's "silent false green" framing is
    correct.
- **hel1260 sites (a)/(c)** (`:104,120`, `:123-124`, `:177-178`): each follows `waitForPanelGrid`, whose step 1 matches
  only the live grid and whose step 2 means the skeleton is unmounted (`panelGridReady.ts:31-38`). The design's
  reading holds.
- **hel1028 enumeration.** The design's list is correct:
  - Every `boxOf`/`settledBox`/`expectBox` read (`:208-230`, `:256-259`, `:284-291`) follows `openDashboard`
    (`:70-81`). `openDashboard` waits for `Loading panels` -> 0 after a bare count. The bare anchor at `:74` is noted
    in D6.
  - The container read (`:201-204`) uses the aria-hidden filter.
  - The xs test (`:310-314`) uses `waitForPanelStack` and asserts 0 grid items, so it has no box read.
  - `dragPanel`'s `.panel-grid-card__handle` `.first()` (`:127`) runs after `openDashboard`.
  - D6 asks the executor to check whether anything refetches panels. That is the correct open question.
- **D4 JSDoc wording.** `RouteSuspense` wraps only `/admin/usage` and the three proposal-review routes
  (`AppRoutes.tsx:135-163`). `/dashboards/:id` is the bare `DashboardRoute` (`:122`). The caveat is accurate today,
  and its wording matches the existing `LIVE_STACK_ITEMS` note (`panelGridReady.ts:44-46`).
- **D5 sweep.** It covers reads after a navigation and after a mutation that re-mounts the skeleton, plus bare
  positive anchors. The classification is adequate.
- **The red-first artifact is well-defined and honest.** D3 says the spec stays green, and the red is the probe's
  `closest(".crossfade__skeleton")` assertion. That matches the HEL-2064 precedent
  (`hel2064-live-grid-locator.spec.ts:46-55`).
- **The green artifact is not well-defined. This is the blocking finding.** D3 says: "Green evidence: the same probe,
  with the spec's new locator/wait, asserts the read resolves outside the skeleton."
  - Under the probe's own 60 s leaving hold, the new wait at `:169`, `waitForPanelGrid(page, 1)`, cannot finish. Its
    step 2 needs `Loading panels` -> 0, and the held skeleton keeps that label mounted for 60 s, past the wait's
    15 s timeout (`panelGridReady.ts:34,37`).
  - So "the same probe with the new wait" times out before any read runs. As written, the green step cannot be
    carried out.
  - An executor then has to improvise. It might drop the hold for the green run, which gives a timing-dependent,
    vacuous green. Or it might record a timeout as "green" without saying what that timeout proves. Either one is
    evidence-shaped non-evidence.
  - The probe property that actually makes the fixed site safe is: "while the skeleton is held, the new `:169` wait
    does not resolve, and `LIVE_GRID_ITEMS.first()` resolves outside the skeleton with a real box". That needs to be
    stated as the green.
- **Gating "the second panels request" is fragile.** `main.tsx:117` mounts the app in `React.StrictMode`, and the
  e2e runs against the Vite dev server. Whether the initial load issues one or two panel GETs depends on
  `fetchPanels`'s `condition` and on effect timing (the HEL-1575 hydrate path). A handler that counts requests can gate
  the wrong one. Gating on order (any panels GET issued after the `POST /api/panels` response) does not depend on that
  count.

### Verdict: REFUTE

### Change Requests

1. **D3 (and tasks 3.1): define the site (b) green artifact so that it can actually run under the hold.** Replace
   "the same probe, with the spec's new locator/wait, asserts the read resolves outside the skeleton" with an
   explicit sequence. The probe holds the post-create skeleton exactly as it does for the red run, then asserts:
   - (a) `LIVE_GRID_ITEMS` `.first()` resolves with `closest(".crossfade__skeleton") === null` and has a non-null box.
     This is the green for the `:37` switch.
   - (b) the new `:169` wait, `waitForPanelGrid(page, 1)`, does **not** resolve while the held skeleton is mounted:
     a short, bounded attempt is expected to fail, or equivalently `getByLabel("Loading panels")` still has count 1.
     This is the green for the `:169` change: the wait cannot pass on the stub.
   Optionally, (c) end the hold (or let the skeleton unmount) and show the wait then resolves. State that the hold
   must stay in place for (a) and (b). A green taken without the hold proves nothing.
2. **D2 (and task 2.2): key the gate on order, not on request count.** Pass through every panels GET until the
   `POST /api/panels` (the create) has responded, and gate the first panels GET after it. Do not hard-code "the second
   request". StrictMode in dev (`main.tsx:117`) and the hydrate/restore path make the initial-load request count
   unreliable. The probe should also assert its precondition: a `.crossfade__skeleton .react-grid-item` count of
   exactly 1 while the gate is held.

### Non-blocking notes

- After the `:169` change, the `:37` `LIVE_GRID_ITEMS` switch is belt-and-braces for site (b), since the skeleton is
  already gone. Keeping it is fine. The decisions record should say which edit closes which window.
- For hel1028, the sweep may record `waitForPanelGrid(page, 2)` as the stricter equivalent of `openDashboard`'s
  `:74-80`. No change is required (D6).
