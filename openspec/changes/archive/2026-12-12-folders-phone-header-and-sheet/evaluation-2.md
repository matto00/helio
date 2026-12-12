## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: 0ef339f236d8c7b7739bc19cbb483c5ae54588ae (on top of 10e32a9b9). Diff base: b0c27d808, resolved live.
Base-checkout measurements: /home/matt/Development/helio/.concertino/runs/HEL-2078/evidence/.concertino/scratch/HEL-2078/eval2-base-measurements.txt

### Phase 1: Spec Review — PASS

Cycle-1 change requests:
- **CR1 (pipelines page leak):** fixed. `position: relative` is now on `.pipeline-list-table__scroll`
  (`PipelineListTable.css`). The pipelines exemption is removed from `hel2078-folder-header-pinned.spec.ts`. The new
  `hel2078-overview-widths.spec.ts` asserts `{doc: 0, main: 0}` on all three pages at 390/700/768/1100/1280 in both
  themes. That assertion is red on base: on a real base checkout, pipelines `main` overflowed by 87 px at 700 and 20 px
  at 768 (and 393 px at 390, measured in cycle 1).
- **CR2 (sources `min-width`):** fixed. The rule is now `@media (max-width: 640px) { .source-list-table { min-width:
  840px } }`, and its comment is corrected. The CSS lock checks both the media block and that the base rule has no
  min-width.
- **CR3 (wider-width evidence):** added. The widths spec checks the sources table's scroll amount against base values at
  768/1100/1280.

All ACs are met: the folder menu is reachable without page-level sideways scrolling on all three overview pages, the
phone sheet groups by folder, and red-first was confirmed in cycle 1.

### Phase 2: Code Review — PASS

Gates, run fresh in WORKTREE_PATH with no pipes or redirects (C5):
- lint, format:check and typecheck: clean.
- `npm test`: root 130 suites / 1339 tests passed; frontend 1179 suites / 12024 tests passed.
- `npm --prefix frontend run build`: OK.

Point 3 (the executor's temporary base checkout of `frontend/src`): the working tree is clean. The file set of
`b0c27d808...HEAD` is exactly the cycle-1 file set plus the cycle-2 file set (checked with `diff` on the name lists).
`git diff 10e32a9b9..HEAD` touches only the seven intended files: PipelineListTable.css, SourceListTable.css,
FolderedTableBodies.css.test.ts, the two e2e specs, files-modified.md, and the committed evaluation-1.md. So every
cycle-1 file is byte-identical to 10e32a9b9, and nothing was lost or reverted. I read the cycle-2 hunks in full; they
contain only the intended changes.

### Phase 3: UI Review — PASS

**Point 1: the executor's base claim is confirmed on a real base checkout.** I used `git worktree add --detach` at
b0c27d808, started servers with the lane's `start-servers.sh` pointed at that worktree, confirmed Vite served the base
files, and removed the worktree afterwards. On base the sources table already scrolls sideways by 19 px at 768 and
14 px at 1100 (30 px at 700). The row buttons on base are:
- 768: Move to 637–700, Delete 708–763, scroller right edge 744.
- 1100: Delete 1036–1090, scroller right edge 1076.

HEAD now measures the same (Delete right edge 762.8 at 768 and 1090.3 at 1100; scrollable 19 and 14). So the
regression I flagged in cycle 1 is gone. The "Mov" clipping I attributed to this change in cycle 1 came from the 840 px
min-width. The clipped "Delete" was already there on base.

**640–768 px band (phone shell):**
- Page overflow is 0 everywhere.
- The folder trigger stays inside the scroller at both scroll ends on all three pages.
- At 700/768, pipelines and connectors keep the trigger fixed: 636–664 and 704–732.
- Sources is not pinned in this band: its trigger moves by the table's own small scroll, 30 px at 700 (640→610) and
  19 px at 768. It stays fully inside the scroller, so it is still reachable without scrolling sideways. On base at 700
  and 768, the pipelines and connectors triggers were outside the scroller.

**e2e:** my run (lane DB, port 7510, 2 workers) passed 69 of 69: hel2078-overview-widths, hel2078-folder-header-pinned,
hel2078-phone-sheet-folders, hel2078-desktop-unchanged, hel1668-phone-sheet, hel2035-resource-folders-layout and
hel2077-shared-pipeline-lists.

**Point 4: confirmed pre-existing.** On the base checkout at 390 px, a cold deep link to `/pipelines/<id>` followed by
opening the sheet shows the "Build your first pipeline" EmptyState although the user owns 2 pipelines. It is not caused
by this change; it belongs in a follow-up.

### Overall: PASS

### Non-blocking Suggestions
- Follow-up (report to the driver; don't file it): opening the phone item sheet after a cold deep link to
  `/pipelines/:id` shows the EmptyState while the user's pipelines list is not loaded (reproduced on base b0c27d808).
- In the 641–860 px band the sources folder header shifts by up to the table's own 14–30 px scroll, rather than being
  strictly pinned. It stays reachable, and the spec's no-shift requirement is scoped to 390 px. Strict pinning there
  could be considered if it is ever wanted.
- The PR body must state that the red run is in `red-run-before-implementation.txt` because the hook refused the red
  commit (C12).
