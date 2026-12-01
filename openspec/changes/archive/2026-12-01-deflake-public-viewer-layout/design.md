## Context

See proposal.md - Why. The spec measures cells right after `--panel-grid-processed-width >= 1100` (md) and `>= 1440`
(lg) plus content-visible waits. `useProcessedWidth.ts`'s own header says the processed width commits BEFORE RGL's
inner GridLayout syncs its layout (one effect flush later), "so a consumer must still let item transitions finish and
positions stabilise after seeing this value". `PanelGrid.css` gives every `.panel-grid > .react-grid-item` a
`transform/width/height` transition of `--motion-duration-move` (theme.css; 0.01ms only under reduced/off motion).
The spec never waits for that. The CI failure read md.x 2.4 px left of the output's right edge, 14.4 px short of the settled +12 px gap:
not a rounding miss.

**CI trace evidence (design-gate skeptic, run 46537446969, shard-7 `trace.zip`, saved under
`.concertino/scratch/HEL-1908/skeptic-design-ci-artifacts/`).** The grid first mounts at processed width 1440 (lg:
items 714 px wide, md cell at translate 726), then commits 1408 (md: items 698 px, md cell at translate 710). The four
`boundingBox` reads land ~70-130 ms after that commit, inside the 280 ms move transition, and are taken one cell at a
time, so `out` can be read before the move and `md` after it (gap about -4 px against the settled +12 px). A second race
follows from the same trace: the md wait (`processedWidth >= 1100`, spec line 243) is already satisfied by the transient
1440, so `expect(width).toBeLessThan(1440)` (line 246) and the md screenshot can also catch lg.

## Goals / Non-Goals

**Goals:** a probe-confirmed cause; md and lg geometry assertions that read settled geometry deterministically; the
assertions prove exactly what they prove today (or more).

**Non-Goals:** product changes (escalate instead); touching other flake specs; widening the `- 2` / `< 2` tolerances.

## Decisions

1. **Root cause: the CI trace is the primary evidence; a local probe corroborates.** The executor commits the trace's
   frame-snapshot evidence (processed-width sequence 1440 -> 1408, item widths/translates per snapshot, read timestamps
   relative to the commit) as a `.txt` under the change dir. It then runs a local probe (scratch, not the fix) reusing
   `e2e/support/cpuThrottle.ts` (`HEL1651_CPU_THROTTLE=4..6`), `--repeat-each` at 2 workers, logging per read point:
   each cell's box, computed transform/width, running CSSTransitions on `.react-grid-item`s and the processed width,
   plus the settled boxes of the same run. The probe also records (record only, do not change) why the first processed
   width is 1440. If the local probe never reproduces a failing-shaped read, the red demonstration is the committed
   trace evidence plus the deterministic mutation in Decision 4. If any SETTLED geometry violates the assertions, STOP
   and escalate (product call: fix product layout / adjust assertion / park).
2. **md block waits for an md-range processed width before anything else.** Replace `>= 1100` with a poll that the
   processed width is in [1100, 1440) (the exact container width is not derivable from the viewport here: the viewer
   has its own padding, so `containerWidthForViewport` does not apply), and only then read `width`, settle, assert and
   screenshot. The lg block's `>= 1440` wait is already correct (no transient wider breakpoint).
3. **Settled-geometry helper: atomic snapshots.** A helper in `e2e/support/` (e.g. `settledCellBoxes(page, ids)`)
   reads ALL requested cells' `getBoundingClientRect()` in ONE `page.evaluate` (one frame), and polls until two
   consecutive atomic snapshots are identical AND no `CSSTransition` is running on `.react-grid-item`s; it returns that
   snapshot. Bounded timeout whose error names the last two snapshots. This covers the layout sync arriving after the
   width commit (a single `settleTransitions` could run before the transition starts). Rejected: `settleTransitions`
   alone; `expect.poll` per assertion (passes on a transient frame); reduced-motion emulation as the fix (changes the
   condition under test; allowed as probe evidence only).
4. **Red first (C12) with a deterministic mutation.** Committed red before the fix: the CI trace evidence `.txt`, the
   probe log (`.txt`) if it reproduced, and a deterministic mutation forcing a mid-transition read (e.g. reading boxes
   cell-by-cell immediately after triggering a breakpoint change via `setViewportSize`, or the helper with its
   transition/stability checks removed) that fails the existing assertions. A second mutation proves the fixed
   assertions still fail on genuinely wrong geometry (e.g. a stored md layout with the markdown overlapping the
   output).
5. **Tolerances unchanged.** The `- 2` / `< 2` allowances absorb sub-pixel rounding at rest and stay. Optionally assert
   the settled gap equals the grid gutter within 1 px, only if shown deterministic.
6. **Proof of determinism.** Full spec file, `--workers=2`, `--repeat-each` >= 20 per theme, unthrottled and throttled,
   all green after the fix (split into calls that finish under the 600 s tool timeout).

## Risks / Trade-offs

- [Helper never sees two identical reads under continuous reflow, e.g. image load resizing] -> bounded timeout with a
  message naming the last two reads; image/markdown content waits stay before measurement.
- [Throttling in the probe changes timing beyond CI] -> used for reproduction only; determinism proven also unthrottled.

## Planner Notes

- Self-approved: test-only scope, `skip_specs: true`, helper placement under `e2e/support/`.
- Sibling lanes HEL-1905 (draft preview) and HEL-1904 (helio-mcp) touch none of these files.
