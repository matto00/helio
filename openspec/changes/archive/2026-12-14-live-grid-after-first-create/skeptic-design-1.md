## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4abc5f5d4882bf5a8891d3032ea9e346cbf1aacf (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ... branch=task/live-grid-after-first-create/HEL-2128`.
- Site lines on 4abc5f5d4 (grep `react-grid-item`): hel1575 `:45` (`toHaveCount(1, 15_000)`) and `:49` (after
  `waitForPanelGrid`), hel968 `:165`, hel910 `:193` (count 3) and `:260`, hel1392 `:59` inside `setViewport`. All match the
  design's claims. hel1392 `setViewport(page, DESKTOP)` is called at `:202` and `:216` (and `PHONE` at `:154`/`:219`); the
  design is right that `:59` is not a create site, so the ticket's framing does not fit it and D3 handles that honestly.
- `showPanelGridSkeleton` is at `frontend/src/features/panels/ui/panelListGates.ts:53` and requires
  `!panelsMatchDashboard(items, selectedDashboardId)`: matches the design's mechanism claim.
- `waitForPanelGrid` (`e2e/support/panelGridReady.ts`): live-layer count, then `Loading panels` -> 0, 15 s default,
  desktop only. Matches D4/D5.
- Viewports: hel1575 sets 1920x1200; hel968 first test and hel910 second test set none, and `playwright.config.ts`'s
  `use` has no viewport, so Playwright's 1280x720 default applies (D4 is right); hel1392 DESKTOP = 1400x900.
- Prior art: HEL-2068 `sweep.md` lists exactly these four as follow-up candidates (hel910 `:193` count 3 classified as
  not satisfiable by stubs, so leaving it out is correct); `decisions.md` shows the POST-order-keyed hold worked there.
- Per-test users for `--repeat-each`: hel968 (`registerAndLogin` per test) and hel910 (`registerUser` per test) and
  hel1575 (`registerAndLogin` per test): each repeat registers a fresh user, so the 120/min budget risk is low.
- File sizes: 54 / 226 / 264 / 242 lines; a one-line import plus swap keeps all under 400.
- No placeholders/TBDs; proposal, design and tasks agree; `skip_specs: true` justified (test-only, no contract change).

### The gap: hel1575's swap changes the guard's own timing variable

hel1575-reload-after-edit is a regression guard whose ONLY parameter is the distance from the create to the reload
(`0 / 300 / 1200 / 1800 / 2400 ms`). Its origin record
(`openspec/changes/archive/2026-10-15-persistent-dashboard-tabs-palette/ci-fix-cycle.md:195,203`) says the stale window
was "after the create the stored entry was `panels: 0, own: <the write>`; 2.8 s later `panels: 1`", and that the spec
"reloads at 0 / 0.3 / 1.2 / 1.8 / 2.4 s after the create; 4 of 6 fail on the old code".

Today the `:45` bare count can resolve on the skeleton stub, i.e. before the post-create panels GET returns, so the
delay is measured from roughly the POST. `waitForPanelGrid` waits for that GET AND for the skeleton layer to unmount,
which waits out the leaving fade (`--motion-duration-standard: 280ms`, `frontend/src/theme/theme.root.css:84`,
`shared/ui/Crossfade.css:31-38`). Every reload therefore moves at least ~300 ms later: the "immediately" case can no
longer reload while the GET is pending, and the "after 2.4 s" case lands at roughly 2.7+ s against a 2.8 s window. The
design (D4, D7, Risks) treats this as an identical one-line swap and never considers it. The ticket's AC3
(`--repeat-each=10` green) cannot detect a guard that has silently lost red power: green is what a weakened guard looks
like.

### Verdict: REFUTE

### Change Requests

1. design.md (new decision, referenced from tasks 3.1 and 4.x): state how the hel1575 swap preserves the guard's
   create-to-reload distances. Acceptable options, pick one and say why:
   (a) keep the distances measured from the create: timestamp the `POST /api/panels` response, `await
   waitForPanelGrid(page, 1)`, then wait `max(0, delayMs - elapsed)` before the reload, and record per case the measured
   create-to-reload distance in decisions.md (state that the `0` case now reloads after the GET, not during it);
   (b) keep the plain swap but record the measured create-to-reload distance for every case and show each is still
   inside the stale window (the 2.4 s case especially), with the reasoning; or
   (c) leave hel1575 `:45` unchanged with that reason (the AC allows "leave unchanged, with a reason").
   Add a task that records the measured distances (from the probe or a timing log) in decisions.md. Proving red against
   the pre-fix code is NOT required by this ticket; the record of the distances is.

### Non-blocking notes

- D1: order-keying the hold on the `POST /api/panels` response observed in the test process can race the browser's
  follow-up GET. HEL-2068's probe worked this way, but key it in the route handler itself (a flag set from a
  `page.on("response")` for the POST, checked when the GET arrives, and the precondition "exactly 1 skeleton stub")
  so a GET that slips through is a failed precondition, not a silent non-hold.
- D3 (hel1392): the hold across the `:192` `spaNavigate` runs at PHONE width, and the spec's next lines wait for the
  mobile stack and a "North" cell; say explicitly in the probe whether the GET is released before `:202`, and record
  whether a panels GET fires at all on that navigation (if none fires, the hold proves nothing and the code check is
  the evidence).
- hel910 `:193` (count 3) is outside the ticket; one line in decisions.md saying so (citing sweep.md) avoids a reviewer
  asking.
