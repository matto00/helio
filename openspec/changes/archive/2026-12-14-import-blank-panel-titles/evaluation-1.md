## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: ab7bc1f974a3cec7955f2f9d6b9a89c0b53fb46a. Diff base: 5461378083b5d878c97ab3bd45ee053cda281dec, resolved live with
`resolve-review-base.sh`.

### Phase 1: Spec Review — PASS

- AC1 (import follows the create rule, decision recorded): `DashboardSnapshotImport.importSnapshot` normalizes each
  entry title once with `RequestValidation.normalizePanelTitle`. The same normalized `payload` goes to
  `validateSnapshotPayload`, `validateGroupEntries`, `validateImportPanels` and `dashboardRepo.importSnapshot`, so the
  title has one source (D1). design.md D1 records "default, not refuse" and why (round-trip of existing exports).
  Checked live on the lane backend: importing `""`, `"   "` and `"  Revenue  "` stored `Untitled Panel`,
  `Untitled Panel` and `Revenue`. Stored blank titles display sensibly through the D3 helper (see Phase 3).
- AC2 (labels never blank): every D4 site is covered, either directly or at the component that receives the title.
  I checked each receiver myself:
  - `PanelInspectView` normalizes `panelTitle` inside its aria-label. This covers PanelCard:273,
    PanelFullscreenOverlay:206/271, StoryMemberBody:145 and PublicStoryCard.
  - `AppearanceEditor` normalizes its three aria-labels. Its editable `#panel-title` input still binds the raw `title`.
  - `ProvenanceTrigger` trims, then falls back to "Data provenance". This covers PanelProvenance:25,
    OutputPanelSection:57, PanelDetailModal:330 and PublicPanelBody:189.
  - `storedGroups.ts` produces `group.title` for StoryPanelCard, StoryStackCard and PublicStoryCard.
  - Derived story groups never have a blank title: `storyGroups.ts` `isDefaultTitle` excludes `""`, and line 139 trims.
  - I re-ran the sweep grep over non-test `frontend/src`. Every remaining raw `panel.title` use is one of these:
    an edit or initial value (PanelCard:175, RemovedPanelCard:103, usePanelDetailEditState), a receiver-covered
    prop, grouping (storyGroups:98), or a site design.md leaves as is with a reason (keyNumbers, useRecentChanges,
    proposal reviews, command palette).
- AC3 (red tests on current code): reproduced independently. In a scratch `git worktree add --detach` at ab7bc1f97, I
  checked out the base versions of the 4 backend main files and of `frontend/src`, keeping the new tests.
  - Backend (`ApiRoutesBlankPanelTitleSpec`, `PatchSetUndoBlankPanelTitleSpec`,
    `PatchSetApplyBlankPanelTitleRollbackSpec`): 0 passed, 5 failed. The failure messages match
    `evidence/red-backend.txt` exactly, for example `Set("", "   ", "  Revenue  ") was not equal to Set("Untitled Panel", "Revenue")`,
    `"[] (copy)" ...`, `Some("unrecoverable") ...` and `"[fail]ed" ...`.
  - Frontend: PanelCardHeader.blankTitle failed 2 tests and GroupRenderer.blankTitle failed 1. That is 3 failed, which
    matches `evidence/red-frontend.txt`.
  - The red evidence is credible. I removed the scratch worktree afterwards.
- Tasks: all checked, and each matches the diff. D5 (duplicate strips the suffix, then normalizes) and D6 (both update
  inverses normalize) are implemented and tested separately; mutations M4/M5 in the evidence show the two sites are
  independent.
- Scope creep: none beyond the design. The `entries.ts` trim is listed in D4.
- Regressions: none found. Relevant backend shards and the full jest suites pass (Phase 2).
- API contracts and schemas: no shape change, none needed.
- CONSTRAINTS C1 (red first, committed before implementation): met through the fallback that lane constraint C12
  sanctions. The pre-commit hook refused the red-only commit (`evidence/red-commit-refused.txt`, which shows exactly
  the 2 new suites failing), so the red output is kept as `.txt` and committed with the implementation. My own red
  re-run above backs up the claim.

### Phase 2: Code Review — PASS

