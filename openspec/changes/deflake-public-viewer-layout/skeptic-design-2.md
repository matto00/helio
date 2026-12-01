## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 81089422211e354ac793f48009a24556dcf70da6. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/deflake-public-viewer-layout/HEL-1908`.
- **Spec ground truth** (`e2e/hel1587-public-viewer-layout.spec.ts`, read 200-320):
  - Line 211 is the shared `test(...)`.
  - Line 243 is `expect.poll(processedWidth) >= 1100` and line 246 is `toBeLessThan(1440)`.
  - Lines 253-256 make sequential `cellBox` reads, and line 259 is the md x check.
  - Line 299 is the lg `>= 1440` wait, and lines 300-303 are the lg reads and x check.
  - The design's line citations are correct.
- **Helpers cited exist**:
  - `e2e/support/cpuThrottle.ts` exports `maybeThrottleCpu`, gated on `HEL1651_CPU_THROTTLE`. This matches Decision 1.
  - In `gridProcessedWidth.ts`, `containerWidthForViewport` is viewport - 352, the app-shell math.
- **Viewer padding claim**: `PublicDashboardViewerPage.css:46` says "a 1440px viewport is a ~1408px container". `containerWidthForViewport(1440)` would be 1088, so it does not apply to this viewer. That makes Decision 2's choice of a range poll over an exact width correct.
- **CI artifacts**: present under `.concertino/scratch/HEL-1908/skeptic-design-ci-artifacts/` (`report/`, `trace/`). Task 1.1 has real input.
- **Round-1 change requests, each checked against the revised artifacts**:
  1. **CR1 (trace as primary evidence, no-repro fallback, reuse cpuThrottle): addressed.**
     - Decision 1 makes the trace `.txt` the primary evidence and the local probe corroboration, reusing `cpuThrottle.ts`.
     - It states the fallback: trace plus the deterministic mutation in Decision 4.
     - Tasks 1.1-1.3 cover it.
  2. **CR2 (md wait accepts the transient 1440): addressed.**
     - Decision 2 polls for `[1100, 1440)` before the width read, settle, asserts and screenshot. Standing constraint C2 and task 2.3 cover the same.
     - The lg block's `>= 1440` wait is sound, because the move from 1408 only goes up, and the settle helper absorbs any intermediate value.
  3. **CR3 (atomic reads): addressed.** Decision 3, standing constraint C1 and task 2.2 say:
     - all rects are read in one `page.evaluate`;
     - two consecutive identical snapshots are required;
     - no running `CSSTransition` on `.react-grid-item`s;
     - a bounded timeout names the last two snapshots.
- **Round-1 non-blocking notes**:
  - The gutter wording is fixed ("14.4 px short of the settled +12 px gap").
  - AC 3 now has task 2.7.
  - "Why the first width is 1440" is recorded, record-only.
- **AC coverage**:
  - AC1 (probe-confirmed cause): tasks 1.1-1.3.
  - AC2 (deterministic, no weakened tolerance, repeated runs at 2 workers): tasks 2.2-2.5, plus Decision 5 for tolerances.
  - AC3 (PR states the flake lines are cleared): task 2.7.
  - AC4 (escalate a product defect): Decision 1's STOP-and-escalate and task 1.3.
  - Every AC is covered. No scope drift: the change is test-only, and no contract change applies.
- **Placeholders, contradictions, ambiguity**: no TODO or TBD. Proposal, design and tasks agree.

### Verdict: CONFIRM

### Non-blocking notes

- **Decision 4's mutation example "the helper with its transition/stability checks removed" will probably NOT go red.**
  - Read atomically mid-transition, `out`'s width (714 -> 698) and `md`'s translate (726 -> 710) interpolate over the same duration and easing. The atomic gap stays at about +12 px.
  - The failure needs the reads to straddle the transition: `out` read before the move, `md` after it.
  - The red mutation for task 2.1 should therefore keep the current cell-by-cell `boundingBox` reads and force the straddle. For example, read `out` right after the md-geometry commit, wait for the transition to end, then read `md`.
  - If a chosen mutation does not fail, it is not the red. Pick another; do not tune it until it passes a string check.
- **Read the transitions and the rects in the same `page.evaluate`.**
  - Inside the helper, call `getAnimations()` in the same evaluate as the `getBoundingClientRect()` calls, after them.
  - The rect read forces a style recalc, which starts any pending transition. A `getAnimations()` check taken in a separate evaluate can miss a transition that has not started yet.
- **Make the second mutation's red real.** Task 2.4 (an overlapping stored md layout) must fail on the fixed assertions with a stable failure message. Commit it as `.txt`, as planned.
