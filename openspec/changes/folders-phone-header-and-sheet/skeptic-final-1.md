## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 23ba65c21cbcc02d184092a007412faec0c09bc0. Diff base resolved live: a2eb694eabe5aae34a005e36ad8c80ccac61ef34
(`resolve-review-base.sh`, exit 0). The cwd guard passed. Lane DB helio_hel2078 was exported in the same command as
start-servers.sh and Playwright. No .env file was opened. Servers were stopped with stop-servers.sh (`STOPPED
ports=7510,10417`). My throwaway user (id 1242b617-…) was deleted by exact id with buildUserDeleteSql; the count
afterwards is 0.

### What I verified (with evidence)

**Diff read in full** (frontend source, CSS, the 4 e2e specs). The change is frontend only:
- `.folder-table__pin` uses sticky positioning with a width of `100cqi`.
- `container-type` is added to the connectors wrapper. The other two wrappers already had it (`PipelineListTable.css:111`, `SourceListTable.css:206`).
- `position: relative` is added to the pipelines and sources scrollers.
- The sources table gets `min-width: 840px` at widths up to 640px.
- The new folder-header 44px rules sit behind `(max-width: 768px), (pointer: coarse)`.
- The sheet gets a `folders` prop, `MobileNavSheetRow`/`MobileNavSheetFolderList`, and `usePickerFolders`, which fetches only at phone width and only for the current kind.

No file is over 400 lines, and `MobileNavSheet.tsx` got shorter.

**AC1: folder header reachable at 390 px with no sideways scroll.** Measured in the running app (port 7510) at both
scroll ends:
- pipelines: scroller 24–366. The pins are 24–366 at both ends and the menu trigger sits at 326–354. Page and main overflow are 0.
- sources (dark): the pins are 24–366 at scrollLeft 498 and the trigger at 330–358. A long folder name is cut with an ellipsis and the menu stays visible.
- connectors (dark): the trigger is at 326–354 both at scrollLeft 0 and at 538.

Screenshots:
- `…/evidence/.concertino/scratch/HEL-2078/skeptic/pipelines-390-light-start.png`
- `…/pipelines-390-light-end.png`
- `…/sources-390-dark-start.png`
- `…/sources-390-dark-end.png`
- `…/connectors-390-dark-end.png`

(Prefix: `/home/matt/Development/helio/.concertino/runs/HEL-2078/evidence/.concertino/scratch/HEL-2078/skeptic/`.)

Dashboards: there is no dashboards folder list at 390 px; the side list is not mounted (`App.tsx:103-104`, design D2). On a phone, dashboards folders live in the sheet. That is a fair reading of the AC.

**AC2: the phone sheet groups by folder.** I opened the sheets in the running app:
- dashboards (light): the Boards folder, the active row with its dot, Share on each row, then Unfiled.
- sources (light): a long folder name, then Unfiled.
- pipelines (dark): Finance saved collapsed shows a chevron-right, the empty folder shows a count of 0, then Unfiled. Tapping Finance expands it in place, the sheet stays open, and the change is saved (the 1280 px table afterwards shows Finance expanded).

Screenshots: `sheet-dashboards-390-light.png`, `sheet-sources-390-light.png`, `sheet-pipelines-390-dark-collapsed.png`, `sheet-pipelines-390-dark-expanded.png`.

**HEL-2077 grantee scoping.** By construction, `usePickerFolders` reads only the caller's own slice. I read the e2e scenario (`hel2078-phone-sheet-folders.spec.ts:182`): the owner files a shared pipeline in "Owner private folder", and the grantee files it in "Shared work". The test asserts the grantee's sheet shows "Shared work" with the Shared subtitle and that the owner's folder does not appear at all. It passed in my run.

**AC3 and desktop unchanged.**
- 1280 px pipelines screenshot (`pipelines-1280-light.png`): the table and side list look the same as their sibling screens.
- I compared the persisted `before-1280-*` / `after-1280-*` pairs by sha256. Six of nine pairs are byte-identical: connectors-light, pipelines-light/dark, sources-light/dark and sources-side-light. I looked at dashboards-side-dark side by side and it is visually identical.
- `hel2078-desktop-unchanged.spec.ts` compares header boxes and the folder request set with hard-coded base values. It passed on base in the red run, so the check can fail; it is not vacuous.

