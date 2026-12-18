## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `32e938d3010c1115662283196e564b9a049ce62f`. Base resolved live with resolve-review-base.sh:
`cad3fc26e91f2ab10de97668e14259095c016872` (exit 0). The servers ran on 7617/10524 against the lane DB `helio_hel2185`
(DATABASE_URL exported in the same command as start-servers.sh; assert-phase `PASS servers`). They are now stopped
(`STOPPED ports=7617,10524`, both ports answer 000).

### What I verified (with evidence)

**The diff.** The product code is `useRouteFollowsSelection.ts` (new, 79 lines), `DashboardsIndexRoute.tsx` (new, 33),
`DashboardRoute.tsx` (mounts the hook; comment only otherwise), `AppRoutes.tsx` (one element), and
`resourceNavigation.ts` (the palette goes to `/dashboards/<id>`). Every new file is under 400 lines (`wc -l`).
`tsc --noEmit` exit 0. `eslint --max-warnings 0` on every changed source file exit 0. The jest suites I ran
(useRouteFollowsSelection*, DashboardsIndexRoute, DashboardRoute, resourceNavigation, hydrateTabs,
dashboardTabsListeners, DashboardListRow, usePickerSelection, DashboardChipRow, AppRoutes) gave 12 suites and 104
tests, all passing.

**AC trace**
1. Sheet / list pick moves the URL and pushes an entry. `useRouteFollowsSelection.ts:61-78` pushes when the selection
   leaves the committed URL id. In the running app:
   - 412x915 title sheet: history.length 18 → 19, URL `/dashboards/<Second>`, h1 "Dashboards: Second".
   - 915x412 list: history 19 → 20, URL Second.
   - 1280x800 list: URL Second.
   - Palette (Enter on "orders"): one entry pushed (22 → 23).
   - Chip row: covered by e2e.
   - Screenshots:
     - `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/sk-sheet-picked-second.png`
     - `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/sk-landscape-list-picked.png`
2. Back returns to A showing A. Confirmed at all three sizes in the running app.
   - At 1280x800 I went pick → /sources → Back → Back → Forward → Forward. The log was Second, orders, Second,
     /sources, and the URL and h1 agreed at every step. That covers a popstate onto a non-dashboard route.
3. Reload of `/dashboards/<Second>` opens Second.
4. Enumeration is in proposal.md, and the bare-route redirect works: clicking the "Dashboards" nav link went to
   `/dashboards/<Second>`.
   - HEL-1209 first run: the API does not show the refine bar to a free user (`FirstRunRefineBar.tsx:15`), so the e2e
     only asserts the history state. I raised my own lane-DB test user to `beta` and dropped a CSV on bare
     `/dashboards`.
   - It landed on `/dashboards/<new>` and the "Refine this dashboard" region rendered: `sk-firstrun-refine-phone.png`.
5. E2E red on main first. The red runs are committed (3a134c9ef, 57dfaba59). I re-ran all three hel2185 specs myself
   on my port and the lane DB, with 2 workers: 17 expected, 0 unexpected, 0 flaky.
   - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skeptic-final-e2e.json`
   - The teardown left 0 `hel2185%` users in `helio_hel2185`. I deleted my own manual user by exact id with
     buildUserDeleteSql; the count is 0 afterwards.

**The post-design popstate listener (the orchestrator's focus)**
- *Red witness is real.* At 57dfaba59 the hook has no `popstate` (grep count 0). `red-fast-back-jest-output.txt`
  shows both RED tests failing at the post-Back selection assertion (Expected "A", Received "B"). The fix commit
  3f40ebfcb adds only the listener and a GUARD test for an unknown id.
- *DashboardRoute's select-on-id effect.* The listener dispatches the same id the route effect later dispatches,
  which is idempotent. The main effect then sees `selected === committed` and returns (`:66`). No fight.
- *Tabs listeners.* A Back after a tab close re-selects A through the existing replace-active-tab rule, which is the
  spec scenario. The e2e tab-close fast-Back passed 3 rounds out of 3, and the slow tab-close/Back/last-tab e2e passed.
- *Popstate to a non-dashboard route.* `committedDashboardId()` returns null and the listener returns. Live
  /sources Back and Forward behaved correctly. The public viewer `/dashboards/:id/panels` does not match
  `deepLinkDashboardId`.
- *Hydration re-plan.* `hydrateTabs.ts:176-190` re-plans only when the deep link changed during the wait. A pick or
  popstate during the wait moves the URL, and the re-plan adopts that dashboard, which agrees with what is shown.
  The unknown deep link stays on the not-found page because fetchDashboards and hydration write the same load target,
  and a null → target write is ignored (`before !== null` guard).
- *Unknown deep link in the running app, with saved tabs.* `/dashboards/<a deleted id>` kept its URL and showed
  "Dashboard not found" after the load: `sk-after-loop.png`.
- *Repeated fast Back.* I ran 4 loops of sheet pick → one macrotask → `history.back()`. Every Back ended at URL
  orders with h1 orders.

### Verdict: CONFIRM

### Non-blocking notes
- A `history.back()` called in the *same JS task* as the sheet click pops past A to the previous document entry.
  The hook pushes from a passive effect after the click's render, so the push has not happened yet. I reproduced
  this twice with a scripted click+back. A user's Back press is a separate input task, so they cannot reach it: with
  one macrotask between click and back it was correct 4 times out of 4. Picks that navigate in their handler (the
  chip row, the palette) do not have this window. Not worth a ticket.
- `resourceNavigation.ts:71-72` builds `/dashboards/${ref.id}` without `encodeURIComponent`, while the hook encodes.
  Ids are UUIDs, so this has no effect. It is a consistency nit (the evaluator noted it too).
- No visual surface changed (no CSS, no new components), so there was no light/dark parity question. The screenshots
  show the existing dark shell unchanged.
- `evaluation-2.md` is untracked in the worktree. The orchestrator should commit it with the delivery artifacts.
- PR body: list the five `-n` commits (CON-313), C3 (Back onto a bare `/dashboards` entry is redirected), and the
  `AppRoutes.tsx` touch for the HEL-2186 lane.
