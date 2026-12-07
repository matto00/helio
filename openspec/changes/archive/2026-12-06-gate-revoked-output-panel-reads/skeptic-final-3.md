## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `11c4471bcaf5bb24c7eae9a1bf07179927846fb5`. I resolved the review base live with `resolve-review-base.sh`:
`2d8b6844bcb2fdda0af50d27427071d083bc1ed4`. The diff has 58 files and no Flyway migration.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`.

**Round-3 delta** (`dc7eaa44a..HEAD`): frontend, e2e and change-dir files only.
- `PublicRemovedPanel.tsx` wraps the grid state in `public-dashboard-viewer__card-body > .panel-content.panel-content--state`. The stack keeps the bare state.
- `RemovedPanelCard.css` selector becomes `.panel-grid-card.panel-grid-card--removed`.
- `UnavailablePanelState` sets `description=""`.
- `EmptyState.tsx` renders no description `<p>` when `description === ""`.
- The jest test and the e2e spec pin the wrapper, the title-only copy and the computed cursor.

**Backend** (unchanged since round 1). I read the diff:
- `OutputStandingOps` / `OutputStanding.Predicate`:
  - The dashboard clause is owner, or an editor grant with `grantee_id = creator` (this excludes the public NULL grant and viewers).
  - The pipeline clause is the same: owner or editor grant.
  - It runs on the privileged pool (`withSystemContext`) with explicit predicates.
- The gate is wired into:
  - `PublicPanelOutputResolver` (404) and `panelIdsByOutput`;
  - `PublicPanelRowsResolver` (empty page);
  - `PublicPanelListResolver` (`outputAccess: "removed"`, no `dataAsOf`/orphans);
  - `DashboardChangesRepository` SQL;
  - `DashboardPanelStatusService`;
  - `AskAccess`.
- My own run, lane DB exported: `nice -n 19 sbt -J-Xmx3g "testOnly *PanelOutputStandingRoutesSpec *PanelOutputAccessSeamSpec *AskAccessStandingSpec *OutputHistoryQueryCountSpec *DashboardChanges*"` printed `Tests: succeeded 30, failed 0` / `All tests passed.`

**Live wire, my own seed.** Owner, editor and viewer; the editor's panel sits on the owner's dashboard; I revoked the editor via `DELETE /permissions` (`revoke 204`).
- The owner's panel list shows `Editor revenue panel` with `outputAccess:"removed", dataAsOf:null`. The owner's live panel shows `outputAccess:null` and a `dataAsOf`.

**Frontend gates, my own runs after `npm ci`:**
- `typecheck`: exit 0.
- `lint --max-warnings=0`: clean.
- `format:check`: clean.
- jest with 3 workers, `--testPathPatterns="removed|PublicDashboardViewerPage|PanelCardHeader|features/panels/ui/grid|EmptyState|SidebarItemList|shared/ui"`: `Test Suites: 122 passed` / `Tests: 801 passed`.

**e2e.** Servers came up via `start-servers.sh` and `assert-phase.sh` printed `PASS servers`. `npm run e2e -- e2e/hel1863-revoked-creator-output-panel.spec.ts --workers=2` gave `1 passed`.
- The spec includes the new `toHaveCSS("cursor","default")` assertion and the title-only share assertions.
- Its users were deleted from the lane DB; a query found none remaining.

**skeptic-final-2 CR1 (centre the share/public desktop state): RESOLVED.** I used my own Playwright contexts on port 7295, not the shared MCP browser, at 1440 in light and dark.
- Removed card body: y=80-375 (centre 227.5). Empty state: y=171-285 (centre 228). It is centred.
- It uses the same `.panel-content.panel-content--state` body as the live never-run panel, which shows "No data available" centred in body y=849-1143.
- Light and dark coordinates are identical.
- Title only: the text is `Unavailable`, there is no `.ui-empty-state__description` and the icon is `lucide-circle-slash`.
- The 390 stack item keeps its natural height (screenshot).
- The share view had `consoleErrors=[]` and made zero requests naming the removed panel, in every theme and viewport.
- Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/skeptic3/share-loaded-light.png`
  - `.../skeptic3/share-loaded-dark.png`
  - `.../skeptic3/share-390-light.png`
  - `.../skeptic3/share-390-dark.png`
  - `.../skeptic3/log.txt`

**skeptic-final-2 CR2 (removed card cursor): RESOLVED.**
- Computed `cursor` on `article.panel-grid-card--removed` is `default` for the owner and the viewer, in light and dark.
- The live card is still `pointer`. Source: `log.txt`.
- Owner and viewer copy and placement are unchanged from round 2: `owner-desk-dark.png`, `owner-desk-light.png`, `viewer-desk-light.png`.

**The owner page's one console 404** is `GET /api/pipelines/<owner's never-run "Never pipe">/runs/latest`. I probed and identified it. It comes from the never-run comparison panel I seeded, sits on a path this change does not touch, and has nothing to do with the removed panel. The viewer page had no errors.

**EmptyState change: safe.**
- `description` is typed `string`. The only literal `""` caller in `frontend/src` is `UnavailablePanelState`.
- The one `?? ""` fallback is `SidebarItemList.tsx:189`. It is reached only when `emptyIcon` is set, and its only `emptyIcon` caller (`AssistantContextList`) supplies `emptyDescription`.
- Dynamic callers (`StepPalette` `error`, `PanelListEmptyStates` `createDashboardError`) previously rendered an empty zero-height `<p>` plus a flex gap. They now drop the stray gap, which is no regression.
- No test or CSS targets an empty `.ui-empty-state__description`.

**Acceptance criteria:**
- **AC1 (read-time check, "access removed" state): met.** The standing predicate is on every panel read path. The owner and viewer see "Access removed" in place. The share view shows "Unavailable". C2 and C3 are covered by the specs.
- **AC2 (lock/detach alternative):** the owner chose option a.
- **AC3 (test of revoke, then owner read and share-link read): met.** `PanelOutputStandingRoutesSpec` and the e2e spec both cover it.

**C9:** title only, no body line, neutral glyph: verified live.

### Verdict: CONFIRM

### Non-blocking notes
- Carried over from earlier rounds (a triage candidate): the server's `hasPipelineFedPanels` still counts a removed panel's Output.
- The share glyph uses EmptyState's standard accent icon tint, as every sidebar-variant empty state does. The shape is the neutral circle-slash.
- No gate defect to record. No report I read discloses unsound evidence mtimes. My conclusions rest on persisted coordinates, computed styles, file:line and pasted command output.
- Hygiene:
  - I deleted my 3 seeded users by exact id with `buildUserDeleteSql` against `helio_hel1863`; a count afterwards was 0.
  - I stopped the servers with `stop-servers.sh` (`STOPPED ports=7295,10202`).
  - The worktree is clean.
