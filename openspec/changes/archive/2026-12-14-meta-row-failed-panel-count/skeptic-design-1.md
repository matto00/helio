## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD: e850b6dd7959ce2936e8e76b6adf15ef18ea7507 (the planning artifacts are untracked in the worktree).

### What I verified (with evidence)

- **The bug exists as the artifacts describe it.** Confirmed by reading the code:
  - `panelsLifecycleCases.ts:68-72`: `fetchPanels.rejected` sets `items = []` and `status = "failed"`, and does not touch `loadedDashboardId`. `pending` (`:41-44`) has already set it to `meta.arg`.
  - `panelsSettled.ts:16-23`: the function is false in that state (no matching items, and the status is not `succeeded`).
  - `DashboardMetaRow.tsx:68-72` therefore passes `NO_PANELS`.
  - `dashboardMeta.ts:101,134`: `panelCount: panels.length` gives 0.
  - `DashboardMetaFacts.tsx:46,64`: renders `panelCountText(0)` = "0 panels" with no condition.
  - The premise file's code trace matches all of this.
- **The banner source.** `PanelList.tsx:220-221` renders `StatusMessage status="failed"` from the same `status`. D1's claim that the failure is already reported holds.
- **D2's state claims.** `pending` resets `status` to `loading` and sets `loadedDashboardId`. `fetchPanels`'s `condition` (`panelThunks.ts:71-80`) allows a refetch after `failed`, so Retry re-enters `pending`. Scenario (d) is reachable.
- **Other places that show a panel count.** Only `panelCountText` in `DashboardMetaFacts.tsx` uses it. `DashboardRefreshLine.tsx` shows no count, so the phone non-goal is correct.
- **File sizes.** `DashboardMetaRow.tsx` is 213 lines and `DashboardMetaFacts.tsx` is 71 (`wc -l`), matching the design.
- **Spec delta.** `openspec validate meta-row-failed-panel-count --strict` prints "Change 'meta-row-failed-panel-count' is valid". The base requirement (`openspec/specs/dashboard-meta-row/spec.md:29`) already says a fact the client cannot determine is omitted, never made up. D1 rests on this, and it is accurate.
- **AC coverage.** AC1 is covered by tasks 2.1 and 2.2 plus scenario 1. AC2 (red on current code) is covered by tasks 1.2 and 1.3. The driver brief's three states map to tests (a), (b) and (c). Both-theme screenshots are task 4.1. Merging main before the final gate (because of lane C) is an orchestrator step, not a planning-artifact item.
- **Pre-commit hook.** `.husky/pre-commit` ends with `npm test`, which runs the full Jest suite. `CONTRIBUTING.md:400` says "Never use `--no-verify` to bypass a real gate failure". Precedent: archived `panel-group-kind` and `fix-cramped-spacing-groups` commit the red run as a `.txt` file.
- **Non-owner facts.** `DashboardMetaRow.tsx:92` calls `useSharedDashboardMeta(isOwner ? null : selectedDashboardId, panels)`. `usePanelStatus.ts:16-36` subscribes to the panel-status route by dashboard id, whatever the panels are. `deriveDashboardMetaFromStatus` (`dashboardMeta.ts:~115-139`) builds `refreshState` and `sources` from `status.items` and `status.sources`, not from `panels`.

### Verdict: REFUTE

The fix (omit the count through a `showCount` prop, scoped to a failure for the selected dashboard) is sound, minimal and fits DESIGN.md section 7. Three things in the artifacts are wrong or ambiguous. Each would cost an execution or final-gate cycle if left as is, and each is cheap to fix now.

### Change Requests

1. **proposal.md "What Changes", bullet 2, and design.md D3 make a false claim about the other facts.**
   - The artifacts say the other facts are already absent in the failed state, because no panels means no feeding pipeline or source. That is true only for the owner.
   - For an editor or viewer, `useSharedDashboardMeta` still polls the dashboard panel-status route by dashboard id. `deriveDashboardMetaFromStatus` builds the refresh fact and the sources from that route, not from `panels`.
   - So a grantee whose panel list failed, while panel-status succeeded, still sees for example "View only · refreshed 9h ago · source · X".
   - Correct the claim and state the decision explicitly. The likely right call is to keep them: they are real facts from a separate route, and the base spec's "omit only what cannot be determined" rule supports that.
   - Make test (a)'s viewer/editor case deliberate about it. The existing `roles.test` mocks `fetchDashboardPanelStatus` as never resolving, which hides this path. Either resolve the mock with items and assert the count is still absent while the refresh fact shows, or document why not.
   - D3's countOnly sentence is fine as written.
2. **tasks.md 1.3 cannot be followed as written without bypassing the hook.**
   - The task says to commit `red-run.txt` "with the test before any implementation change". `.husky/pre-commit` runs `npm test`, so committing a test that fails fails the hook. The only way through is `git commit -n`, which `CONTRIBUTING.md:400` forbids for a real gate failure.
   - Say exactly what the red commit contains. Following the repo's precedent: commit `red-run.txt` (the transcript of the new test failing on unchanged code) before any implementation file, and commit the test file together with the fix.
   - Alternatively, if the driver brief means the test itself must land red, say so and state how that is reconciled with CONTRIBUTING.md:400. Do not leave the executor to choose.
3. **The `title` half of the fix has no acceptance signal.**
   - Task 2.1 and design D2 require that the count text be left out of the facts `<p title>`. The `title` is a tooltip that would otherwise still say "0 panels", so it still claims a count, against AC1.
   - Test (a) asserts only that the meta row has no `/\d+ panels?/` text. `textContent` and text queries do not read `title`, so a mutation that keeps `countText` in `fullText` survives every planned test.
   - Add an assertion that the facts element's `title` does not match `/\d+ panels?/` in the failed state, and add that mutation to task 3.1.

### Non-blocking notes

- **D2's "defence in depth" covers less than it implies.**
  - The reducer for `fetchPanels.rejected` does not check `action.meta.arg`. So a late rejection of a superseded fetch for dashboard A, arriving after `pending(B)`, marks B `failed` with `loadedDashboardId === B`. The scope check then hides B's count while the banner shows the failure for B. That is consistent with the banner and existed before this change, so it does not need fixing here, but the design should not claim the scope protects against it.
  - The scope only matters in the frame where the selection has changed and no fetch has been dispatched yet. Mutation B in task 3.1 is observable only by selecting B without dispatching `fetchPanels.pending(B)`. Test (e) as written ("once dashboard B is loaded") passes under mutation B.
- **Empty `title` attribute.** At the countOnly tier, for an owner in the failed state, the `<p>` renders empty with `title=""`. Consider omitting the attribute when `fullText` is empty. This is cosmetic.
- **Spec delta shape.** The new ADDED requirement sits next to an unconditional "SHALL show the number of panels" in the base requirement (spec.md:29). A MODIFIED delta that adds the failed-load exception to that requirement would read more cleanly after archive. Strict validation passes either way.
