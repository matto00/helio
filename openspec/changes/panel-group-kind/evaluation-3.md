## Evaluation Report — Cycle 3 (evaluation-3.md, final cycle: EXECUTION_CYCLES 3)

Reviewed HEAD `5910c3788f351228f36c076f651de09cd760ec5d`. Base `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f`, resolved live. I read the
cycle-3 delta `7081c9afd..5910c3788` (2 commits) in full, plus `useLayoutSave.ts`, `GroupStep.tsx` and the
`updateDashboardLayout` thunk.

Evidence directory: `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/`. No claim
rests on mtimes; each rests on a cited line, a request log captured in the page, a DOM read or a fresh gate run.

### Gates I ran myself (fresh)

| Gate | Result |
| -- | -- |
| `npm run lint` / `format:check` / `typecheck` | pass |
| frontend jest (3 workers, lane DB) | 1139 suites / 11684 tests pass (3 new) |
| both HEL-2028 e2e specs (2 workers, lane DB, DEV_PORT 7460) | 7/7 pass, including the new inset assertion (at least 16 px) in both themes |
| `sbt testFull` | not re-run: the only backend change this cycle is a scaladoc comment (`PanelGroupDbio.scala:36-39`); cycle 2's 8-shard run (12,800 pass) stands |
| file length | unchanged from cycle 2, nothing over 400 lines |

The executor's python-heredoc edit to a test file compromises nothing I rely on: the test file is read here as committed, and
its run is mine.

### evaluation-2 change requests

1. **persistLayout `"failed"` on the two unsaved branches**: done as asked (`useLayoutSave.ts:292`, `:306`). The red-first run is
   in `red-run-cycle3.txt`. The 3 new tests in `DesktopPanelGrid.layoutConflict.test.tsx` drive the real hook and thunks and
   assert that no PATCH or DELETE is sent and the local layout is kept.
2. **Group detail inset**: done (`GroupPanels.css:57`, `padding: var(--space-3) var(--space-5)`). The e2e measures at least 16 px
   from the dialog edge in light and dark, and passed in my run.

### Phase 1: Spec Review — FAIL

Issues:

1. **After one failed layout save, every group create, membership edit and group delete is refused with nothing to save.** This
   continues until the page is reloaded or another layout save succeeds. The spec requires the client to "wait for any pending or
   in-flight layout save to settle" before these writes; design D3 says "nothing pending resolves `"ok"` at once". The
   implementation answers a stale result instead.
   - **Root cause** (`useLayoutSave.ts:244-254`): when the latest layout equals the persisted baseline, `persistLayout` returns
     `inFlightPromiseRef.current`. That ref is never reset after the save settles (`:314-316`), so it still holds the last save's
     settled promise.
   - **How the stale value arises:** a rejected save (any non-409 error, or the double-409 / invalid-rebase conflict) resolves
     `"failed"` (`:279`). The thunk then re-syncs the store to the server layout (`dashboardsSlice.ts`, `showServerLayout`), and
     the store-sync effect re-baselines `persistedLayoutRef` to it (`useLayoutSave.ts`, the `else` branch of the layout effect).
     From then on the layout equals the baseline and nothing is pending, but `flushLayoutNow()` keeps answering the old
     `"failed"`. `GroupStep`, `updatePanelGroup` and `deletePanel` (group) therefore all stop with `LAYOUT_FLUSH_FAILED_MESSAGE`.
   - The cycle-3 change adds a second way to strand a `"failed"` promise: a rebased-not-adopted save whose edit the user then
     reverts to the baseline.
   - **Reproduced in the running app** (light, 1440, lane servers). A page-level XHR shim made exactly one layout PATCH
     (`PATCH /api/dashboards/:id/update`) fail with a 404. Steps:
     1. Edit layout, then Tidy layout, then Save now. The app logged one failed PATCH, the "Failed to save dashboard layout."
        toast and `GET /api/dashboards` (the re-sync). The grid showed the server layout and "Save now" was gone (nothing
        pending).
     2. Add panel, then Group, pick 2 panels, then Create. The app showed "Your layout changes could not be saved, so nothing
        was changed. Try again." and sent no request (`eval3-after-failed-save-create.png`).
     3. Create again (the shim was spent by then, so later requests were unaffected): same refusal, again with no request at all.
     4. The dashboard on the server still had only its 3 text panels.
   - The executor's cycle-3 tests do not cover this: in every one of them a save is actually pending, never "settled, nothing
     left to save".
   - The defect came in with cycle 2's `inFlightPromiseRef` result (I missed it in evaluation-2); cycle 3 inherits it and adds the
     second path.
