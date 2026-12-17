## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 98192954cce81556cc16b5bbd3802118cb0f5299 against the live-resolved base 2a037e2bb (origin/main, re-fetched:
unchanged). Diff: 3 commits (988916368 red, 8736202cb impl, 98192954c live-app e2e), frontend + e2e + openspec only.
No migration, no backend, schema or API contract change.

### Phase 1: Spec Review — PASS
- AC1 (own delete, then save B): `deletePanel.fulfilled` drops the entry (panelsLifecycleCases.ts:92). Proven by jest D1,
  the flush-level PanelGrid test, the e2e spec, and my own live run (below): the batch carried only B, 200, B survived a reload.
- AC2 (applied change set): both change-set paths (review page `applyPatchSet` -> `invalidateAffectedState`, and the
  assistant `proposalOutcomeListeners`) go through `refreshLoadedDashboardPanels` (patchSetsSlice.ts:234), which is
  `markDashboardPanelsStale` then `fetchPanels`. D2 prunes in `fetchPanels.fulfilled`; `fetchPanels.pending` does not
  clear `items`, so the pre-read items are still the loaded dashboard's. The committed test replays that sequence by hand.
  I also checked the real thunk myself: an evaluator-only jest probe (scratch, not committed) dispatched the real
  `applyPatchSet` with a mocked service returning a panel delete outcome. It passes (pending = [B], 2 panel-list reads),
  and it goes red with `panelsPendingPrune` mocked to a no-op (received [A, B]). Probe:
  /home/matt/Development/helio/.concertino/scratch/HEL-2171/ac2probe/ac2probe.test.ts (and ac2mut.test.ts).
- AC3 (failed delete keeps edits): `rejected` is untouched, and there is a jest guard (it passes on base, as expected for a guard).
- AC4 (a test fails without the fix): red-jest.txt shows 8 failed of 17 on base, including all three D3 recovery tests, so
  the other-client path WAS red at jest level even though e2e test 2 was not run on base. red-e2e.txt is the raw
  Playwright red for AC1 (404, both ids). mutations.txt records 8 mutations, each turning its test red.
- The ticket's open decision (another client's delete) is decided in design.md D3: option (b), client recovery with no API
  change. The design skeptic confirmed it in round 3, and the code matches D3 (send-time snapshot, 404 only, one read,
  complete-read rule, toast payload unchanged).
- Scope: no edits to dashboardsSlice.ts, `dashboards/tabs/warm/` or the assistant surfaces (checked in the diff stat).
- `workflow-state.md` CONSTRAINTS: [] (nothing to honour).
- Issues: none blocking. See the suggestion about tasks.md 3.5.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: exits 1, but the 24 errors are all in 9 files under `scripts/concertino/*.cjs`. `git check-ignore`
  confirms they are gitignored, and `git ls-files scripts/concertino` is empty. `eslint --max-warnings=0` on every changed
  .ts/.tsx file: clean. This confirms the orchestrator's claim.
- Every other pre-commit hook step, run one by one with TMPDIR set as the brief requires (34 steps: repo-integrity,
  typecheck, e2e-types, helio-mcp-types, format:check, schemas, spec-structure, openspec (+selftest), ci-complete-needs,
  dependabot, cloud-run-cpu, scala-quality, test-temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup, guard-boot-wait,
  prune-orphan-conversations, no-credential-leak, eslint-ts-rules, api-url-guard, tokens, e2e-shard, with selftests): all OK.
- `npm test` (lane DB exported, 3 workers): root 134 suites / 1382 tests passed; frontend 1310 suites / 13279 tests
  passed, exit 0. This is the full suite AFTER the DesktopPanelGrid.layoutConflict fix, which the executor had not run.
- `npm --prefix frontend run build`: exit 0.
- The `--no-verify` bypass on all 3 commits is acceptable: the only failing hook step fails on untracked rendered files
  outside this diff. Per CLAUDE.md, the PR body must say so explicitly.
- File sizes: every touched file is well under 400 lines (panelsSlice.ts 250, panelsLifecycleCases.ts 157,
  usePanelUpdatesFlush.ts 164, the new e2e spec 154).
- Code quality: small modules (`panelListLimit.ts`, `panelsPendingPrune.ts`, `panelBatchFlush.ts`) and a named limit
  constant. Typed rejection `meta` (`rejectedMeta: { httpStatus }`) keeps the toast payload unchanged, and no `any`. The
  404 recovery is bounded: one read, no loop, and a failed or partial read drops nothing.
  `panelsPendingPrune.ts` restates the `panelsMatchDashboard` test inline; the comment explains why (an import cycle).
