## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ed73120ed6471d0b200cad2bbcba8ab99d90565d` (the merge of origin/main 2d8b6844b). Review base resolved live
with `resolve-review-base.sh` = `2d8b6844bcb2fdda0af50d27427071d083bc1ed4`.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`.

**Diff and migration.** `git diff 2d8b6844b...HEAD`: 52 files. `git diff --name-only ... | grep -i migration` found nothing,
so the diff has no Flyway migration. The merge brought in 94 files (HEL-1995 MFA, HEL-1987 source-read pools). None of them
is a file the branch changed: `comm -12` of the two file lists is empty.

**Backend: traced against the ruling and the spec.**
- `OutputStandingOps.scala`: one privileged-pool statement (`withSystemContext`). Its predicate:
  - the creator is the dashboard owner, or holds an `editor` grant on the dashboard (`grantee_id = o.owner_id`, so the NULL
    public grant is excluded);
  - AND the creator is the pipeline owner, or holds an `editor` grant on the pipeline.
  - This matches rulings C2 and C3. It uses no caller id.
- Every path in the design is gated before the Output is read:
  - `PublicPanelOutputResolver.resolvePanelOutput` returns the same "Output not found". Filter-capabilities, distinct-values,
    output-meta, provenance, history and insight all route through it. I checked filter-capabilities and distinct-values in
    `PublicPanelRowsResolver.scala:116,135`.
  - `panelIdsByOutput`.
  - `PublicPanelRowsResolver.resolveRows` returns an empty page.
  - `PublicPanelListResolver` sets the marker, with no `dataAsOf` and no orphan computation.
  - `DashboardPanelStatusService` drops the panel's item and its sources.
  - `DashboardChangesRepository` gets the same predicate in its SQL.
  - `AskAccess.resolve(DashboardScope)` drops the Output. `AskToolExecutor.withOutput` and `listOutputs` re-resolve scope
    before every `loadOutput`.
- A grep of `findByIdInternal`/`findByIdsInternal` under `api/routes/dashboards`, `services/dashboards`, `services/ask` and
  `services/panels` turns up no other ungated Output read.
  - The `PublicPanelListResolver:43,63` hits run only for non-removed panels.
  - `PanelBindingChecks` is the write path.
- The protocol adds `outputAccess` to the response only. The request formats are unchanged.

**Backend gates, my own runs on the merged HEAD, lane DB exported.** Both ran as `nice -n 19 sbt -J-Xmx3g "testOnly ..."`.
- Touched packages (`api.routes.dashboards.*`, `services.ask.*`, `api.routes.ask.*`, `services.dashboards.*`,
  `api.routes.panels.*`, `infrastructure.persistence.dashboards.*`): `Suites: completed 61, aborted 0` /
  `Tests: succeeded 576, failed 0` / `[hel1468-guard] failed=0 aborted=0`.
- The HEL-1863 specs plus `api.routes.pipelines.OutputHistoryQueryCountSpec`: `Total number of tests run: 17` /
  `All tests passed`. Named tests include:
  - revoke: withhold every route from the owner, a viewer and a share-link holder;
  - re-grant restores;
  - anonymous public viewer on a public dashboard;
  - viewer downgrade;
  - pipeline-grant loss on a dashboard the creator owns;
  - panel-status and changes;
  - create/PATCH/batch writes carrying the marker store nothing;
  - seam fixture;
  - ask scope.
- The spec runs on the NOBYPASSRLS app pool. I read `evidence/green-and-mutations.txt` (M1 to M5, each turning tests red)
  as a claim. The mutations target exactly the clauses the predicate has, so I accept it.

**Frontend gates, my own runs, merged HEAD.** No frontend, e2e or schema file changed in the merge.
- `npm run typecheck`, `npm run lint` and `npm run format:check`: all clean.
- Jest with 3 workers, `--testPathPatterns="features/panels|features/dashboards|app/dashboardMeta"`:
  `Test Suites: 411 passed, 411 total` / `Tests: 4098 passed`.

**Playwright (lane servers 7295/10202, lane DB, 2 workers).** `e2e/hel1863-revoked-creator-output-panel.spec.ts`: `1 passed`.
- It measured `painted=28px hit region=43.75px` for both confirm buttons.
- It deleted its 3 users.

**UI, my own browser contexts (not the shared MCP browser).**
- Setup:
  - I seeded owner, editor and viewer accounts with `skeptic-seed.sh`.
  - The owner's own live table panel is "Sales by region". The editor's panel on the owner's dashboard is "Editor regions".
  - I revoked the editor through the real `DELETE /permissions` route (`revoke=204`).
  - I captured light and dark at 1440x900 and 390x844 for the owner, the viewer and the share link.
  - I deleted the users afterwards by exact id and email (`{"removed":0,"failed":0,"total":3}`; then
    `select count(*) ... 'hel1863-skeptic-%'` = 0) and stopped the servers with `stop-servers.sh` (`STOPPED ports=7295,10202`).
- Log (persisted: `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/skeptic-shots/log.txt`):
  - every role, viewport and theme had `consoleErrors=[]`;
  - there were zero requests naming the removed panel, on the app and on the share view;
  - the removed menu was `["Rename","Delete","Bind to another Output"]`, against the live menu
    `["Rename","Customize","Duplicate","Delete"]`;
  - clicking the removed card opened no dialog.
- The behaviour is right in both themes:
  - the owner, viewer and share copy match D4;
  - no ids are shown;
  - the Swap picker lists only the owner's own Outputs (`owner-desk-bind-light.png`).

**Judgment items the evaluator handed to me.**
1. No Rename on the phone/tablet removed item: **accepted**. The phone stack has no inline rename for any panel, so adding
   one only here would be off-pattern.
2. The lock icon on the share view's generic state: **rejected**, see CR3.
3. The "Access removed" state sitting low in a tall desktop card: **rejected**, see CR1.
4. The viewer copy reveals that a grant changed: **accepted**. It is within the ruling ("viewer the same"). It names no
   person and no id, and the design records it as an accepted trade-off.
5. Refresh line and pipeline-fed flag when every Output panel is removed: **accepted as correct**.
   - `feedingOutputIds` is then empty, so `useDashboardMeta` fetches nothing.
   - With no live data, no "refreshed" fact is shown.
   - With all panels live, the owner's line listed only "owner source", so no source name of the removed creator leaked.
   - There is a residual, noted below.

### Verdict: REFUTE

The security fix is correct, complete across the read paths, and green. The removed-panel UI has three small but real
design defects an experienced eye would reject. Each is cheap to fix and each is grounded in a sibling pattern or in the
ruling's wording.

### Change Requests

1. **Centre the desktop "Access removed" state in the card body. Do not leave it bottom-anchored.**
   - Where: `frontend/src/features/panels/ui/removed/RemovedPanelCard.tsx:111`.
   - Cause: `<RemovedPanelState />` is a direct child of `<article className="panel-grid-card">`. That class is
     `display:flex; flex-direction:column; justify-content: space-between` (`PanelGrid.layout.css:60-62`), so with two
     children the state is pushed to the card's bottom edge.
   - Measured in `owner-desk-light.png` (persisted `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/skeptic-shots/owner-desk-light.png`):
     - The card spans y≈506-876 and the title row sits at y≈538.
     - The icon starts at y≈717, leaving about 160 px empty above the state and about 45 px below it.
     - The same in dark (`owner-desk-dark.png`) and for the viewer (`viewer-desk-light.png`).
   - Sibling pattern: every other in-card state is centred in the body. "Not run yet", "No data available" and the error
     banner all render in `.panel-content` (`flex: 1; align-items: center; justify-content: center`,
     `PanelContent.layout.css:1-8`).
   - Fix: put the state in a body wrapper that takes the remaining height and centres it, e.g. reuse
     `panel-content panel-content--state` or an equivalent `flex: 1` centring wrapper. The removed card and a live card's
     empty state should then sit at the same optical position.
   - Proof: pin it with a jest assertion of the wrapper class, plus a live screenshot of a tall card in both themes.

2. **Order the removed card's menu as every sibling menu is ordered: the destructive item last.**
   - Where: `frontend/src/features/panels/ui/PanelCardHeader.tsx` (removed branch, lines 76-82).
   - Today it builds `Rename, Delete, Bind to another Output`, so the red Delete sits between two neutral items
     (`owner-desk-menu-light.png`, persisted
     `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/skeptic-shots/owner-desk-menu-light.png`).
   - Delete is last in each of these:
     - the live panel menu in the same file (live branch, line 94: `[..., Delete]`);
     - `DashboardList.tsx:158-163`;
     - `DashboardFolderGroup.tsx:127`.
   - Fix: make it `Rename, Bind to another Output, Delete` for the owner and `Rename, Delete` for an editor. The phone item
     already puts its danger action in its own row. Update the menu-order jest assertion accordingly.

3. **Give the share-link/public "Unavailable" state a neutral glyph, not a lock.**
   - Where: `frontend/src/features/panels/ui/removed/RemovedPanelState.tsx:33-41` (the `Lock` at line 37). `UnavailablePanelState` renders
     `<Lock>` (`share-desk-light.png` / `share-desk-dark.png`, persisted under the same evidence directory).
   - Why it matters: the owner's ruling is "share-link holder a generic unavailable panel", and the spec says the state
     "does not mention access or people". A padlock is the universal "access restricted" symbol: it tells the link holder
     that something was locked down, which is the very signal the copy was written to avoid.
   - Fix: use a neutral glyph with no access or permission meaning, from lucide like the rest of the app (e.g. `CircleSlash`,
     `Ban` or `Info`). The signed-in "Access removed" state may keep the lock, because its copy is about access.
   - Proof: pin it in `PublicDashboardViewerPage.removed.test.tsx` or `removedPanel.mountSites.test.tsx` (e.g. assert the
     share state does not render the lock icon).

### Non-blocking notes
- The share state's title "Unavailable" and body "This panel is unavailable." repeat each other. A body such as "This
  panel's data can't be shown." would read better. This is copy polish, not a ruling issue.
- The removed desktop card inherits `.panel-grid-card { cursor: pointer }`, but clicking it does nothing (by design: there
  is no detail view). A `cursor: default` modifier on the removed card would stop it looking clickable. The drag handle
  keeps its own cursor.
- On the phone, the actions ("Delete panel", "Bind to another Output") are left-aligned under a centred state block
  (`owner-phone-light.png`). Centring them, or left-aligning the state, would read as one unit.
- The server's `hasPipelineFedPanels` on the dashboard list (HEL-1646) still counts a removed panel's bound Output, while
  the client's `usePipelineFedFlagSync` now records `false` once panels load. On a dashboard whose only Output panels are
  all removed, the phone skeleton can reserve the refreshed-line slot and then collapse it, a small layout shift. It leaks
  nothing beyond a boolean. This is a candidate follow-up for triage, not a blocker.
- Gate-hygiene: the evaluator's `evaluation-3.md` is untracked in the worktree (`git status`: `?? .../evaluation-3.md`). It
  should be committed with the artifacts.
- No gate defect to record. None of the reports I read discloses unsound evidence mtimes, and none of my conclusions rests
  on mtime ordering. Each cites pixel coordinates in a persisted image, a file:line, or pasted command output.
