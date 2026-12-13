## Context

See proposal.md - Why. `PanelList` wraps the grid in one `Crossfade` (`frontend/src/features/panels/ui/PanelList.tsx`
~:296): while panels load, `PanelGridSkeleton` (`aria-label="Loading panels"`) renders its own react-grid-layout inside
`.crossfade__layer.crossfade__skeleton`; when loading ends the skeleton stays mounted (aria-hidden, inert, class
`--leaving`) until its opacity `transitionend`, and it precedes the live layer in the DOM. So a bare `.react-grid-item`
/ `.react-grid-layout` `.first()` read inside that window resolves to a skeleton stub.

`e2e/support/panelGridReady.ts` already has `LIVE_GRID_ITEMS` / `LIVE_GRID` (HEL-1633/HEL-2064) and `waitForPanelGrid`,
whose step 2 (`getByLabel("Loading panels")` -> 0) means the skeleton layer is UNMOUNTED (getByLabel does not filter
aria-hidden). `e2e/hel2064-live-grid-locator.spec.ts` holds the skeleton deterministically: gate the panel-list
response, wait for the skeleton grid, add `.crossfade__skeleton--leaving { transition-duration: 60s !important; }`,
then release.

Read sites under question (claims from the ticket, to be verified by the executor):
- hel1260 `settledGridItemBox` (~:37), called (a) after `waitForPanelGrid(page, 1)` in the orphan test, (b) in the
  UI-create test after `goto` + Add panel + bare `toHaveCount(1)` (~:169) with NO skeleton-unmount wait, and (c) after
  `page.reload()` + `waitForPanelGrid` in both tests.

Site (b) mechanism (skeptic-design-1 CR1; to be confirmed by the probe): the skeleton **re-mounts after the create**,
not on the initial load. `createPanel` (`panelThunks.ts`) calls `adoptPlacedLayouts` (`panelPlacement.ts`), writing one
layout entry per breakpoint locally, then `markDashboardPanelsStale` and `fetchPanels`. `fetchPanels.pending`
(`panelsLifecycleCases.ts`) sets `status = "loading"` with `items` still `[]`, so `showPanelGridSkeleton`
(`panelListGates.ts`) is true again and `Crossfade` re-mounts the skeleton (it sets `skeletonGone=false` when loading
restarts). The layout now has one entry, so the skeleton is tier 1 with exactly ONE stub at the panel's saved position
(`panelGridSkeletonStubs.ts`, `DesktopPanelGridSkeleton.tsx`). During the post-create `GET /panels` round trip the bare
`.react-grid-item` count is 1 and is that stub, so `toHaveCount(1)` at ~:169 can pass on it; while it fades it precedes
the real item, so `.first()` at ~:37 can read it. Tier-1 stubs are pixel-exact, so the read box equals the real box and
the spec still passes: a **silent false green**, not a red.
- hel1028 `boxOf`/`settledBox`/`expectBox` (~:84), called after `openDashboard`, which waits for `Loading panels` -> 0
  before returning; later reads follow drag/resize/undo with no navigation. The container read uses
  `.panel-grid:not([aria-hidden='true'] *)`.

## Goals / Non-Goals

**Goals:** a per-read-site, evidence-backed verdict for both specs; a locator switch only where a read can happen while
the skeleton is mounted; the JSDoc caveat; a sweep list.

**Non-Goals:** fixing sweep hits that need more than the identical locator swap; any product code change.

## Decisions

**D1 - "Can measure the skeleton" is decided by a probe, not by reading.** For each read site, run a throwaway probe
spec (not committed; output kept as `.txt` evidence in the change dir) that applies HEL-2064's hold on the spec's own
navigation path and asserts, at the moment the spec's read would run, whether `.crossfade__skeleton` is mounted and
whether the bare locator resolves inside it. A site whose own preceding wait cannot pass while the skeleton is mounted
(e.g. `Loading panels` -> 0 times out under the hold) cannot measure it. Alternative rejected: switching every bare
locator defensively; the ticket and driver say change nothing where there is no race, and a needless edit hides the
reasoning.

