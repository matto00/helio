## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `d22f299caa4c41f4fd7b86a71b33f0bfe5859883`. That is the docs-only evaluation-4 commit on top of
`7683b91bc`, the head that PR #1532 CI ran on. The base was resolved live with `resolve-review-base.sh` as
`b6cbf00bdaf5256a1fa9d919a26450d201fec7ef` (origin/main, HEL-2181).

### What I verified (with evidence)

**PR #1532 CI on 7683b91bc is finished and red.** `ci-complete` fails. One failing test in leg `e2e (3)`
(job 155023944685):
- `e2e/hel2043-open-page.spec.ts:142` "panel-update | a title staged on the open page is still shown, and saved, after
  the assistant renames the panel".
- It expected `"Staged by the reader"` and got `["Renamed panel-update-staged","Total"]` after a 15 s poll (spec
  line 160).
- Raw log: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf2-ci-e2e3.log`.

**The failure is deterministic and caused by this PR.**
- I reproduced it locally on HEAD, failing 2 of 2 (`--repeat-each=2`, lane DB `helio_hel2185`, port 7617):
  `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf2-hel2043.txt`.
- The same test passed on main at the base: main CI run 50258200911, job 155009979643, `✓ 140 … hel2043-open-page.spec.ts:142:5 (12.1s)`.
- It is not on any flake list in the brief.
- **Root cause, read from the code:**
  - The test stages a title on `/dashboards/<id>` and then calls `clientNavigate(page, "/dashboards")`. It relies on the
    panel grid unmounting at that moment, because the unmount flush (`usePanelUpdatesFlush`/`useLayoutSave`) is what
    writes the staged title.
  - On main, `/dashboards` rendered `<PanelList/>` and `/dashboards/:id` rendered `<DashboardRoute/>`. Those are
    different element types, so the grid unmounted and the flush ran.
  - f86c3a4f6 made both routes render `DashboardRoute` (`frontend/src/app/dashboardViewRoutes.tsx:18-19`) for exactly
    this reason: so the grid does NOT unmount. `useBareRouteRedirect` then sends the bare URL straight back to
    `/dashboards/<id>`.
  - Nothing unmounts and nothing flushes. The staged title waits for the 30 s auto-save, which is longer than the 15 s poll.
- **I reproduced the user-facing effect in the running app.** At 1280x800 I renamed a panel on `/dashboards/<A>`, then
  clicked the sidebar "Dashboards" link.
  - The URL came back to `/dashboards/<A>`.
  - "Unsaved changes" plus "Save now" were still shown, and the staged title was still on screen.
  - The server still had the old title 2 s later.
  - This is not data loss: the edit stays staged and Save now / auto-save / a real leave still write it. But it is a
    behaviour change from main, which flushed on that click, and it is not recorded in design.md.

**The original CI failure mode is gone in CI.**
- I went through every e2e leg of run 50262294512. All 16 variants of the four chart specs that failed before pass:
  hel1305:46, hel1306:45, hel1508:119 and hel1517:112.
- All 17 hel2185 tests pass.
- Aggregate: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf2-ci-allegs.txt`.

