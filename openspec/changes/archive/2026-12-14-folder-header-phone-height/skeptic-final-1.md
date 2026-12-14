## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `4c199ab64f73763fbe345730be0baba1ae3fba93`. The base was resolved live by `resolve-review-base.sh` to
`4abc5f5d4882bf5a8891d3032ea9e346cbf1aacf`. The code diff is three files: `FolderedTableBodies.css` (+22),
`FolderedTableBodies.css.test.ts` (+25) and `e2e/hel2107-folder-header-heights.spec.ts` (+135/-5). Dev server 7559,
backend 10466, lane DB `helio_hel2127`.

### What I verified (with evidence)

- **Unit test.** `npm test --testPathPatterns=FolderedTableBodies` (3 workers): 2 suites, 19 tests passed.
- **Guard plus touch-floor spec on the final CSS.** `hel2107-folder-header-heights` and `hel2078-folder-header-pinned`
  ran together: 32 passed. The `M|` lines reproduce every "after" cell in measurements.md. At 390 px the header is
  45.5 / 45 / 45 in both densities and both themes, the toggle is 44, and Unfiled equals the folder header. At 1280 px
  the header matches the baselines and Unfiled equals the folder header. The extra row's inset is 8/8 (Comfortable) and
  4/4 (Compact).
- **Root cause of the `0 0.5px` literal, reproduced on the final structure.** I replaced the final value with
  `padding-block: 0` and ran `hel2078-folder-header-pinned`. Exactly the two connectors touch-floor tests failed, light
  and dark: "bisected y-axis hit extent ... Expected >= 43.75, Received 43.5". The other 18 passed. This matches the
  recorded probe: in the border-collapse layout the next row's cell takes the pin's last 0.5 px at the connectors
  table's fractional offset. The literal is measured, documented in place, and pinned by the unit test's exact
  `0 0.5px` match. I accept it.