**D2 - Site (b): hold the POST-CREATE panels request.** A hold on the initial navigation does NOT decide site (b): the
one-stub window is the post-create, un-gated `GET /api/dashboards/:id/panels`, so the outcome would depend on timing.
The gate is keyed on ORDER, not request count (StrictMode in dev and the hydrate/restore path make the initial-load
count unreliable): pass every panels GET through until the `POST /api/panels` response has arrived, and gate the first
panels GET after it. The probe asserts its precondition (a `.crossfade__skeleton .react-grid-item` count of exactly 1
while the gate is held), adds the HEL-2064 leaving-hold style, then releases. At the moment of
the ~:169 count and of the ~:37 read, it asserts via `el.closest(".crossfade__skeleton")` (as
`hel2064-live-grid-locator.spec.ts` does) whether the bare locator resolves inside the skeleton.

**D3 - Red-first evidence and the exact change.** The spec's own assertions stay GREEN under the hold (stub geometry
equals the real item's), so the committed red `.txt` comes from the probe's failing assertion that the bare locator
resolves outside `.crossfade__skeleton` (i.e. `closest(...) === null` fails), never from claiming the spec went red. If
the probe confirms the mechanism, change in `e2e/hel1260-orphan-owner-repair.spec.ts`: (1) replace the bare
`expect(page.locator(".react-grid-item")).toHaveCount(1, ...)` at ~:169 with `await waitForPanelGrid(page, 1)` (live
anchor, then skeleton unmounted); (2) switch `settledGridItemBox` (~:37) to `page.locator(LIVE_GRID_ITEMS).first()`.
Green evidence (taken WITH the hold still in place; a green without the hold proves nothing): the probe holds the
post-create skeleton exactly as for the red run, then asserts (a) `LIVE_GRID_ITEMS` `.first()` resolves with
`closest(".crossfade__skeleton") === null` and a non-null box (green for the ~:37 switch), and (b) the new
`waitForPanelGrid(page, 1)` does NOT resolve while the held skeleton is mounted: a short bounded attempt fails, and
`getByLabel("Loading panels")` still has count 1 (green for the ~:169 change). Optionally (c) end the hold and show the
wait then resolves. The ~:169 change closes the window; the ~:37 switch is belt-and-braces; decisions.md says which edit
closes which window.
Reuses the existing constants; no new helper. If the probe refutes the mechanism, record that and change nothing.

**D4 - JSDoc caveat wording.** On both `LIVE_GRID_ITEMS` and `LIVE_GRID`: they assume the grid on `/dashboards/:id` has
exactly one `.crossfade__layer` ancestor (the `PanelList` Crossfade). A second, ancestor non-skeleton layer, e.g. if the
route were wrapped in `RouteSuspense` (which already wraps other routes), would make the descendant combinator match the
skeleton's items too; `waitForPanelGrid`'s step 2 is then the backstop. Crossfades inside grid items (`PanelContent`) are
descendants and do not matter. Mirrors the existing `LIVE_STACK_ITEMS` note.

**D5 - Sweep method.** Grep `e2e/**/*.ts` for `.react-grid-item` / `.react-grid-layout` locators read with `.first()`,
`.nth(`, `boundingBox` or a count, and classify each: preceded by `waitForPanelGrid` / `Loading panels` -> 0 (safe), uses
the LIVE_ constants (safe), or neither (candidate). Cover both reads after a navigation AND reads after a mutation that
can re-mount the skeleton (a create/delete/duplicate on a dashboard whose `items` is empty or does not match: the site (b)
pattern). Note where a site's positive anchor is bare (as hel1028 `openDashboard` ~:74 is) and whether
`waitForPanelGrid(page, n)` would be the stricter equivalent. Record in `sweep.md` with file:line and a one-line reason.

**D6 - hel1028 verdict recorded with its limit.** `openDashboard`'s first anchor (~:74) is bare and can be satisfied by the
skeleton; its `Loading panels -> 0` is sound unless the skeleton unmounts and re-mounts before the real grid arrives, which
the hold cannot show. The executor records this in the hel1028 verdict (and checks in the code whether any refetch can
re-arm the skeleton there); it is not a requirement to change hel1028.

## Risks / Trade-offs

- [The hold changes timing the spec never sees] -> the hold only lengthens an existing window; a read that is safe under a
  60 s hold is safe under the real ~200 ms one.
- [Probe left in the tree] -> probes are deleted before commit; `git status` checked by the evaluator.
- [Shared DB] -> lane-private DB per C14 for every server start and Playwright run.

## Planner Notes

- Self-approved: test-only, `skip_specs: true`, no new dependency or architecture.
- If neither spec changes, the "--repeat-each=10" AC is vacuous for changed specs; still run each examined spec once
  green (2 workers) as evidence the verdict was taken against a passing tree.
