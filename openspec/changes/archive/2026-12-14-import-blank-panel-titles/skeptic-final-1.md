## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: e83e539e0cee9a059de2aa807e429a01be596045 (implementation ab7bc1f97 plus a merge of origin/main).
Diff base resolved live with `resolve-review-base.sh`: 3db06dcd602856f6dc233d4072b6b7894797aa77.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/import-blank-panel-titles/HEL-2134`.
- **AC1, import applies the create rule.** `DashboardSnapshotImport.importSnapshot` maps each entry title through
  `RequestValidation.normalizePanelTitle(Some(entry.title))` once. That one `payload` feeds validation, group
  validation, `validateImportPanels` and `dashboardRepo.importSnapshot`, and the only caller is `DashboardService:307`.
  design.md D1 records the choice (default, not refuse) and the reason (export round-trip).
  Live probe on the lane backend: importing `"   "` stored `'Untitled Panel'`. An export holding a stored `''` title
  re-imported with `201` and stored `'Untitled Panel'`. PATCH with `"  "` is still `400 "title must not be blank"`
  (unchanged).
- **AC1, stored blank titles render sensibly.** On the live grid, a panel stored as `''` (set by exact-id SQL) renders
  heading and `title` as `Untitled panel`. Its buttons are named `Untitled panel panel actions`,
  `Fullscreen Untitled panel` and `Move Untitled panel panel`. A stored `Untitled Panel` shows as-is, and `Revenue` is
  unchanged. Screenshots, dark then light:
  `/home/matt/Development/helio/.concertino/runs/HEL-2134/evidence/.concertino/scratch/HEL-2134/skeptic-final/grid-light.png` (dark)
  and `.../grid-light2.png` (light). Both themes show parity, and the console had 0 errors.
- **Editable inputs keep the raw value.** Rename on the blank panel focused `input[aria-label="Panel title"]` with
  value `""`. Escape cancelled it, and the DB row was still `''` afterwards.
- **AC2, the label sweep.** I re-grepped non-test `frontend/src` for `.title` and `panelTitle` uses myself. Every
  remaining raw use is one of these:
  - an edit value (PanelCard:175, RemovedPanelCard:103, usePanelDetailEditState);
  - a prop whose receiver now normalizes (PanelInspectView, AppearanceEditor, ProvenanceTrigger);
  - a `group.title` that comes from `storedGroups.ts` (now `panelDisplayTitle`), or from derived groups, which
    `isDefaultTitle` keeps non-blank;
  - a site D4 leaves as is with a reason (keyNumbers and useRecentChanges fall back to the Output name; proposal
    reviews; the command palette; askPanelTitle).
- **D5/D6.** Duplicate strips the copy suffix, then normalizes. Live: duplicating the stored-`''` panel gave
  `'Untitled Panel (copy)'`. Both update inverses normalize. Each has its own spec, and mutations M4 and M5 show the two
  sites are independent.
- **AC3 and the gates, re-run fresh by me.**
  - Backend: `nice -n 19 sbt -J-Xmx3g testOnly` (lane DB) over the 3 new specs, ApiRoutesDuplicateExportImportSpec,
    ApiRoutesImportRoundTripSpec and PatchSetUndoInverseSpec: `Tests: succeeded 32, failed 0`. The JUnit XML timestamps
    show the 3 new specs ran in this run (3+1+1 tests, 0 failures).
  - Frontend jest, 23 path patterns over every touched area: `Test Suites: 72 passed; Tests: 454 passed`.
  - `npm run lint` exit 0, and `npm run typecheck` exit 0.
  - Red evidence: I did not reproduce red myself. The evaluator did, in a scratch worktree, with failure strings that
    match `evidence/red-*.txt`. Reading the code confirms it: the base import passed `entry.title` verbatim, so the
    `Set("", "   ", "  Revenue  ")` failure is what the test must produce on base. The mutation log M1 to M6 shows every
    test can fail.
- **Cleanup.** I deleted the test user with `buildUserDeleteSql` by exact id and email. Afterwards 0 user rows and 0 of
  the 2 dashboards remain. I stopped the servers with stop-servers.sh (`STOPPED ports=7566,10473`) and set the browser
  theme back to dark.

### Verdict: CONFIRM

### Non-blocking notes

- Two capitalisations sit side by side in the screenshots. A legacy stored-blank panel displays `Untitled panel`, while
  an imported or created blank panel stores and displays `Untitled Panel`. design.md "Risks" accepts this. It only shows
  for legacy blank rows, but a later copy-consistency pass could align the backend default with the sentence-case copy
  style.
- I agree with the evaluator's two suggestions: add a comment at `ProvenanceTrigger.tsx:59` about its own trim, and
  correct D6's wording that a titled prior is "passed through unchanged" (it is now trimmed).
- No mtime-ordering evidence was relied on.
