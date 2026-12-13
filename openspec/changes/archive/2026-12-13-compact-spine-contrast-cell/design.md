## Context

See proposal.md (Why). The guard's narrow half lives in `e2e/support/state-surface-contrast-guard-narrow.ts`:
`NARROW_WIDTHS` (1100: /home, /connectors; 768 and 390: pipeline-detail, /dashboards, /home, /connectors), selected
by value per part file (`narrowWidths(...)`, HEL-1806), with each cell loading through `gotoAndAwaitAppBoot`
(HEL-2111), probing chrome, the sidebar rail (> 768) and `main`, asserting full sampling and the partition.

The compact spine rows are keyed to the steps column, not the viewport: `@container spine-column (max-width: 226px)`
in `PipelineSpine.rowMenu.css`. The container is `.spine-body__spine` (`container: spine-column / inline-size`,
`PipelineSpineLayout.css`), which is border-box with `padding: var(--space-4)` (16 px each side) and a 1 px right
border, so the query sees its CONTENT-box inline size (about the grid track minus 33 px), not its
`getBoundingClientRect().width`. The track itself has two definitions:

- default: `var(--pipeline-spine-size, clamp(180px, max(34cqi, min(240px, 100cqi - 320px)), 340px))`;
- three-column layout (`.spine-body[data-live-layout="column"]`, on when `.spine-body` is >= 960 px wide,
  `THREE_COLUMN_MIN_WIDTH` in `useThreeColumnLayout.ts`): `clamp(220px, 28cqi, 340px)`.

`--pipeline-spine-size` is set only after a user resizes the steps list, so a fresh guard user gets the clamps. Below
769 px the phone shell renders the mobile pipeline (no `spine-column`). Because the track definition switches at the
three-column threshold, the set of compact viewport widths need not be one contiguous interval; it must be measured
across the whole desktop range, not derived by hand.

In compact mode `.spine-row__select` becomes `display: grid` (`PipelineSpine.rowMenu.css`, inside the compact block);
outside it, it is `display: flex` (`PipelineSpine.layout.css`). That is a direct signal that the compact rule applied.

