## Context

HEL-2068 (`openspec/changes/archive/2026-12-13-e2e-crossfade-race-sweep/`) confirmed, by probe, that the FIRST panel
create on an empty dashboard re-mounts `PanelGridSkeleton` (`createPanel` -> `fetchPanels.pending` while `items` is
empty; `showPanelGridSkeleton` in `frontend/src/features/panels/ui/panelListGates.ts:53` requires
`!panelsMatchDashboard`), with one stub at the saved position. Its `sweep.md` listed four follow-up sites; this change
handles them. `waitForPanelGrid(page, n)` (`e2e/support/panelGridReady.ts`) waits for `n` live-layer items, then for
`Loading panels` -> 0, so it cannot resolve while the skeleton is mounted (HEL-2068 `probe-green.txt`).

Sites re-derived on 4abc5f5d4 (unchanged from f1d7f7a7a):
- `e2e/hel1575-reload-after-edit.spec.ts:45` - first Add Text panel on an API-seeded empty dashboard, 1920x1200.
- `e2e/hel968-multi-root-editor-flow.spec.ts:165` - first Add panel (Output picker) after `goto("/dashboards")`.
- `e2e/hel910-pipeline-to-dashboard-flow.spec.ts:260` - empty-state CTA Add panel (Output picker), `goto("/dashboards")`.
- `e2e/hel1392-remount-staleness.spec.ts:59` - NOT a create site: `setViewport()`'s desktop branch, bare count 2, called
  at `:202`/`:216` after `spaNavigate` back to a 2-panel dashboard and a viewport change.

## Goals / Non-Goals

**Goals:** for each site, probe-confirm (or refute) that the bare count can resolve on a skeleton stub; swap confirmed
sites to `waitForPanelGrid`; keep red evidence; each changed spec stable at `--repeat-each=10 --workers=2`.

**Non-Goals:** product code changes; changes to `panelGridReady.ts`; any site outside these four.

## Decisions

- D1 Probe method = HEL-2068's hold, in a throwaway probe spec (`e2e/hel2128-probe.spec.ts`, deleted before commit):
  route the dashboard's panels GET; arm the gate only AFTER the `POST /api/panels` response (order-keyed, not a request
  count), assert the precondition (exactly 1 skeleton stub mounted), then evaluate whether the element the bare count
  resolved on has `closest(".crossfade__skeleton")`. Add `.crossfade__skeleton--leaving { transition-duration: 60s
  !important; }` only where a released-but-held reading is needed. Key the hold inside the route handler itself: a flag
  set from `page.on("response")` for the `POST /api/panels`, checked when the panels GET arrives, plus the precondition
  "exactly 1 skeleton stub", so a GET that slips through is a failed precondition, never a silent non-hold. Red evidence is the probe's failing soft assertion
  ("bare count element is outside the skeleton" -> false), never a claim that the spec itself went red.
- D2 The probe reproduces each create site's own UI path from the point the dashboard is opened: the same navigation
  (`/dashboards/:id` for hel1575, `goto("/dashboards")` + heading for hel968/hel910), the same Add panel button and
  picker option, the same viewport. Seeding before that point (dashboard, source, pipeline, Output) is done by API: the
  multi-root union editor steps in hel968 do not touch dashboard panel state, so an API-seeded Output is equivalent.
  If a site's path does not produce a skeleton re-mount (e.g. `/dashboards` resolves a different selected dashboard),
  the probe records that and the site is left unchanged.
- D3 hel1392 is probed on its own terms (the ticket's POST-gated hold does not apply): hold the panels GET across the
  `spaNavigate` back to the dashboard at `:192` and the `setViewport(DESKTOP)` at `:202`/`:216`, and record whether a
  skeleton is mounted when the bare count 2 resolves, plus the code check (`showPanelGridSkeleton` needs items not
  matching the dashboard; the 2 panels are already loaded). The `:192` navigation runs at PHONE width and the spec then
  waits for the mobile stack: the probe records whether a panels GET fires at all on that navigation and whether it is
  released before `:202`; if none fires, the hold proves nothing and the code check is the evidence. Not confirmed -> unchanged, reason in `decisions.md`.
  Confirmed -> the desktop branch of `setViewport` becomes `waitForPanelGrid(page, 2)`.
- D4 Replacement: `await waitForPanelGrid(page, n)` with its default 15 s timeout (hel1575's bare count already used
  15 s; hel968/hel910 used the 5 s expect default, so the swap only lengthens the ceiling). All swapped sites run at
  desktop widths (hel1575 1920; hel968/hel910 the config default 1280x720; hel1392 DESKTOP branch only), which
  `waitForPanelGrid` requires. Import from `./support/panelGridReady`.
- D5 Green evidence: after the swap, the same probe under the hold shows `waitForPanelGrid` does NOT resolve while the
  stub is mounted (TIMED_OUT) and resolves after release. Then each changed spec runs `--repeat-each=10 --workers=2`;
  each examined-but-unchanged spec runs once. Output saved as `.txt` in the change dir.
- D6 Red-first ordering (C12): the red probe output is committed as `.txt` before any spec edit.
- D7 hel1575's post-reload bare count at `:49` already follows `waitForPanelGrid(page, 1)` and is left as is.
- D8 hel1575 is a regression guard whose only parameter is the create-to-reload distance (`0/300/1200/1800/2400 ms`,
  against a ~2.8 s stale browser-copy window: `openspec/changes/archive/2026-10-15-persistent-dashboard-tabs-palette/
  ci-fix-cycle.md:195,203`). A plain swap would push every reload later by the GET plus the skeleton's leaving fade
  (~280 ms). So the swap keeps the distances measured from the create (skeptic-design-1 option (a)): capture the time
  the `POST /api/panels` response arrives (a `page.waitForResponse` armed before the click), `await
  waitForPanelGrid(page, 1)`, then wait `Math.max(0, delayMs - (Date.now() - createdAt))` before `page.reload()`. The
  `0` case now reloads just after the live grid is up, not while the GET may still be pending; that is stated in
  decisions.md. The executor records, per case, the measured create-to-reload distance (a timing log from a probe run
  or a temporary `console.log`, not committed) in decisions.md and shows every case is still inside the ~2.8 s window.
  Fallback (option (c)): if any measured distance leaves the window, or the `0` case's distance reaches the `300` case's
  target, hel1575 `:45` is left unchanged with that measurement as the reason.
- D9 hel910 `:193` (count 3) is out of scope: HEL-2068 `sweep.md` classifies it as not satisfiable by stubs (items are
  non-empty by then); decisions.md says so in one line.

## Risks / Trade-offs

- Request budget: `--repeat-each=10` of a spec that shares one user can approach the 120/min `/api` limit. hel1575 and
  hel910/hel968 register a user per test; verify, and give per-test users if a 429 appears (a 429 is a finding).
- A probe spec left in the tree would run in CI: it must be deleted, and `git status` checked, before every commit.
- Lane-private DB and servers per the driver constraints; the probe and every Playwright run export the lane
  `DATABASE_URL`.

## Planner Notes

- Self-approved: `skip_specs: true` (test-only, no behaviour change).
- Self-approved: hel1392 treated as "probe on its own terms" (D3) rather than forcing the POST-gated hold that cannot
  apply there; the ticket's AC explicitly allows leaving an unconfirmed site unchanged with a reason.
