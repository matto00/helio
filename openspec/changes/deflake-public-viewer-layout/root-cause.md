# HEL-1908 root cause (tasks 1.1-1.3)

Evidence: `ci-trace-evidence.txt` (CI run 46537446969 trace), `probe-log-unthrottled.txt`, `probe-log-throttled6.txt`
(local probe: per-animation-frame samples of the processed width, every cell's rect and the running grid-item
CSSTransitions, started before first mount; CPU throttle 6 for the second), `red-straddle-mutation.txt`.

Cause: a read-timing race in the spec, not a layout defect and not a rounding miss.

1. On first mount the grid reports `--panel-grid-processed-width: 1440px` (wrapper is already 1408px: the
   `useProcessedWidth` state is seeded from the width prop, and the probe sees 1440px with a 1408px wrapper), lays out at
   the lg geometry (items 714 wide, md cell at +726) and only about 100-400 ms later (unthrottled ~80 ms, throttled 6x
   ~300 ms) commits 1408px and starts a ~260 ms width/transform transition on all grid items down to md geometry
   (698 wide, +710/+726 with the 16 px page offset). Record only: the 1440 seed is not changed here.
2. The spec's md wait (`>= 1100`) is already satisfied by the transient 1440, and it then reads four cells one
   `boundingBox` call at a time, each a separate round trip (CI trace: ~13 ms apart, 70-130 ms after the commit, inside
   the transition). `out` and `md` can therefore be read at different phases of the transition (width 714 -> 698,
   translate 726 -> 710), giving a gap far from the settled +12 px. The failing CI value (md.x 2.4 px left of out's right
   edge) is such a straddle.
3. Probe: an ATOMIC read of all cells (one frame) shows md.x - (out.x + out.width) stays +12 (12.00-12.01) at every
   frame through the transition (0 of 119/97/102/103 samples negative) because out's width and md's translate
   interpolate together. So atomicity is the load-bearing property, and transition-end is needed for the settled
   value. Settled geometry: gap 12.00 in both themes, both unthrottled and throttled: no product overlap (no escalation).
4. Deterministic red: `red-straddle-mutation.txt` (diff in `red-straddle-mutation.diff.txt`) keeps the cell-by-cell
   reads and forces the straddle (read `out` right after the md commit, wait for the transition to end, read `md`):
   both themes fail `expect(md.x).toBeGreaterThan(out.x + out.width - 2)` (received 726, needed > ~761).
5. The probe never reproduced a failing-shaped read on its own in 2 locally throttled runs (the race is a
   few-ms window), so the red demonstration is the CI trace plus the forced-straddle mutation (design Decision 1 fallback).
