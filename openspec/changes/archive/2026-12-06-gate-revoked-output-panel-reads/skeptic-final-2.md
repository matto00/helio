## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `dc7eaa44a7c6cf5eb81c0fc314b7cc7c43859781`. Review base resolved live with `resolve-review-base.sh` =
`2d8b6844bcb2fdda0af50d27427071d083bc1ed4` (`origin/main` re-fetched: unchanged).

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`.

**Diff and migration.**
- `git diff 2d8b6844b...HEAD`: 55 files.
- `--name-only | grep -iE 'migration|db/'` found nothing, so the diff has no Flyway migration.
- The delta since the round-1 gate (`ed73120ed..HEAD`) is frontend, e2e and change-dir files only. It touches no backend.

**Backend.** My own run on HEAD, lane DB exported: `nice -n 19 sbt -J-Xmx3g "testOnly PanelOutputStandingRoutesSpec
PanelOutputAccessSeamSpec AskAccessStandingSpec OutputHistoryQueryCountSpec"` gave `Tests: succeeded 17, failed 0` /
`All tests passed`. It covers:
- revoke: owner, viewer and share-link holder are all withheld;
- re-grant restores;
- a public grant never keeps the Output live;
- a viewer grant never counts;
- losing the pipeline grant withholds it, even on a dashboard the creator owns;
- panel-status and changes;
- create, PATCH and batch writes store nothing;
- the seam fixture;
- ask scope.

The round-1 report already traced every read path to the gate. The backend has not changed since, and I accept that trace.

**Live wire, my own seed** (owner, editor and viewer; the editor's panel sits on the owner's dashboard; the editor was revoked
through the real `DELETE /permissions` route, `revoke=204`):
- The owner's panel list marks the editor's panel `outputAccess: "removed"`, with no `dataAsOf`. The owner's own panel stays
  live.
- Share-token rows for the removed panel return `{"columns":[],"items":[],"total":0}`. The live panel returns its 3 rows.
- Share-token `/history` for the removed panel returns `404`.
- `/panel-status` lists only the live panel, and its sources are only `["owner source"]`.
- No user, owner or grant id appears anywhere. `config.outputId` is still in the list, as it was before this change for every
  panel.

**Frontend gates, my own runs on HEAD** (after `npm ci`):
- `typecheck`, `lint` and `format:check`: clean.
- jest with 3 workers, `--testPathPatterns="removed|PublicDashboardViewerPage|PanelCardHeader|features/panels/ui/grid"`:
  `Test Suites: 63 passed` / `Tests: 330 passed`.

**UI.** I used my own Playwright contexts on lane port 7295, not the shared MCP browser. I captured light and dark at
1440x900, 768x1024 and 390x844, for the owner, the viewer and the share link. Log persisted:
`/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/skeptic2-shots/log.txt`.
- Every role, viewport and theme had `consoleErrors=[]`, and no request named the removed panel, on the app or on the share
  view.
- **Round-1 CR1 (centre the desktop state): resolved in the app.**
  - The owner card spans y=505-877 and the header ends at about y=560. The state spans y=627-791, so its centre (709) sits
    at the body's centre (about 718), in both themes.
  - Screenshot: `.../skeptic2-shots/owner-desk-light.png`, and `owner-desk-dark.png`.
- **Round-1 CR2 (Delete last): resolved.**
  - The removed menu is `["Rename","Bind to another Output","Delete"]` in light and dark. The live menu is
    `["Rename","Customize","Duplicate","Delete"]`.
  - Screenshot: `.../skeptic2-shots/owner-desk-menu-dark.png`.
- **Round-1 CR3 (neutral share glyph): resolved.**
  - The share state renders `lucide-circle-slash` on desktop and phone, in both themes. The signed-in state keeps the lock.
- The phone actions are now centred under the state (`owner-phone-dark.png`). Clicking the removed card opens no dialog.

### Verdict: REFUTE

The security fix is correct and green, and round 1's three requests are fixed on the signed-in surfaces. Two problems remain,
both reproduced in light and dark. The share-link desktop card has the same defect CR1 fixed on the owner's card. And the
`cursor: default` rule this round added has no effect in the running app.

### Change Requests

1. **Centre the share-link/public desktop "Unavailable" state in the card body, as round-1 CR1 did for the signed-in card.**
   - **Where:** `frontend/src/features/dashboards/ui/PublicPanelGrid.tsx:101-102`. `PublicRemovedPanel` (`PublicRemovedPanel.tsx`)
     renders `UnavailablePanelState` as a direct child of `section.public-dashboard-viewer__card`. That card is
     `justify-content: flex-start` (`PublicDashboardViewerPage.css:53-56`), so the state is pinned under the title.
   - **Measured at 1440 (light and dark identical):**
     - The removed card spans y=408-780 and its state y=464-609. That leaves about 170 px empty below the state and none
       above it.
     - A live never-run Output panel in the same share grid ("Never run") renders "No data available" in
       `.panel-content.panel-content--state` filling y=849-1143 of its card, centred.
     - Evidence:
       `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/skeptic2-shots/share-desk-compare-light.png`
       and `share-desk-compare-dark.png`.
   - **Why it matters:** it is the same off-pattern placement round 1 rejected. It sits on the one surface the owner ruled
     must look like a generic unavailable panel, and a live empty share panel visibly does not look like this.
   - **Fix:** in the grid branch, wrap the state the way live panels are wrapped. Put it in
     `public-dashboard-viewer__card-body` with a `panel-content panel-content--state` body, or an equivalent flex:1 centring
     wrapper. The phone stack item keeps its natural height.
   - **Proof:** pin the wrapper class in `PublicDashboardViewerPage.removed.test.tsx`, plus a live 1440 screenshot in both
     themes.

2. **Make the removed card's `cursor: default` actually apply, or delete it.**
   - **Where:** `frontend/src/features/panels/ui/removed/RemovedPanelCard.css:3`. `.panel-grid-card--removed { cursor: default }`
     has the same specificity as `.panel-grid-card { cursor: pointer }` (`PanelGrid.layout.css:53-55`), and that rule loads
     later and wins.
   - **Measured:** the computed `cursor` on `article.panel-grid-card.panel-grid-card--removed` is `pointer`, in light and dark
     (`log.txt`, `owner-desk-*` / `viewer-desk-*` lines).
   - **Why it matters:** as shipped, the rule and its comment ("does not invite a click") claim a behaviour the app does not
     have.
   - **Fix:** raise the specificity (e.g. `.panel-grid-card.panel-grid-card--removed`), the same idiom
     `MobilePanelStack.css:52` uses to win over `.panel-grid-card`.
   - **Proof:** jest cannot see the cascade, so the e2e spec should assert the computed cursor on the removed card.

### Non-blocking notes
- The share copy "Unavailable" / "This panel is unavailable." still repeats itself (round-1 note, unchanged).
- The round-1 residual stands as a triage candidate: the server's `hasPipelineFedPanels` still counts a removed panel's
  Output.
- No gate defect to record. No report I read discloses unsound evidence mtimes. Every conclusion here rests on persisted
  pixel coordinates, computed styles, file:line or pasted command output, never on mtime ordering.
- Hygiene: my seed users were deleted by exact id and email (`{"removed":0,"failed":0,"total":3}`, then a count of 0), and
  the servers were stopped with `stop-servers.sh` (`STOPPED ports=7295,10202`).