HEL-2099's fix (db6bf22f6, `PipelineSpine.rowMenu.css`, inside the compact container block):
`.spine-row:not(.spine-row--selected):hover .spine-row__menu .popover__trigger:hover { background: var(--app-surface-soft) }`
under `@media (hover: hover)`. Reverting it leaves the trigger's own raised hover over a raised backing (1.00:1). An
unselected row's menu is `opacity: 0` until its row is hovered; Playwright's `isVisible()` (the stamp's filter) counts
opacity 0 as visible, so the trigger is expected to be stamped, but the red run decides.

## Goals / Non-Goals

**Goals:** one pipeline-detail cell per theme at a measured compact width; loud failure if the layout or the target
trigger is not actually measured; red/green evidence; small runtime.

**Non-Goals:** HEL-2112 (the hel1582 backdrop read); any application CSS change OTHER than D6 (fixing a
pre-existing invisible state the new cell surfaces); adding /home, /connectors or other routes at the new width; regenerating `e2e/shard-weights.tsv` (its header forbids hand edits).

## Decisions

**D1. Measure the whole desktop range, then pick the width.** For a fresh guard user, step the viewport width from
769 px to 1440 px (20 px steps, then 2-4 px steps around every transition found) at the cell's height. At each step
record: whether `.pipeline-detail-page--mobile` renders; `.spine-body`'s `data-live-layout` value; the
`.spine-body__spine` content-box inline size (`clientWidth` minus computed `padding-left` and `padding-right`);
and the compact signal, `getComputedStyle(firstSpineRowSelect).display === "grid"`. Record every compact interval
(there may be more than one, split by the three-column switch) in
`openspec/changes/compact-spine-contrast-cell/measurements.md`, with the content-box width at each interval edge
(it should cross 226 px exactly where the signal flips; a mismatch is a finding to report). Pick the width inside the
widest compact interval, at least ~40 px from BOTH of its edges AND at least ~40 px from the three-column switch
(whichever edges apply); round number preferred. If no interval allows that margin, take the widest interval's
midpoint and say so. Height 900, like 1100. Rejected: trusting "about 1000 px", or deriving it from the clamps.

**D2. A new `NARROW_WIDTHS` entry, routes `["pipeline-detail"]` only.** The 1100 cell exists for /home and
/connectors layout changes; the compact spine is a pipeline-detail-only layout. If the measured interval happens to
include 1100 with the D1 margins, adding `pipeline-detail` to the 1100 entry is acceptable instead (no new width,
D4 then does not apply, and the 1100-768 part's cost growth is reported); state which was chosen. The rail
(`.context-list`) view is probed as for any non-phone width.

**D3. Compact-layout and target assertions in the cell.** For the compact pipeline-detail cell only (keyed on a
`compactSpine: true` flag on the `NarrowWidth` entry, not on the width literal): (a) after readiness, assert the compact
signal (`.spine-row__select` computed `display` is `grid`) on a spine row, with the failure message naming the
`.spine-body__spine` content-box inline size and `data-live-layout`; (b) after probing, assert the menu trigger of an
unselected spine row was stamped and is in a covered view, mirroring the existing "Refresh sample" M1 assertion. If
the seeded pipeline has no unselected spine row, or the trigger is not stamped, the cell must be made to reach it
(e.g. seed a second step, or a dedicated view scoped to that row). The red run is the arbiter: a cell that does not go
red with the hunk reverted does not meet the ticket.

**D4. Its own part file.** `e2e/state-surface-contrast-guard-narrow-<width>.spec.ts` calling
`registerNarrowCells(narrowWidths(<width>))`, same configure/timeout as the 1100-768 part. Keeps the heaviest part
(1100-768, 161 s weight) from growing, and lets CI place it on any leg. Cost: the new file is weighted at the median
of `e2e/shard-weights.tsv` until the next regeneration; the executor reports the median, the measured local runtime of
the two cells, and the resulting leg-balance effect. Rejected: adding the width to the 390 part (breaks per-width
naming).

**D5. Red/green protocol.** Red: in the lane worktree, revert only the HEL-2099 spine hunk (an Edit, never
committed), run the new part file in both themes, save output as `.txt` evidence, restore with
`git checkout -- frontend/src/features/pipelines/ui/spine/PipelineSpine.rowMenu.css`. Layout mutation: force the
cell's viewport to a measured NON-compact desktop width (uncommitted) and run once to show D3(a) fails naming the
content-box width. Green: unmutated branch, both themes. Then re-run the existing narrow parts (1100-768, 390) once to
show no regression from the shared-file edit.

**D6. Fix, in this PR, any pre-existing invisible state the new cell surfaces (amended after cycle 1).** Cycle 1
found that the unmutated 1000 px cell fails, in both themes, on the pipeline-detail "Output" disclosure toggle
(`.live-output__toggle`, `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.css`): it has no hover rule at
all (`background: none`, no `:hover`), and it renders only while `.spine-body` is `data-live-layout="disclosure"`
(desktop widths below about 1250 px), which no guard cell measured before. The ticket requires the cell green on main,
and the lane's Fix-in-PR rule (scan findings are fixed in the PR that surfaces them) plus HEL-2099's precedent (that
guard PR fixed the four hovers its corrected check exposed) decide it: give the toggle a hover a mouse user can see,
following DESIGN.md's state rungs for its real backdrop (the layer it sits on, both themes; light/dark parity), with
any padding/negative-margin needed so the hover fill does not shift layout or crop the label, under
`@media (hover: hover)` like the other feature hovers (HEL-1735), and a DESIGN.md note if the file documents per-control
hover rungs. Narrowing the cell (another width, an exclusion) to avoid the finding is rejected: it hides a real defect.
The red run (D5) is taken AFTER the toggle fix so the only red failure is the HEL-2099 target; a separate red run with
only the toggle hover removed (uncommitted) shows the cell also catches the toggle. Red-first for the toggle fix itself is the unmutated cell's failing run,
committed before any CSS change (tasks 2.2-2.5 fix the order). Record in measurements.md the backdrop
the guard reports for the toggle and the rung chosen, in both themes, so the DESIGN.md lookup can be audited. Keep the
toggle's focus ring and vertical rhythm unchanged. If the cell surfaces any further pre-existing failure in this
cell's own surfaces, the same rule applies and each one is listed in the report; a failure in a surface another
ticket owns (e.g. HEL-2112's, or the deferred glass bottom-nav hover) is escalated (C6), not folded in.

## Risks / Trade-offs

- [The pane-size store sets `--pipeline-spine-size` and moves the column out of compact] → fresh user per cell; D3(a)
  fails loudly if it ever happens.
- [Interval edges drift with future rail/padding/three-column changes] → margins in D1 and the D3(a) assertion.
- [Median weight overstates a small file] → reported; corrected at the next regeneration.
- [Shared support file grows] → stays well under the ~400-line limit (216 lines today); if it would pass it, split.
