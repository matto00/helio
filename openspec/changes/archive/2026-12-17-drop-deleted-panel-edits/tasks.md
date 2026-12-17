## Standing Constraints

## 1. Premise and red

- [x] 1.1 Reproduce on the worktree's base (jest and the running app): delete A after staging A and B, flush, see 404
- [x] 1.2 Confirm `PanelService.batchUpdate` is all-or-nothing on a 404 and how `updatePanelsBatch` rejects
- [x] 1.3 Find every jest/e2e fixture matching the panel-list URL exactly; plan the pinned `limit` so none break
- [x] 1.4 Write the jest tests and e2e spec of group 3; run them red; commit the raw red output as .txt

### Frontend

- [x] 2.1 D1: `deletePanel.fulfilled` drops the panel's `pendingPanelUpdates` entry; rejected keeps it
- [x] 2.2 Service sends a pinned `limit` (200, own module); a read is complete when it returns fewer panels than that
- [x] 2.3 D2: `fetchPanels.fulfilled` prunes only on a complete read, items matching the dashboard (`panelsMatchDashboard`)
- [x] 2.4 D3: a 404 batch save reads the SENT dashboard's list once; drops only sent ids in its loaded items, now gone
- [x] 2.5 D3: a failed recovery read or an incomplete read drops nothing; the rejection value stays the toast string
- [x] 2.6 Keep every touched file under ~400 lines; no edit to dashboardsSlice.ts, tabs/warm/ or assistant surfaces

### Tests

- [x] 3.1 jest reducer tests: D1 fulfilled/rejected, D2 prune/no-prune/warm-restore, D3 drop/keep-all
- [x] 3.1a jest: AC2 via the real mark-stale-then-fetchPanels thunk sequence; incomplete (paged) read prunes nothing
- [x] 3.1b jest D3: other-dashboard edits kept; ids not in the batch kept; failed recovery read keeps all
- [x] 3.2 jest flush test: stage A and B, delete A, flush; the batch body carries only B
- [x] 3.3 e2e spec (per-test user, lane DB): stage A and B, delete A, Save now -> 200 without A; reload keeps B's title
- [x] 3.4 Mutation runs: revert each fix line and show its test goes red; record the output
- [x] 3.5 Prove in the running app (StrictMode on): the e2e spec on the lane's own dev build (port 7603; both tests, incl. exactly one recovery read), plus the evaluator's headless check; Playwright MCP was not used