2. Task 9.7 (MCP read) is still open. As judged in evaluation-2: helio-mcp passes the export panels through unchanged and has no
   closed panel-kind enum on any read, and the export path is covered by `PanelGroupSurvivalSpec`. No change request.

All other slice-1 ACs pass, as verified in evaluation-2 and re-confirmed by this cycle's gates and e2e.

### Phase 2: Code Review — FAIL

Issues:

1. `useLayoutSave.ts:244-254` returns a settled, cached result as if a save were in flight (Phase 1 item 1). This is a silent
   failure mode: the user gets a misleading message and has no way to recover short of a reload or an unrelated drag.

Fine: the two-branch result fix is minimal and commented. The new tests are meaningful (red-first record, mutation-equivalent: the
red run is the pre-fix code). The `lockRows` scaladoc now states the race it orders and the lock order. The inset uses spacing
tokens.

### Phase 3: UI Review — FAIL

Issues:

1. The false "Your layout changes could not be saved" refusal in the create-a-group step after a failed layout save (Phase 1
   item 1, `eval3-after-failed-save-create.png`).

Passed: the group detail view is inset in both themes (e2e assertion, my run). Every cycle-2 UI check still holds (e2e 7/7). The
only console error in the repro flow was the forced 404 itself.

### Overall: FAIL

### Change Requests

1. **Make `persistLayout` answer `"ok"` when nothing is staged and nothing is in flight**
   (`frontend/src/features/panels/hooks/useLayoutSave.ts:244-254`). Return `inFlightPromiseRef.current` only while a save is in
   flight (`inFlightLayoutRef.current !== null`), else `Promise.resolve("ok")`. Alternatively, reset `inFlightPromiseRef.current`
   to a resolved `"ok"` in the `.finally` once this save is the latest and the layout is no longer pending. Add tests, red first,
   in `DesktopPanelGrid.layoutConflict.test.tsx`:
   - a layout save rejected (non-409, re-synced) followed by `flushLayoutNow()` resolves `"ok"`, and `updatePanelGroup` then
     sends its PATCH;
   - the same after a double-409 rejection.

   Keep the three cycle-3 tests green.

### Critical Path

The ticket is close. Every slice-1 AC is met and every gate is green, except one defect, the one change request above. The most
important things to resolve for a pass:

1. **Fix the stale flush result.** This is about a one-line change plus two tests. Without it, any failed layout save (a
   transient network or server error, or two tabs conflicting on a layout twice) blocks all group creation, editing and deletion
   on that dashboard until reload, behind a message that wrongly says changes could not be saved.
2. Owner or final-gate rulings, already recorded and not blocking:
   - media-left/right reserve 16:10, not D5's 16:9;
   - the 512 px markdown-member slot cap;
   - task 9.7's MCP read, which I judge covered by the export path.

Recommendation for the human: allow one more short executor round, scoped to change request 1 only (with its two tests), and a
targeted re-evaluation. There is no reason to reopen anything else. If no further cycle is allowed, this should not merge as is.
The defect is in the main group-editing path and is easy to trigger in a two-tab setup.

### Non-blocking Suggestions

- The "pending after settle" branch now answers `"failed"`, so a user still dragging while a group write starts sees "could not be
  saved" although the save itself worked. A wording such as "Your layout is still saving; try again in a moment" would be more
  accurate for that case.
- The drag handle on stored groups is still named "Move <title> story" (shared with automatic stories); left as the executor
  chose.

### Process notes

- I started and stopped my own servers (`STOPPED ports=7460,10367`). I deleted my throwaway user by exact id (`buildUserDeleteSql`,
  count 0 after) and removed my cookie jar. The shared browser is on `about:blank`. The repro's XHR shim lived only in that page
  and was discarded by the navigation. I ran no shell pipes on test runs.
