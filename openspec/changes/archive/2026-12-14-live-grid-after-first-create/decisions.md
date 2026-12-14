# HEL-2128 decisions (per site, from probe evidence)

Result: NO spec change was needed. Of the four sites, none is a confirmed silent weak check along its own path.

Method: throwaway probe (HEL-2068's hold, keyed in the route handler: the panels GET is gated after the `POST /api/panels`
response; precondition exactly 1 skeleton stub and a held GET). Output: `probe-red.txt` and `probe-green.txt`. The probe spec
was deleted before each commit. Red evidence would be the probe's failing soft assertion "the bare count element is outside
the skeleton".

## hel968 `:165` (first Add panel, Output picker) - NOT confirmed along the spec's own path, UNCHANGED
The probe showed the stub exists (`bare count=1 skeletonItems=1 first inside skeleton=true`), but it was taken with the spec's
`await expect(picker).toBeHidden()` step removed (the probe dropped it because it timed out under the hold). That timeout is
the refutation, not a harness defect: `OutputPicker.tsx:124-128` calls `onClose()` only after `createPanel(...).unwrap()`, and
`createPanel` awaits `fetchPanels` (`panelThunks.ts:109`). So the picker closes only after the panels GET resolved, and the
spec's bare count runs after that. The evaluator's faithful-path probe (with `toBeHidden`): picker still visible after 2.5 s
under the hold; after release with the leaving skeleton held for 60 s, the DOM right after the picker hid had 2 items
(1 stub, 1 live) and the bare `toHaveCount(1)` did not resolve; a MutationObserver recorded no state with exactly one stub
item; 5 unheld runs had 0 stub-only states at or after the picker hid. So the count can only resolve on the live item.
Also: the spec is quarantined (HEL-991) and fails at `+ Add root` (a control that no longer exists) before reaching :165, so it
cannot be run at all (see `verification.txt`).

## hel910 `:260` (empty-state CTA, Output picker) - NOT confirmed along the spec's own path, UNCHANGED
Same as hel968: the spec's `await expect(picker).toBeHidden()` precedes the bare count and gates it on the panels GET
(same citations, same evaluator result). `:193` (count 3) is out of scope: HEL-2068 `sweep.md` classifies it as not satisfiable by
stubs (items are non-empty by then).

## hel1575 `:45` (first Add Text panel, 1920x1200) - CONFIRMED by the probe, left UNCHANGED (D8 fallback (c))
There is no picker step here: the spec goes from the "Add Text panel" click straight to the bare count. Probe: `bare count=1
skeletonItems=1 bare first inside skeleton=true`, so the pattern is real. But the spec is a regression guard whose only
parameter is the create-to-reload distance (0/300/1200/1800/2400 ms against a ~2.8 s stale window). D8 swap tried (POST
response timestamp, `waitForPanelGrid(page, 1)`, then wait `max(0, delayMs - elapsed)`); per-case measured create-to-reload
distance (anchor: the test process's clock right after the POST response event; 2 repeats):

| case | target | measured |
| --- | --- | --- |
| immediately | 0 ms | 512, 579 ms |
| after 300 ms | 300 ms | 594, 560 ms |
| after 1.2 s | 1200 ms | 1204, 1206 ms |
| after 1.8 s | 1800 ms | 1809, 1806 ms |
| after 2.4 s | 2400 ms | 2407, 2404 ms |

Waiting for the live grid costs ~510-590 ms after the create response, so the `0` case moves to ~545 ms, past the `300` case's
target (300 ms), and the two earliest cases collapse into one. D8's fallback trigger fires, so the swap was reverted and
`:45` is unchanged: the weak count remains, but the guard's distances (its only source of red power) are preserved.
The 2.4 s case stayed inside the ~2.8 s window.

## hel1392 `:59` (`setViewport` desktop branch, count 2) - NOT confirmed, UNCHANGED
Not a create site. Probe (spec's own path: desktop load, PHONE width, `spaNavigate` away and back, then DESKTOP, GET held from
the navigation back): no panels GET fired on the navigation back (0 fired, 0 held), `bare count=2 skeletonItems=0 bare first
inside skeleton=false Loading panels=0` at desktop. Code check: `showPanelGridSkeleton` (`panelListGates.ts:53`) requires
`!panelsMatchDashboard(items, selectedDashboardId)`; the 2 panels are already loaded for that dashboard, so no skeleton can
mount. The probe omitted the spec's mid-flow Output edit/run steps; they do not alter the panel list for this dashboard.
