## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ebbdd5a7cffabf4c36846e9c57464c14cbfe6b42` (red `43b5dfd89`, implementation `ebbdd5a7c`) against the
live-resolved base `dac1cf6760a16f95ead73d914a59fab989437c9c`.

### Phase 1: Spec Review — FAIL

The acceptance criteria are met:
- Shared pipelines appear in palette search and Recent with the "Shared" subtitle, and the accessible name includes it.
- Access is re-read on every palette open (`refreshPipelineList`), and shared rows are gated on that open's fresh read.
- A revoke drops the pipeline from search, Recent and localStorage, including a visit recorded before the revoke.
- Viewer and editor grantees both see the entry while granted.
- Selecting a row opens `/pipelines/:id`.
- No owner-only command is reachable.

Tasks 1.1 to 5.3 are done and match the diff. There is no scope creep and no backend or schema change, as the design
says. Driver constraints are honoured: red committed first, 3 jest workers, 2 Playwright workers, lane DB.

Issue (planning artifact does not match the implemented behaviour):
- `design.md:48` (D2) still says "`fetchPipelines.fulfilled` also sets `paletteReadFresh = false`" without condition.
- The implementation (`pipelinesPaletteReadReducers.ts:50-57`) clears freshness ONLY when that `fetchPipelines` started
  BEFORE the palette read. It decides this with the `listReadSeq`/`paletteReadSeq`/`fetchReadSeq` start-order counter.
  It also adds a `paletteReadPending` field that D2 does not name.
- The deviation itself is correct, and needed. On a cold first open, `fetchPipelines` is dispatched after the refresh
  and normally lands after it. The unconditional rule in D2 would then clear freshness, so a grantee's first palette
  open would never show shared rows.
- Two tests pin the deviation: `pipelinesSlice.paletteRead.test.ts:111` and `:121`.
- Only `tasks.md` 3.3 records it. The design that gets archived states a rule the code does not follow.

### Phase 2: Code Review — PASS

Gates, run fresh by me in `WORKTREE_PATH` after `npm ci`, with nice -n 19 and 3 jest workers:
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- `npm run typecheck`: clean.
- `npm test`: root 133 suites / 1373 tests passed; frontend 1188 suites / 12101 tests passed.
- `npm --prefix frontend run build`: exit 0.
- No backend files changed, so `sbt testFull` was not triggered.

Review notes:
- D1 to D6 are implemented as designed, apart from the D2 freshness refinement above.
- Only the CURRENT `paletteReadId` lands or prunes. The created/deleted-during-read reconcile is correct, and pruning
  reads the reconciled `items`, never the raw payload.
- The route observer never writes an unlisted id.
- Error path: a failed refresh fails closed. Shared rows are hidden, nothing is pruned, and `status`/`error` are never
  touched.
- Files stay under the ~400-line budget. The largest touched file is `pipelinesSlice.ts` at 357 lines.
- Every removed `selectOwnedPipelines` import is unused at its old site.
- Mutation evidence (`mutation-checks.txt`): each of the four guarded rules turns at least one named test red.

Executor-stated deviations:
1. **No phone entry point.** Verified. Only three places call `useCommandPalette().open`:
   - `GlobalCommandShortcuts.tsx` (the shortcut);
   - `PaletteSearchBox.tsx`, rendered only inside `DashboardTabBar`;
   - `DashboardTabBar.tsx` itself.

   `DashboardTabBar` mounts only when `usesDashboardTabBar(pathname, isPhoneShell)` holds
   (`app/dashboardChrome.ts:12-13`: `!isPhoneShell && ...`). So the phone shell has no touch opener, and covering
   390 px with screenshots opened by the shortcut is the right shape.