**My own remount probe** (scratch spec, lane DB, 1280x800, CPU throttled 1x and 6x, 5 repeats each):
- A MutationObserver installed before `goto("/dashboards")` saw no `.panel-list` removal across the bare-to-id redirect.
- It saw no removal of any populated grid card. The only removals were empty `busy` loading-placeholder grid items.
- Control: leaving to `/home` registered 9 removals, so the observer does see removals.
- Output: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf2-probe-out.txt`.
- The probe's own pass/fail assertion was too strict, because it counted placeholders. I read the recorded removals
  instead.

**Acceptance criteria, traced:**
- **AC1:** `useRouteFollowsSelection.ts:63-78` pushes `/dashboards/<id>` when the selection moves away from a URL that
  was in step with it. Confirmed live:
  - 412x915 title sheet pick: history went from 6 to 7 and the URL moved to `/dashboards/<Beta>`
    (`…/skf2-sheet-412-picked.png`).
  - 915x412 list pick: the URL moved to `/dashboards/<Alpha>` (`…/skf2-list-915-picked.png`).
- **AC2:** Back from the sheet pick returned to `/dashboards/<Founder>` with Founder shown (live). The `popstate`
  handler (`:44-56`) covers a fast Back.
- **AC3:** reload is covered by the picks spec (list at 1280 and 915). It passes locally and in CI.
- **AC4:** the enumeration is in proposal.md. The first-run drop zone renders on bare `/dashboards` with an empty
  workspace (`…/skf2-bare-empty-1280.png`). A template first run lands on `/dashboards/<new>` with `history.state.usr.firstRun`
  intact (live). The refine bar is tier-gated (`FirstRunRefineBar.tsx:15`), so this free-tier user doesn't see it,
  same as on main.
- **AC5:** the e2e specs exist with committed red runs. Locally, 33/33 pass across the hel2185 specs and the four chart
  specs (`…/skf2-e2e.txt`).

**The bare branch of DashboardRoute is unchanged in behaviour from main.**
- `!bare &&` skips the routed loading, failed and not-found states.
- `firstRun` is `null` on bare.
- Bare then renders `<PanelList/>`, the element main served at `/dashboards`. Loading, empty, the drop zone and
  "No dashboard open" therefore still come from PanelList.

**UI:** this PR changes no CSS and no visuals. The sheet, list and empty states render as on main, in the dark theme at
412x915, 915x412 and 1280x800. Light parity is not affected by a routing-only diff.

**Evaluator's AppRoutes mutation note (M2):** acceptable on its own as non-blocking. A regression would need a
structural edit: dropping `{dashboardViewRoutes}` from `AppRoutes.tsx`. Since this round is REFUTE anyway, the
one-line source assertion is a cheap add (see notes).

**Cleanup:**
- Servers stopped with `stop-servers.sh`, and both ports are free.
- The MCP-created user was deleted by exact id with `buildUserDeleteSql`. 0 `@example.test` users remain in
  `helio_hel2185`.
- A stray `test-results/` that my probe wrote to the main checkout root was removed by exact paths (gitignored).

**Gate defect:** evaluation-4 ran only 35 targeted e2e tests and declared CI "NOT part of this verdict". No gate
covered the rest of the e2e suite at the new routing shape. That is how a deterministic red in an unrelated-looking
sibling spec reached this gate.

### Verdict: REFUTE

### Change Requests

1. **Make `e2e/hel2043-open-page.spec.ts:142` green, and record the behaviour change that broke it.** CI on
   7683b91bc is red on it, and it fails 2 of 2 locally.
   - **Cause:** since f86c3a4f6, going from `/dashboards/<id>` to `/dashboards` (the sidebar "Dashboards" link, or
     `clientNavigate` at spec line 159) no longer unmounts the panel grid. Staged panel edits are therefore no longer
     flushed at that moment.
   - **Pick one:**
     - (a) Keep the new behaviour. Change the spec's trigger at line 159 to something that still leaves the view and so
       flushes, for example `clientNavigate(page, "/home")`. Add a comment saying why: HEL-2185 keeps the grid mounted
       across `/dashboards` and `/dashboards/<id>`. The test's purpose has to stay intact: the staged title survives the
       assistant's refetch and is what gets saved.
     - (b) Flush pending edits when the bare URL is visited from a routed dashboard.
   - **Either way:**
     - Add a design.md Risks/Decisions line saying that clicking "Dashboards" while on `/dashboards/<id>` now keeps
       staged edits staged ("Unsaved changes" stays) instead of flushing them.
     - Run both hel2043 specs that navigate to `/dashboards` (`hel2043-open-page`, `hel2043-stale-exits`) locally.
     - Get a fully green PR CI before the next final gate.
2. **Before the next gate, run the e2e specs that navigate to bare `/dashboards` from a dashboard, not just the hel2185
   and chart specs.** Find them with `git grep -n '"/dashboards"' e2e`. This change touches every such spec.

### Non-blocking notes

- Add the evaluator's suggested source assertion to `routePatterns.test.ts`: `AppRoutes.tsx` contains
  `{dashboardViewRoutes}` and declares no `path="/dashboards` of its own. That closes M2 cheaply.
- Clicking "Dashboards" on `/dashboards/<A>` adds a history entry, because the push of `/dashboards` is replaced by
  `/dashboards/<A>`. A Back from there lands on the same dashboard. This is consistent with C3, but worth one line in
  the PR body.
- Use `encodeURIComponent` in `resourceNavigation.ts:71-72`. It is still pending from earlier cycles.