- **The guard fails against the FINAL rule.** Each mutation was a temporary edit, reverted with `git checkout --`. The
  file's sha256 (`07383e8c...`) was identical before and after, and the tree is clean apart from the orchestrator's
  untracked `evaluation-2.md`.
  - M1, the gated header-padding rule removed: 4 failed (every 390 px test, "phone folder header height"), 8 passed.
  - M2, `0` instead of `0 0.5px`: the neighbour touch floor fails on connectors (above).
  - M4, the gated rule unscoped to bare `.folder-table__pin` with `0 0.5px`: both extra-row tests failed
    (`top=0 bottom=0.5 expected=8/4`), 10 passed.
  - M5, both Unfiled title rules removed: 4 failed (1280 px, "Unfiled header 43 vs folder header 45", and so on).
  - M6 (new), only the gated `min-height: 44px` restatement removed: 4 failed (390 px, "Unfiled header 29 vs folder
    header 45"). This confirms the specificity hazard the CSS comment names.
- **Neighbour geometry specs, full files.** I ran nine files on the final CSS (`hel2078-overview-widths`,
  `-folder-header-pinned`, `-phone-sheet-folders`, `-move-picker-pinned`, `-desktop-unchanged`,
  `hel2106-empty-folder-width`, `hel2035-resource-folders-layout`, `hel2097-move-picker-hit-areas`,
  `hel2108-folder-move-error`) with 2 workers: 78 passed, 0 failed, 0 flaky. `hel2078-overview-widths:162` passed.
- **AC trace.**
  - AC1 (DESIGN.md basis; before/after at 390 and 1280, both themes, both densities): measurements.md cites "The 44px
    touch floor" (grow-the-box rows are the phone idiom) and has full before/after tables. Met for the resting header.
  - AC2 (Unfiled = folder): `FolderedTableBodies.css:41-43` and `:69-71`, guarded on every width. Met.
  - AC3 (guard updated and failable): met, proven by the mutations above.
- **Visual check in the running app** (screenshots, looked at). Resting headers at 390 px (pipelines, dark) and on
  sources at 390 and 1280 px (light): the folder and Unfiled headers are flush, the rhythm against the item rows is
  sensible, light and dark match, and tokens are used. Note: the first screenshot is named
  `...-light-comfortable.png` but was taken in DARK theme (the account default before I set `helio-theme`). The name
  is wrong; its content is the dark resting state.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic-390-pipelines-light-comfortable.png` (dark, resting)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic-390-sources-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic-1280-sources-light.png`
- **The rename and delete header states at 390 px (tasks.md 1.5).** The executor did not record these. I measured
  them:
  - Rename: the row is 45, the pin 44.5, the "Folder name" input 44. The input now fills the row edge to edge, and
    its border sits directly on the column-header border.
  - Delete confirm: the row is 120 and the pin 119.5. The Confirm and Cancel buttons (44 px) end **0.5 px** above
    the row's bottom border. I injected a page-level style (no code change) that restores
    `padding-block: var(--density-row-pad-y)` on the header pin. With it the same state is 135.5 px tall with an
    **8 px** gap under the buttons, which is the pre-change look.
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic-390-pipelines-dark-delete.png` (after),
    `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic-390-pipelines-dark-delete-BEFORE-probe.png` (padding restored),
    `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic-390-pipelines-dark-rename.png`.
  - These are self-authenticating DOM measurements (`getBoundingClientRect`) taken in the same session, not
    mtime-ordered evidence.

### Verdict: REFUTE

The resting-state change is sound, well measured and properly guarded. The defect is the other states. The zeroed
padding applies to `.folder-table__header-row .folder-table__pin` in every state, including the delete confirm and
rename that `FolderHeader.tsx:137-160` renders inside the same pin. On a phone, the delete confirm's Confirm and Cancel
buttons now sit on the next row's border with no inset below them, while the pin keeps 12 px of inset at the sides.
That is a visible regression an experienced eye would reject. It falls outside the spacing rhythm DESIGN.md asks for,
and it is exactly the state tasks.md 1.5 told the executor to record. The checkbox is ticked, but measurements.md
says "the height of the header row itself in those two states was not separately recorded".

### Change Requests

1. **Keep the delete-confirm inset under the touch gate.** In `frontend/src/features/folders/ui/FolderedTableBodies.css:65-67`,
   the 390 px delete-confirm state (`.dashboard-list__folder-confirm` inside the header pin) must keep a bottom inset
   below Confirm/Cancel, the density inset it had before (8 px Comfortable, 4 px Compact). It must not end 0.5 px from
   the row border. Either scope the zero-padding rule to the resting header, for example
   `.folder-table__header-row .folder-table__pin:not(:has(.dashboard-list__folder-confirm))`, or give
   `.folder-table__pin .dashboard-list__folder-confirm` its own bottom padding under the gate. Keep the 0.5 px
   compensation for the resting row, and keep the extra rows untouched (the M4 guard). Also decide whether the rename
   input should keep an inset above and below. As shipped it fills the 44 px row edge to edge with its border on the
   column-header line. Record the decision either way.
2. **Record task 1.5 honestly, and guard the confirm inset.** In `measurements.md`, record the rename and
   delete-confirm header measurements at 390 px (row height, and the gap under the confirm buttons) before and after,
   or untick 1.5. Add a 390 px e2e check to `e2e/hel2107-folder-header-heights.spec.ts` that opens "Delete folder" and
   asserts the gap between the Confirm button's bottom and the header row's bottom equals the density inset. Show it
   red against the current CSS.

### Non-blocking notes

- After the fix, re-run `hel2078-folder-header-pinned`, since the confirm buttons' hit regions there are bisected.
- The evaluator's non-blocking note still stands: the guard does not assert Comfortable == Compact at 390 px directly.
- Gate-defect check (CON-160): no report I drilled into relies on mtime ordering. Nothing to record.