Gates, run fresh by me in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: exit 0. `npm run format:check`: all files pass. `npm run typecheck`: exit 0.
- `npm test`: root 134/134 suites and 1377 tests passed; frontend 1233/1233 suites and 12486 tests passed. Exit 0.
- `npm --prefix frontend run build`: exit 0.
- Backend (lane DB): `nice -n 19 sbt -J-Xmx3g testOnly` over 14 suites: the 3 new specs, ApiRoutesDuplicateExportImportSpec,
  ApiRoutesImportRoundTripSpec, DashboardSnapshotValidationSpec, PatchSetApplyServiceSpec, PatchSetUndoInverseSpec,
  PatchSetUndoPanelDashboardSpec, PatchSetPreviewWriteParitySpec, PatchSetUndoRoutesSpec, PatchSetRoutesSpec,
  PanelGroupRouteSpec and ApiRoutesDashboardCanvasSpec. Result: 147 succeeded, 0 failed. Full `testFull` was not
  run (lane C5 shards it); these suites cover every changed backend path.

Review:
- CONTRIBUTING [mechanical]: imports are used and no inline FQNs were added. The Scala `slick...api._` imports inside
  test bodies follow the existing spec style. File sizes stay under budget: PanelDetailModal.tsx is 396 (was 395) and
  PatchSetApplyRollback.scala is 383 (was 382). The new files are small.
- DESIGN [mechanical]: no styling or token changes. The copy "Untitled panel" is sentence case and matches the
  existing GroupStep/GroupEditor literals, which now use the helper.
- DRY: `panelDisplayTitle` is the single helper. Backend reuses `normalizePanelTitle` everywhere, with no new rule.
- Tests are meaningful: red on base (reproduced), and they include the guard for the normalize-first ordering (M2)
  and a check that a stored "Untitled Panel" shows as-is (PanelCardHeader.blankTitle case 3).
- MobilePanelStack.story.test.tsx `"launch "` → `"launch"`: a legitimate behaviour change, not a fixture edited to
  hide a defect. The fixture's trailing space exists to test story grouping. The flag-off test asserted
  `textContent` only incidentally, and D3 deliberately trims display titles. In HTML the trailing space was invisible
  anyway. The test's intent (one card per panel, same order) still holds.
- Behaviour notes (no fix needed): the update inverses now also trim a padded prior title. PATCH already trimmed
  before this change (`resolvePatch`), so the stored outcome does not change.

### Phase 3: UI Review — PASS

Dev servers started with start-servers.sh (lane DB) on ports 7566/10473. I created a fresh example.test user and
imported a dashboard, then set the blank titles with SQL by exact panel id (`""` and `"   "`) to simulate legacy rows.
- Grid at 1440: headings and their `title` read `Untitled panel`, `Untitled panel` and `Revenue`. Buttons are named
  `Untitled panel panel actions`, `Fullscreen Untitled panel` and `Move Untitled panel panel`. The titled panel's
  labels are unchanged (`Revenue panel actions`).
- Settings modal from the actions menu ("Customize"):
  - Dialog aria-label is `Untitled panel settings`, heading `Untitled panel`.
  - The appearance aria-labels use the fallback.
  - The editable `#panel-title` input value is `""`, the raw title, as designed.
- Public share viewer (`/dashboards/:id/panels?token=`): section aria-labels and h2 headings read `Untitled panel`
  (twice) and `Revenue`.
- Live duplicate of the stored-blank panel returned `Untitled Panel (copy)`.
- Breakpoints 375, 768, 1100 and 1440: no horizontal overflow, and the mobile stack headings read `Untitled panel`.
- Console: no errors during these flows. The only error was a pre-login 401 on `/api/auth/me` on the login page.
- Cleanup: I deleted the user and their dashboard with buildUserDeleteSql by exact id (0 rows remain), stopped the
  servers with stop-servers.sh, and left the worktree clean.

Evidence is the DOM text above, quoted directly, so no screenshot is needed as proof.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `ProvenanceTrigger.tsx:59` uses its own trim and falls back to "Data provenance" instead of using
  `panelDisplayTitle`. This is deliberate and never blank, but it is a second fallback rule. Consider a one-line
  comment there pointing to the helper so a later sweep does not "fix" it.
- design.md D6 says "a titled prior is passed through unchanged". In fact a padded prior is now trimmed by the
  inverse (harmless, because PATCH already trimmed). Consider tightening the wording at archive time.