2. **The `listReadSeq` start-order counter.** Sound and tested (see Phase 1). It is a documentation gap only.
3. **The red commit used `--no-verify`.** Acceptable under CONTRIBUTING.md ("bypassed checks must be fixed in the next
   commit"). The next commit is HEAD, and every gate is green on it per my own run. `tasks.md` 1.1 records the bypass.
4. **Changed GET counts in `useResourceIndexing.test.tsx`.** These are the direct consequence of D2's accepted
   "one extra GET per open":
   - 4 -> 5 on the first open;
   - +1 on a loaded re-open (the test also checks that the last call is `/api/pipelines`);
   - 8 -> 10 on a failed re-open.

   The bounded-loop guard ("no new dispatch on settle") is kept at 5, and a new test counts `refreshPipelineList`
   dispatches per open edge. This is not a fixture edit that hides a defect.

### Phase 3: UI Review — PASS

Servers were started with `start-servers.sh` (lane DB `helio_hel2094`, ports 7526/10433) and stopped with
`stop-servers.sh`.

I did not use the shared Playwright MCP browser: it was sitting on another lane's port (7531), and the driver
constraints forbid navigating it.

**E2E run (mine).** The new spec plus `hel519-recent-navigation`, `hel503-palette-global-resource-search` and
`hel2077-shared-pipeline-lists`, 2 workers: **24 passed (1.5 m)**.

**Probe (mine).** Script `/home/matt/Development/helio/.concertino/scratch/HEL-2094/eval1-probe.cjs`. Its two
throwaway users were deleted by exact id, and 0 rows remain.
- **Deep link.** A grantee opening `/pipelines/:id` with a full document load gets the visit recorded, for both the
  viewer and the editor pipeline.
- **Recent on the detail page.** Lists "Eval editor pipe Shared" and "Eval viewer pipe Shared".
- **Owner-only words.** Searching "rename", "delete", "share" or "schedule" offers only `Ask the assistant: "<word>"`,
  with no pipeline command.
- **Navigation.** Selecting the viewer pipeline from Recent lands on `/pipelines/<Q>`.
- **Failed refresh.** With `GET /api/pipelines?include=shared` forced to 500, no shared row shows, storage still holds
  both ids (nothing pruned), and nothing crashes. The only console errors are the two injected 500s.
- **Revoke.** Revoking the viewer grant while on `/` returns 204. On the next open (no reload) the pipeline is gone
  from Recent and from search, and localStorage holds only the editor pipeline.
- **Console.** No errors other than two `GET /api/pipelines/:id/schedule` 404s. These come from the existing
  no-schedule read on the detail page and are unrelated to this diff.

**Marker, both themes.** The subtitle renders legibly in light and dark at 1280 and 390. The four screenshots below
were regenerated by my run:
- `/home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-recent-light-1280.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-recent-dark-1280.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-recent-dark-390.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2094/evidence/e2e-evidence/HEL-2094/palette-search-light-390.png`

**Breakpoints.** The palette dialog's layout is unchanged, because the change reuses the existing subtitle slot.
Shots at 1280 and 390 show no breakage. I did not shoot 1440, 1100 or 768 separately, since the diff makes no layout
change.

### Overall: FAIL

### Change Requests
1. `openspec/changes/shared-pipelines-palette-recents/design.md:48` (D2): replace "`fetchPipelines.fulfilled` also sets
   `paletteReadFresh = false` (a late, older list read must not revive a shared row; ...)" with the rule as built:
   - a `fetchPipelines` that STARTED before the current palette read clears `paletteReadFresh` when it lands;
   - one started after it leaves freshness standing;
   - the order is tracked by a start-order counter (`listReadSeq`, `paletteReadSeq`, `fetchReadSeq`);
   - the reason: the first open dispatches the refresh first, and the status-gated `fetchPipelines` after it, so an
     unconditional clear would hide shared rows on every cold first open.

   Also name the `paletteReadPending` field that D6's indexing selector reads. No code change.

### Non-blocking Suggestions
- `useResourceIndexing.test.tsx` (the new 4.3 test) builds its recording middleware with four `as never` casts. A typed
  `Middleware` from `@reduxjs/toolkit` would avoid the escape hatches.
