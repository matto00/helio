## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 4abc5f5d4882bf5a8891d3032ea9e346cbf1aacf (planning artifacts untracked in the change dir). No servers
or Playwright started.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ... branch=task/live-grid-after-first-create/HEL-2128`.
- Round-1 CR1 (hel1575 timing) is addressed by new D8 plus tasks 3.1a/3.1b. D8 picks option (a): time the
  `POST /api/panels` response (`page.waitForResponse` armed before the click), `waitForPanelGrid(page, 1)`, then
  `Math.max(0, delayMs - elapsed)` before `page.reload()`. It states that the `0` case now reloads after the GET, and
  requires the measured per-case distances in decisions.md. The fallback to option (c) has a concrete trigger: a
  distance outside the ~2.8 s window, or the `0` case reaching the `300` case's target. That trigger catches the
  failure mode where cases collapse when GET + fade exceeds 300 ms. Checked against the tree:
  - `e2e/hel1575-reload-after-edit.spec.ts:14-20` has delays 0/300/1200/1800/2400, `:45` is the bare count (15 s),
    `:46` is `waitForTimeout(delayMs)`, `:47` is `reload`, and `:48-49` already follow `waitForPanelGrid` (D7 is correct).
  - Add Text panel posts to `/api/panels` (`frontend/src/features/panels/services/panelService.ts:51`), so the
    `waitForResponse` anchor exists.
  - The ~2.8 s window and the 0/0.3/1.2/1.8/2.4 s distances are cited correctly
    (`openspec/changes/archive/2026-10-15-persistent-dashboard-tabs-palette/ci-fix-cycle.md:195,203`).
- Round-1 non-blocking notes are folded in. D1 now keys the hold in the route handler and treats a GET that slips
  through as a failed precondition. D3 records whether the `:192` navigation fires a panels GET at all, and whether
  that GET is released before `:202`. D9 adds the one line for hel910 `:193`.
- Site lines re-checked: hel968 `:165`, hel910 `:193` (count 3) and `:260`, and hel1392 `:59` inside `setViewport`.
  `setViewport(DESKTOP)` is called at `:202`/`:216`, `spaNavigate` at `:192`. All match the design.
- Mechanism: `showPanelGridSkeleton` at `frontend/src/features/panels/ui/panelListGates.ts:53-58` requires
  `!panelsMatchDashboard(items, selectedDashboardId)`. The `waitForPanelGrid` helper in `e2e/support/panelGridReady.ts:41-48`
  does a live-layer count, then waits for `Loading panels` to reach 0 (15 s default, desktop only). Both match the design.
- Prior art: HEL-2068 `decisions.md` used the same POST-order-keyed hold with the precondition of exactly one stub, so
  the probe method is proven.
- Proposal, design and tasks agree with each other. There are no placeholders or TBDs. All three ACs are covered:
  probe and red (2.1-2.5), swap or leave-with-reason (3.1-3.1b), and repeat-each (4.1). Red-first ordering is in
  D6/2.5, and probe-spec deletion is in C1/2.5/3.2.

### Verdict: CONFIRM

### Non-blocking notes

- D8 measures elapsed time in the test process from the POST response. The 2.8 s window in the origin record is
  measured from the browser's own-write record. The gap is small (one response hop), but decisions.md should say which
  anchor it uses.
- If the fallback fires for hel1575, the AC's "leave unchanged, with a reason" covers it. Include the measured numbers
  in the reason, not just the rule.
