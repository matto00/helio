## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 81089422211e354ac793f48009a24556dcf70da6 (planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/deflake-public-viewer-layout/HEL-1908`.
- **Spec lines**: `e2e/hel1587-public-viewer-layout.spec.ts` line 211 is the shared `test(...)` declaration. Line 259 is the md
  `md.x > out.right - 2` check and line 303 is the lg twin. The boxes are read one after another with separate
  `boundingBox()` calls (lines 253-256 and 300-301), after `expect.poll(processedWidth) >= 1100` (line 243) and `>= 1440`
  (line 299). Nothing waits for transitions. The ticket's premise correction holds.
- **useProcessedWidth.ts comment**: verified verbatim in `frontend/src/features/panels/ui/grid/useProcessedWidth.ts`
  (lines 5-10). It says the inner GridLayout syncs one effect flush later and that a consumer "must still let item
  transitions finish".
- **Transitions apply to the public grid**: `PublicPanelGrid.tsx` renders `className="panel-grid public-dashboard-viewer__grid"`
  and imports `PanelGrid.css`. `PanelGrid.css:19-24` transitions transform/width/height on `.panel-grid > .react-grid-item`
  over `--motion-duration-move`. That token maps to `--motion-duration-standard: 280ms` (`theme/*.css:164,176`).
  `data-panel-id` sits on the transformed item div itself, so `boundingBox` includes the in-flight transform.
- **Support helpers exist as cited**: `e2e/support/settleTransitions.ts` and `gridProcessedWidth.ts` (which settles after
  an exact `toBe(\`${containerWidth}px\`)` width match). Two other existing helpers are relevant and the design does
  not mention them: `e2e/support/cpuThrottle.ts` (`maybeThrottleCpu`, env-gated CDP throttling, which the probe can
  reuse instead of new CDP code) and `panelGridReady.ts`.
- **CI log** (`gh run view --job 142393537963 --log-failed`): `✘ hel1587-public-viewer-layout.spec.ts:211:7 … (light)`
  `Expected: > 729.625 Received: 729.2334594726562` at `:259:18`, `Running 161 tests using 2 workers`. This matches the ticket.
- **CI trace (ground truth the design does not use)**: run 46537446969, artifact `playwright-report-shard-7`. It has not
  expired. I downloaded it to `.concertino/scratch/HEL-1908/skeptic-design-ci-artifacts/` and it contains the failing
  test's `trace.zip`. Parsing `0-trace.trace` frame snapshots shows:
  - at ts 327409 (after the grid became visible) `--panel-grid-processed-width: 1440px`, with items at **lg** geometry:
    `out width 714px translate(0,0)` and `md translate(726px,0)`. This is lg 6/12 of 1440: 6·109 + 5·12 = 714.
  - at ts 327820 `--panel-grid-processed-width: 1408px`, with items at md geometry: `width 698px` and `md translate(710px,0)`.
  - the four `boundingBox` reads start at ts 327887 / 327908 / 327926 / 327948. That is about 70-130 ms after the
    1408 commit, inside the 280 ms move transition.

  So the grid mounts at a transient 1440 width (the lg breakpoint) and then shrinks to 1408 (md). The cells are
  read sequentially while that shrink is still in flight. When `out` is read before the move and `md` after it, the
  gap goes negative: md lands at 710 while out's right edge is still near 714, about -4 px against a resting +12 px.
  The observed value was -2.4 px. This supports the design's hypothesis, with a precise mechanism. It also exposes
  two gaps in the plan (CR 2 and 3).

### Verdict: REFUTE

The direction is right: probe first, wait for settled geometry, and leave the tolerances alone. Three gaps would
let an implementer ship something incomplete or stall, so the plan needs revising first.

### Change Requests

1. **Use the CI trace as probe evidence, and define the no-local-repro path.** Decision 1 / task 1.1 confirm the cause
   only by reproducing a failing-shaped read locally under throttling, and they say nothing about what happens if
   that never reproduces. That outcome is common for timing flakes. Revise design.md Decision 1 and tasks 1.1/1.2:
   (a) extract and commit, as a `.txt` file, the frame-snapshot evidence from the existing failing CI trace (run
   46537446969, artifact `playwright-report-shard-7`, test-results `…owner-writes-nothing-light--dev/trace.zip`).
   That evidence is the processed-width 1440 → 1408 sequence, the item widths and translates, and the box-read
   timestamps relative to the 280 ms transition. Make it the primary root-cause evidence. (b) Treat the local
   throttled probe as corroboration. Reuse `e2e/support/cpuThrottle.ts` instead of new CDP code. (c) State the
   fallback: if the local probe produces no failing-shaped read, the red demonstration for task 2.1 is the trace
   evidence plus a deterministic mutation that forces a mid-transition read. One example is reading boxes
   immediately after a forced width change, without settling. Do not stall, and do not ship unconfirmed.
2. **The md wait accepts the transient lg width, so line 246 is a latent race too.** `expect.poll(processedWidth) >= 1100`
   (spec line 243) is already satisfied by the transient `1440px` the trace shows, before the md commit. The
   following `expect(width).toBeLessThan(1440)` (line 246) can then read 1440 and fail. A "no transitions + two
   identical reads" helper started in that window could also settle on the pre-shrink **lg** geometry. The relational
   checks would pass, but the md block would not be measuring md, and `public-md-1440-*.png` could capture lg.
   Revise Decision 2 and task 2.3: the md block must first wait for the processed width to be in md, `[1100, 1440)`,
   or for the exact expected container width, which is what `waitForGridWidth` does. Only then may it settle and
   read. The lg block keeps `>= 1440` (the transition there only goes up from 1408), followed by the settle.
3. **Make the helper read atomically.** The current spec's sequential `boundingBox()` calls are themselves part of the
   failure mechanism: out and md were read at different moments of one transition. Decision 2 says "two consecutive
   reads of every requested box are identical", which an implementer could satisfy with per-cell sequential reads.
   Specify that each poll reads all requested cells' `getBoundingClientRect()` in a single `page.evaluate`, so all
   boxes come from one frame. The helper returns the last such snapshot only after (a) no `CSSTransition` is running
   on the grid's items and (b) two consecutive atomic snapshots are equal.

### Non-blocking notes

- design.md Context says the failing read was "about one gutter (`GRID_GUTTER_PX`) short of the settled gap". The
  settled gap is +12 px (`GRID_GUTTER_PX = 12`) and the read was -2.4 px, so the read was 14.4 px short. The trace
  explains the difference: a 16 px lg→md shift, read across two moments. Correct the wording when revising.
- Ticket AC 3 (the PR description must state that `:211/:259` are cleared) has no task. Add a one-line delivery task
  or note so the orchestrator puts it in the PR body.
- The probe could also log why the first measured width is 1440 (for example `useContainerWidth({ measureBeforeMount: true })`
  measuring before the viewer's side padding or scrollbar applies). This is optional: it is a product-side transient
  and not a defect at rest, but naming it makes the root-cause note complete. Do not change product code (non-goal).
- Proposal and design otherwise agree: test-only, `skip_specs: true`, tolerances unchanged, escalation if the resting
  geometry violates the checks. There are no placeholders, and scope matches the ticket.
