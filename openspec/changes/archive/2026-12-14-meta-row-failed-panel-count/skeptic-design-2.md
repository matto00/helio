## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD: e850b6dd7959ce2936e8e76b6adf15ef18ea7507. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

- **The bug path matches the code.**
  - `panelsLifecycleCases.ts`: `fetchPanels.pending` sets `status = "loading"` and `loadedDashboardId = meta.arg`. `fetchPanels.rejected` sets `items = []` and `status = "failed"`, does not check `meta.arg`, and leaves `loadedDashboardId` alone.
  - `panelsSettled.ts:16-23`: `panelsSettledFor` is false when `status === "failed"` and `items` is empty.
  - `DashboardMetaRow.tsx:68-72` therefore passes `NO_PANELS`. Both `deriveDashboardMeta*` functions set `panelCount: panels.length`, which is 0.
  - `DashboardMetaFacts.tsx:46,52,64` renders `panelCountText(0)` with no condition, in both the span and the `title`.
  - So the design's Context section is accurate.
- **Banner source.** `PanelList.tsx` renders `StatusMessage status={status === "failed" ? "failed" : "idle"}` with Retry, which re-dispatches `fetchPanels`. D1's claim that the failure is already reported holds. DESIGN.md section 7 (line 959, "never swallow a failed fetch") is satisfied by that banner.
- **Round-1 CR1 (other facts for grantees) is fixed.** `deriveDashboardMetaFromStatus` (`dashboardMeta.ts`) builds `refreshState`, `refreshIntent` and `sources` only from the status snapshot. It reads `panels` only for `panelCount`. `useSharedDashboardMeta` subscribes by dashboard id. Two consequences:
  - D3's corrected claim holds: the facts are absent for the owner, and kept for a grantee when panel-status answered.
  - Test (a2), a resolved panel-status mock where "View only" and the refresh fact show and there is no count, is achievable.
- **Round-1 CR2 (red-first versus the hook) is fixed.** Task 1.3 now commits `red-run.txt` alone first, then commits the test together with the fix. That is consistent with the hook running the whole Jest suite and with CONTRIBUTING.md's ban on `-n` for a real gate failure.
- **Round-1 CR3 (`title` acceptance signal) is fixed.**
  - Test (a) asserts that the facts `title` does not match `/\d+ panels?/`.
  - Mutation C (keep the count in the `title` join) is listed in task 3.1.
  - D2 and task 2.1 omit an empty `title` attribute.
- **Test (e) is observable under mutation B.** Trace: dashboard A failed, then B is selected with no `pending(B)`. The store then holds `status: "failed"`, `loadedDashboardId: "A"` and `items: []`.
  - The fix computes `panelListFailed = false`, so the count renders, the same as on main.
  - Dropping the scope makes `panelListFailed = true`, so the count disappears and the test goes red.
  - D2's corrected wording (the scope matters only in the pre-dispatch frame and does not guard against late rejections) matches the reducer.
- **Spec delta.** It is a MODIFIED delta of "The meta row states panel count, last refresh and sources". I compared it with `openspec/specs/dashboard-meta-row/spec.md:28-45`: it carries the full base text, adds the failed-list exception and the omission case, keeps all four base scenarios, and adds four scenarios: failure, grantee failure, empty success and retry. `openspec validate meta-row-failed-panel-count --strict` prints "Change 'meta-row-failed-panel-count' is valid".
- **AC coverage.**
  - AC1 (no count on failure, no duplicate failure state): tasks 2.1 and 2.2, plus the spec scenarios.
  - AC2 (a test, red on current code): tasks 1.2 and 1.3, plus three mutations in 3.1.
  - Driver brief, three states: tests (a), (b) and (c).
  - Driver brief, both themes: task 4.1.
  - Driver brief, merging main before the final gate: an orchestrator step, not a planning item.
- **Scope.** Only `DashboardMetaFacts.tsx` and `DashboardMetaRow.tsx` change. `wc -l` gives 71 and 213 lines, matching the design. There is no backend or contract change, so no schema delta is needed.

### Verdict: CONFIRM

### Non-blocking notes

- **Test (c) and test (e) pin the current "0 panels" text** for the loading and pre-dispatch frames. That locks in the behaviour already recorded as a follow-up candidate (the loading state renders "0 panels"). It is acceptable because the driver brief says loading stays as it is. Whoever takes the follow-up should expect to update those two tests.
- **In the pre-dispatch frame of test (e), the meta row and the banner can disagree.** The banner is not scoped on `loadedDashboardId`, so it still shows A's failure while the meta row shows a count for B. This lasts one transient frame and existed before this change; it is noted only for completeness.
- **The panel-status store is module-level state.** The viewer test (a2) resolves the panel-status mock, so the executor should make sure that store's snapshot does not leak between tests: use a dashboard id unique to the test, or reset the store.
- **`tasks.md` has an empty "## Standing Constraints" heading.** This is cosmetic.