- `usePanelUpdatesFlush`: `dashboardId` is now a dependency of `flushPanelUpdates`. The unmount flush uses the
  latest-ref, so it sends with the outgoing dashboard's id. On the rare same-grid dashboard switch the snapshot guard
  (`panelsMatchDashboard`) yields no recovery rather than a wrong-dashboard drop, so it is safe.
- e2e matcher edits: `grep` over e2e/ found no other exact-anchored panel-list interceptor. The hel1646, hel2064 and
  hel2082 interceptors already accepted a query. The edited stubs really intercept: the hel2083, hel2103 and hel2120
  tests can only pass if the 500 stub fires (they wait for `.panel-list > .status-message--error`). hel1724 now asserts
  `held > 0`. In hel1633 the route regex is identical to its `waitForRequest` regex.
- Issues: none blocking.

### Phase 3: UI Review — PASS
Servers: started with `start-servers.sh` with the lane DB (`helio_hel2171`) exported in the same command; `assert-phase.sh
servers` PASS; stopped with `stop-servers.sh` (ports free afterwards).
- e2e, run by me (2 workers, lane DB): hel2171 (both tests), hel1724, hel1633 and hel2120 gave 10 passed. hel2083
  "panel-list error plate" (8 tests) and hel2103 (12 tests) gave 20 passed.
- Live check in my own headless browser against the dev app on 7603 (StrictMode on, main.tsx:117). The shared Playwright
  MCP browser was on another lane's port (7307), so I did not navigate it.
  Script: /home/matt/Development/helio/.concertino/scratch/HEL-2171/livecheck/live.cjs.
  Output: /home/matt/Development/helio/.concertino/scratch/HEL-2171/livecheck/live-output.txt.
  - Own delete (the Delete menu opened from the keyboard): `batch:200 ids=<B only>`; "Save now" disappears; after a reload
    B is renamed and A is gone. Every panel-list read carries `?limit=200`.
  - Another client deletes A: `batch:404 ids=A,B` -> exactly one `list ?limit=200` -> one visible "Failed to save panel
    changes." toast (the count of 2 is the toast plus its live-region copy; see s2-after-404.png) -> next Save now
    `batch:200 ids=<B only>` -> after a reload B is renamed. Under StrictMode there was no extra read and no loop.
  - Console: the only error is the browser's own "Failed to load resource: 404" for the deliberate 404 batch. No page
    exceptions.
  - Breakpoints 1440 / 1100 / 768 / 375: 0 px horizontal overflow (screenshots s1-<width>.png in the same folder).
- Accepted by design (D3), not a defect: a panel another client deleted stays on screen until the next refetch.
- AC2 live (assistant/review apply) needs a model key or a hand-built patch set. The review-page route unmounts the grid
  first, and the unmount flush saves both edits before the delete, so that path is moot in practice. The real-thunk jest
  probe above covers AC2.
- Issues: none.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- Make the committed AC2 test run the real change-set entry point (dispatch `applyPatchSet` with a mocked
  `patchSetService.applyPatchSet` that returns a panel `delete` outcome with `priorState.dashboardId`), as in the
  evaluator probe cited above. The current test (panelsSlice.deletedPanelEdits.test.ts:447-451) replays
  `markDashboardPanelsStale` + `fetchPanels` by hand, so a regression in `refreshLoadedDashboardPanels` or
  `invalidateAffectedState` would not be caught by this change's tests.
- tasks.md 3.5 says "with Playwright MCP", but evidence/live-app.txt says MCP was not used (the proof is the e2e spec).
  Reword 3.5 so the artifact matches what was done.
- e2e/hel2171-deleted-panel-edits.spec.ts:73 asserts `ids: [expect.any(String)]`. Capture B's id at seed time (as test 2
  does) and assert `[ids.Beta]`, so the assertion names the surviving panel rather than relying on the reload check.
- PR body: state the `--no-verify` bypass and its reason (root eslint fails only on the gitignored rendered
  `scripts/concertino/*.cjs`), per CLAUDE.md "Verification before committing".
- Lane DB residue: my live check registered one throwaway user (hel2171-eval-1797506831625@example.test) in
  `helio_hel2171`. It goes away when the lane DB is dropped at Delivery.
