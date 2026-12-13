## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 46ddf154f4ecba1d2628dc8e3ee5536164bf8e95. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)
- Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/compact-spine-contrast-cell/HEL-2110`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/state-surface-contrast-guard/spec.md, and the live spec
  `openspec/specs/state-surface-contrast-guard/spec.md`.
- The HEL-2099 hunk is as the design describes: `git show db6bf22f6 -- frontend/src/features/pipelines/ui/spine/PipelineSpine.rowMenu.css`
  adds `.spine-row:not(.spine-row--selected):hover .spine-row__menu .popover__trigger:hover { background: var(--app-surface-soft) }`
  under `@media (hover: hover)`, inside `@container spine-column (max-width: 226px)` (rowMenu.css:122). In that block the
  hovered row's menu backing is `--app-surface-raised` (the `.spine-row:hover .spine-row__menu` rule), so reverting the
  hunk gives a raised hover on a raised backing, which is 1.00. The red premise holds.
- An unselected row's menu is `opacity: 0` until its row is hovered (rowMenu.css:1-5). The guard's visibility filter is
  Playwright `isVisible()` (partition.ts:101), which counts opacity 0 as visible, so the trigger is likely stamped. D3
  also makes the red run the arbiter here. Acceptable.
- Support file `e2e/support/state-surface-contrast-guard-narrow.ts` is 216 lines. It already has `NARROW_WIDTHS`,
  `narrowWidths()`, `gotoAndAwaitAppBoot`, and the M1 "Refresh sample" coverage assertion that D3(b) mirrors. The
  design's description of the existing machinery is accurate.
- Layout: `PipelineSpineLayout.css:35-38` sets the spine track to
  `var(--pipeline-spine-size, clamp(180px, max(34cqi, min(240px, 100cqi - 320px)), 340px))`. `.spine-body__spine`
  (:79-87) has `padding: var(--space-4)` (16px, theme.root.css:50) and `border-right: 1px`, and it is the
  `spine-column / inline-size` container. Global `* { box-sizing: border-box }` is set in theme.base.css:1-3.
- `.spine-body[data-live-layout="column"]` (PipelineSpineLayout.css:131-134) uses a different track,
  `clamp(220px, 28cqi, 340px)`. It switches on when the `.spine-body` width is >= `THREE_COLUMN_MIN_WIDTH` = 960
  (useThreeColumnLayout.ts:5,17). The design does not mention it.

### Verdict: REFUTE

### Change Requests
1. **D1 and D3(a) measure the wrong width (spec divergence from the CSS they guard).** The design says to measure the
   steps column with `getBoundingClientRect().width` and assert it is `<= 226 px`. A size container query measures the
   container's content box. `.spine-body__spine` is border-box with 16px padding on each side and a 1px right border,
   so the width the query sees is about rect.width − 33px. Measured this way, a track of 227 to 259px renders compact
   rows but fails D3(a). That makes W_max in `measurements.md` wrong by roughly 33px of track, which is about 100px of
   viewport on the `34cqi` slope. The "margin on both sides" claim would then be computed against a false edge.
   Revise D1, D3(a), task 1.1 and the spec's "naming the measured steps column width" to one of these signals:
   (a) the container's content-box inline size, meaning `clientWidth` minus computed horizontal padding; or, better,
   (b) a direct signal that the compact rule applied, such as `getComputedStyle(.spine-row__menu).position === "absolute"`
   on a row, reported together with the content-box width. Name the chosen signal explicitly.
2. **D1 assumes one clamp and a contiguous range.** The Context section says the compact range is
   "(phone breakpoint, W_max]" from the single `34cqi` clamp. It does not mention the three-column layout
   (`data-live-layout="column"` when `.spine-body` is >= 960px), which swaps in `clamp(220px, 28cqi, 340px)`. The
   compact/non-compact boundary can therefore move or split near the three-column switch. Require D1 to step from 769
   up to at least the 1440 width, recording `data-live-layout` at each step. Also require the chosen width's margin to
   be checked against the three-column switch, not only against the compact edge.
3. **The proposal and the spec delta contradict each other.** The proposal's Capabilities section says "Modified
   Capabilities: the narrow-layout requirement adds the compact-spine pipeline-detail width." The delta is a pure
   `## ADDED Requirements`. The existing requirement "The guard measures the redesign's narrow layouts" still
   enumerates "1440, 1100, 768 and 390 px" and the routes per width, so after archive the living spec would give two
   different accounts of the width matrix. Pick one fix: (a) add a `## MODIFIED Requirements` block that restates that
   requirement with the new width (or a pointer to the compact-spine requirement), or (b) correct the proposal so it
   lists this as an added requirement and states why the enumerated list is left alone.

### Non-blocking notes
- D2's "if the measured range includes 1100 with margin" alternative is reasonable. If it is taken, D4's new part file
  is no longer needed. tasks 2.1 and 3.3 should then say so, because the 1100-768 part (161 s weight) would grow.
- Task 3.4 names only the POPULATION header. The `NarrowWidth` interface also gains a `compactSpine` flag (D3), so
  the header comment that describes the matrix should mention it as well.
- Scope is clean. No application CSS changes. HEL-2112 is excluded. `gotoAndAwaitAppBoot` is already used by
  `registerNarrowCells`.
