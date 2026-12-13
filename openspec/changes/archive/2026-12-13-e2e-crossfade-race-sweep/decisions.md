# HEL-2068 decisions (per read site, from probe evidence)

Method: throwaway probe (HEL-2064's hold: gate the panels GET, wait for the painted skeleton, add
`.crossfade__skeleton--leaving { transition-duration: 60s !important; }`, release). Output: `probe-red.txt`
(before the change) and `probe-green.txt` (after). The probe spec was deleted before commit.

## hel1260 `settledGridItemBox` (`:37`)

### Sites (a) and (c): orphan test, after `waitForPanelGrid(page, 1)` (navigation) and after `page.reload()` + `waitForPanelGrid` -- CANNOT measure the skeleton, unchanged
- Navigation under the hold: bare `.react-grid-item` `.first()` IS inside `.crossfade__skeleton` (the window exists), but
  `waitForPanelGrid(page, 1)` TIMED_OUT with `Loading panels` count 1 (probe-red.txt, `[orphan navigation]`). The read at
  `:120`/`:124` only runs after that wait passes, i.e. after the skeleton layer is unmounted.
- Reload: with the warm cache no skeleton is mounted at all (`cls: null`, 0 skeleton items); the wait passed and the probe
  asserted `.crossfade__skeleton` count 0 and bare first not in skeleton. Same ordering protects `:178`.

### Site (b): UI-create test, `toHaveCount(1)` (`:169`) then `settledGridItemBox` (`:174`) -- CAN measure the skeleton, changed
Mechanism confirmed (skeptic-design-1 CR1): the skeleton RE-MOUNTS after the create (`createPanel` -> `fetchPanels.pending`
on an empty `items`), one stub at the saved position.
- Gated post-create GET (order-keyed on the `POST /api/panels` response, precondition exactly 1 skeleton stub): bare
  `.react-grid-item` count == 1 AND that element is inside `.crossfade__skeleton` (`[site b gated]`, red assertion FAILED
  as intended). So the `:169` count passes on the stub.
- After release under the hold: bare count = 2, `.first()` is inside the skeleton (`[site b released+held]`, red
  assertion FAILED). So the `:174` read at `:37` can measure the stub. Tier-1 stubs are pixel-exact, so the spec stays
  green: a silent false green, as the design predicted; this is not a spec-went-red claim.

Which edit closes which window:
- `:169` bare count -> `await waitForPanelGrid(page, 1)`: closes the window. The wait's step 1 needs a live-layer item
  (none while the post-create GET is gated: green probe `[green gated]` TIMED_OUT) and step 2 needs `Loading panels` ->
  0 (still 1 under the held skeleton: `[green held]` TIMED_OUT, Loading panels=1). So `:174` can no longer run while the skeleton is mounted.
- `settledGridItemBox` -> `LIVE_GRID_ITEMS`: belt-and-braces; independently resolves outside the skeleton with a real box
  while the skeleton is held (`[green held] live box=...`).

## hel1028 `openDashboard` (`:70-81`), `boxOf`/`settledBox`/`expectBox` -- CANNOT measure the skeleton, unchanged
- Under the hold: the bare anchor at `:74` (`toHaveCount(2)`) IS satisfied by the skeleton alone (`first inside
  skeleton=true`, the bare-anchor limit D6), but `Loading panels -> 0` at `:79` TIMED_OUT with skeleton items=2. `openDashboard`
  returns only after the skeleton is unmounted; every `boxOf` read follows it.
- D6 limit (unmount then re-mount before the real grid): code check -- `showPanelGridSkeleton` (`panelListGates.ts:53-58`)
  requires `!panelsMatchDashboard(items, selectedDashboardId)`. The spec seeds 2 panels, so once the grid is up `items`
  match and no refetch (`useLayoutSave.refetchPanelsIfLayoutNamesUnknown`, create/duplicate/swap thunks, which this spec
  does not call) can re-arm the skeleton. The spec has no create/delete/duplicate. The xs test asserts 0 grid items and reads no box.
- The bare `:74` anchor could be `waitForPanelGrid(page, 2)`; not required and not changed (no race to close).
