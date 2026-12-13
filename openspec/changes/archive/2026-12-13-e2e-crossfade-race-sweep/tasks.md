## Standing Constraints

- [C1] hel1260 site (b) is decided by a probe that holds the POST-CREATE panels GET (not the navigation one); its red evidence is the probe's failing `closest(".crossfade__skeleton")` assertion, never a claim that the spec itself went red.
## 1. Setup

- [x] 1.1 Lane DB `helio_hel2068`, `cd frontend && nice -n 19 npm ci`, servers via start-servers.sh with DATABASE_URL exported in the same command; verify /health

## 2. Probe and decide

- [x] 2.1 Probe hel1260 orphan test sites (after waitForPanelGrid, after reload) under the HEL-2064 hold; record verdict in decisions.md
- [x] 2.2 Probe hel1260 UI-create site (b): gate the first panels GET after the POST /api/panels response (order, not count), assert exactly 1 skeleton stub, hold the 1-stub skeleton, check `closest(".crossfade__skeleton")` at the :169 count and the :37 read; record verdict in decisions.md
- [x] 2.3 Probe hel1028 openDashboard + boxOf/settledBox sites under the hold, and check in code whether any refetch can re-arm the skeleton; record verdict (incl. the bare :74 anchor limit) in decisions.md
- [x] 2.4 Save each probe's output as .txt in the change dir and delete the probe spec files; verify `git status` shows no probe

## 3. Changes

- [x] 3.1 For any site that can measure the skeleton: commit the red probe run (.txt) first, then switch (site (b): :169 to waitForPanelGrid(page, 1), settledGridItemBox to LIVE_GRID_ITEMS); green probe run WITH the hold (LIVE_GRID_ITEMS outside skeleton + non-null box; waitForPanelGrid does not resolve while held) saved as .txt
- [x] 3.2 Add the one-`.crossfade__layer` JSDoc caveat to LIVE_GRID_ITEMS and LIVE_GRID; verify lint and typecheck pass

## 3a. Sweep

- [x] 3a.1 Sweep e2e specs for bare grid-locator reads after a dashboard navigation OR after a skeleton-re-mounting mutation (create/delete/duplicate); write sweep.md with file:line and reason

## 4. Tests

- [x] 4.1 Each changed spec passes `--repeat-each=10 --workers=2`; save output as .txt
- [x] 4.2 Each examined but unchanged spec passes once with 2 workers; save output as .txt
