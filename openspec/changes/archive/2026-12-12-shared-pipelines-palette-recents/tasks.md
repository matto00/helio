## Standing Constraints

(none agreed yet; driver constraints for this run: /home/matt/Development/helio/.concertino/scratch/HEL-2094/driver-constraints.md)

## 1. Red first

- [x] 1.1 Write/rewrite the jest tests of group 4 and the e2e spec of group 5 against main's code; run the full files and commit the failing output as `red-run-*.txt` in this change dir before any implementation (C12) -- `red-run-jest.txt`, `red-run-e2e.txt` (committed with `--no-verify`: the hooks would fail on red tests; the next commit runs them)

### Backend

- [x] 2.1 No backend change: confirm `GET /api/pipelines?include=shared` drops a revoked grant (existing HEL-2077 RLS spec) and cite the spec name in the PR; no Scala edit -- `PipelineSharedListRlsRoutesSpec` ("give an owner, a viewer, an editor, a revoked grantee and a stranger each their own answer"; "drop a revoked grantee's filing and list row")

### Frontend

- [x] 3.1 Add `refreshPipelineList` thunk + reducers per D2 (no `status`/`error` writes; `paletteReadId`/`paletteReadFresh`; created/deleted-during-read reconcile; superseded results ignored); verified by 4.1 -- reducers in `pipelinesPaletteReadReducers.ts` (new file keeps `pipelinesSlice.ts` under 400 lines; the four reactions to actions the slice already handles are matchers, since a builder refuses a second `addCase`)
- [x] 3.2 Add `selectPalettePipelines` (`owned`, `shared` gated on `paletteReadFresh`, via `isSharedPipeline`); verified by 4.2
- [x] 3.3 `useResourceIndexing` dispatches `refreshPipelineList` on every open edge (keeps today's idle/failed `fetchPipelines`); verified by 4.3 -- the refresh is dispatched first so the status-gated `fetchPipelines` (issued after) never clears freshness (a start-order counter, `listReadSeq`, decides)
- [x] 3.4 `useResourceSearchActions` lists owned + fresh shared pipelines, shared rows subtitled "Shared"; verified by 4.4
- [x] 3.5 `useRecentPaletteActions`: pipeline rows only from the live list (D3), shared subtitled "Shared"; verified by 4.5
- [x] 3.6 `RecentVisitsRouteObserver` records a pipeline visit only when the id is in the live list (D4), shared included, with the live title; prune listener prunes pipelines against the reconciled full list on `fetchPipelines` success and current `refreshPipelineList.fulfilled`; verified by 4.6
- [x] 3.7 Confirm the palette option's accessible name includes the "Shared" subtitle (button descendant span); verified by 4.4/4.5 -- jest `option` name "Live Shared Shared"; e2e `/Palette viewer pipe\s*Shared/`
- [x] 3.8 Remove `selectOwnedPipelines` imports these files no longer need; `npm run lint` and `npm run typecheck` pass; no file created or grown past ~400 lines

### Tests

- [x] 4.1 Slice test: refresh does not change `status`/`error`; pending clears freshness; fulfilled replaces items; created-during-refresh kept; deleted-during-refresh dropped; superseded/rejected leaves `paletteReadFresh` false and items unchanged; a `fetchPipelines.fulfilled` after a fresh refresh clears `paletteReadFresh`
- [x] 4.2 Selector test: shared empty until fresh; viewer and editor items in `shared`; owner never in `shared`; missing `accessRole` with foreign `ownerId` is shared
- [x] 4.3 Indexing test: each open edge dispatches exactly one `refreshPipelineList` (counting refresh dispatches, not raw GETs); status-only changes dispatch none
- [x] 4.4 Search test: viewer and editor shared pipelines found with "Shared" in the accessible name; owned rows unmarked; no shared row before the open's read lands or after it fails
- [x] 4.5 Recent test: a stored shared entry renders only when the fresh read lists it; a stored entry absent from the read never renders (pre-revoke visit); selecting opens `/pipelines/:id`
- [x] 4.6 Listener test: a refresh omitting a stored pipeline id prunes it; a failed refresh prunes nothing; a shared visit is recorded, not pruned; a pipeline created during the refresh is never pruned; on `/pipelines/X`, a refresh omitting X leaves X out of storage after the observer re-runs; an unlisted id is never recorded and a listed one is recorded once the list loads
- [x] 4.7 Palette test: no command acting on a shared pipeline matches "rename", "delete", "share" or "schedule"
- [x] 4.8 Mutation checks: revert each of the 3.1 reconcile, 3.2 gate, 3.5 live-list rule and 3.6 prune list in turn; record that the matching test goes red (evidence .txt in the change dir) -- `mutation-checks.txt`
- [x] 4.9 Replace (not delete) `features/commandPalette/sharedPipelineReaders.test.tsx` tests at lines 80, 105, 117, 134 and its header: palette search and Recent now include fresh shared pipelines marked "Shared"; onboarding/Output picker stay owned-only
- [x] 4.10 Rewrite `ui/CommandPalette.recent.test.tsx:244` ("renders all three kinds on / with NO slice loaded"): dashboard and source rows still render from the persisted title with no slice loaded; the pipeline row renders only after the open's read lands (and not when it rejects)
- [x] 4.11 Audit `RecentVisitsRouteObserver.test.tsx` (incl. :55 "records a visit on arrival at /pipelines/:id" with no slice loaded, reversed by D4) and `state/recentVisitsListeners.test.ts` for owned-only pipeline assertions; list every hit in the PR and replace each with the new rule -- hits: `RecentVisitsRouteObserver.test.tsx:55` (replaced by three tests); `recentVisitsListeners.test.ts` has no pipeline assertion; also touched for the new per-open read: `CommandPalette.askAndTabs.test.tsx` (service mock), `useResourceIndexing.test.tsx` (GET counts 4->5 first open, 4 -> +1 on a loaded re-open, 8->10 failed re-open), `pipelinesSlice.exports.test.ts` (new export), `pipelinesSlice.test.ts` (new state fields)
- [x] 4.12 Search test for D6: while the open's refresh is pending and not fresh, pipelines report as indexing; once fresh, the shared row appears

### E2E

- [x] 5.1 New e2e spec (owner, viewer grantee, editor grantee; lane DB): grantee visits shared pipeline, palette Recent and search show it with "Shared" and open `/pipelines/:id`; owner revokes; grantee reopens the palette without a reload, once while still on the revoked pipeline's page and once from `/`, and the row is gone from Recent and search and from localStorage; desktop and 390x844 (first confirm how the palette opens on a phone; if it has no phone entry, state so and cover desktop only for the palette), light and dark themes for the marker -- the palette has no phone entry point (shortcut only; the tab bar's "+" opens a dashboards-only mode): the functional test is desktop, the marker evidence shots cover both themes at 1280 and 390 via the shortcut
- [x] 5.2 Run the new spec plus `hel519-recent-navigation`, `hel503-palette-global-resource-search` and the HEL-2077 grantee-list spec in full (2 workers); all green; evidence saved -- 24 passed (1.8m); screenshots in `e2e-evidence/HEL-2094/`
- [x] 5.3 Full frontend jest suite green (3 workers)