**My own e2e run (2 workers, lane DB, DEV_PORT 7510, no pipes):** 61 passed, 0 failed (3.6 min). It covered:
- hel2078-overview-widths
- hel2078-folder-header-pinned (390 px coarse 44px hit regions, 1024 px coarse side lists)
- hel2078-phone-sheet-folders
- hel2078-desktop-unchanged
- hel1668-phone-sheet (the sheet regression spec, so a failure would have counted as a finding)
- hel2077-shared-pipeline-lists

**Jest:** `src/shared/chrome`, `src/features/folders` and `DashboardList.folders.touch.css.test.ts`: 36 suites, 384 tests, all passed. Typecheck is clean. The evaluator's full-suite, lint and format output in evaluation-2.md is pasted and unambiguous.

**Red first.** `red-run-before-implementation.txt` records 25 failing Playwright tests and 5 failing jest suites with the measured premise. Two examples: on base the pipelines trigger is at x=730 against a scroller ending at 366; the sources header slides to x=-47 at the scroll end. The 6 tests that passed are named guards. The file was committed in 10e32a9b9 together with the implementation, because the hook refused a red commit (allowed by C12). The PR body must say so.

**DESIGN.md §3 touch targets.**
- The sheet's folder disclosure and the overview disclosures are 44px tall (the e2e logged `header h=44`; I measured toggle h=44).
- The ActionsMenu trigger keeps its existing 44px expander.
- The 44px hit regions under a coarse pointer are checked by bisection in the e2e, which passed.
- The sheet hover is behind `(hover: hover)`, so a touch tap leaves no sticky hover fill.

**Console:** only the 401s from before login and 404s from pipeline `/schedule`. Both happen without this change.

**HEL-2079:** the change does not touch focus after a move, so it is not affected.

**HEL-2097: made worse on the sources page only (raised as the brief asks; see notes).** At 390 px, after Move to on a source row, the picker's buttons are:

| | Folder button | Unfiled | Cancel |
|---|---|---|---|
| HEAD (scrollLeft 498, the only place the trigger is reachable) | −458…−226 | −222…−165 | −161…−110 |
| Base (scrollLeft 0) | 40…272 | 276…333 | 40…91 |

So on HEAD the whole picker is off-screen to the left; on base it was fully visible.

How the base figures were obtained: I reverted only the new `min-width` rule with an injected style. This override is an approximation of base, not a base checkout. It is corroborated by the red run: on a real base, the folder trigger and toggle moved by 79 px between scroll ends (330→251), and my override gives exactly that scrollLeft of 79.

Screenshots: `sources-390-light-moveto-head.png` and `sources-390-light-moveto-baseapprox.png`.

On pipelines the picker is equally off-screen on HEAD and on base, so that page did not change.

### Verdict: CONFIRM

The three ACs are met, I verified them in the running app, and fresh gates are green. I do not refute over the sources picker:
- The base layout that kept that picker on screen was a crushed sources table. In the base-approximation screenshot, the column headers overlap ("Location", "Used by" and "Updated" collide), and "Move to" is clipped at the edge.
- HEAD gives sources the same legible, scrolling table as its siblings, pipelines and connectors.
- The picker placement now fails the same way it already failed there. Fixing it on every surface is HEL-2097's acceptance criterion, which the owner ruled out of scope here.

### Non-blocking notes

- **Raise to the driver (per the brief):** this change makes HEL-2097 worse on `/sources` at 390 px. Before, the Move to picker was visible at scroll start. Now:
  - the row actions need about 500 px of sideways scroll (before: 0–79);
  - the picker then opens fully off-screen to the left, at x ≤ −110.

  HEL-2097 should list sources as now affected like pipelines and connectors. The one-line remedy would be to wrap the MovePicker extra-row content in `.folder-table__pin`, as was done for the folder error row. That is a placement change, so it belongs to HEL-2097.
- `hel2078-overview-widths.spec.ts` checks the sources row actions against base only at 768, 1100 and 1280. The 390 px trade-off above is not locked by any test.
- The pre-existing bug the evaluator reported still reproduces: after a cold deep link to `/pipelines/:id`, the sheet shows the "Build your first pipeline" empty state. It needs a follow-up.
- Minor polish:
  - Sources folder header rows are 60 px tall against 52 px on pipelines and connectors, because the pin takes the table's density padding.
  - In the sheet, the Unfiled title text sits about 1 px left of the folder chevron column, because the toggle has a 1px transparent border.
  - Neither is a blocker.
- Process note: my focused jest run piped its output through `grep`, against C5. The e2e run was not piped.
