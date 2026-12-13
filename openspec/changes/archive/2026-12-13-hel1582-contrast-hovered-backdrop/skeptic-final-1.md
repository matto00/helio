## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: c4340fe81606e97d46bb311abf8543b662a11506 (includes the origin/main merge). Review base resolved live with
resolve-review-base.sh: c378a43d52f480fa5286d4b813c82df13043cf42. Spawn-cwd guard: READY.

### What I verified (with evidence)
- **Diff, read in full** (`git diff c378a43d5...HEAD -- e2e/`): the spec's inline `readState`/`readBackdrop`/`measureControl`
  are gone. They now live in `e2e/support/hel1582Phone/stateContrast.ts` (178 lines). The shared walker
  `state-surface-contrast-guard/backdrop.ts#readBackdrop` is now called at :105, inside the state loop, after
  `settleTransitions` + `readState` and before the reset (`mouse.move(0,0)`, blur, `clear()`). That is the same placement
  as `probe.ts:94`. No rest-time backdrop read remains anywhere. Unresolved and not-hovered results fail through
  `FAILING_VERDICTS`. `seed.ts:206` `openPipeline` uses `gotoAndAwaitAppBoot`.
- **Merge impact:** `git diff --name-only e254f2350 c4340fe81` touches only folder/source-list CSS and HEL-2107/2078 specs.
  It changes none of this change's files, no PipelineSpine CSS and no shared contrast helpers.
- **AC1 (fix the read the same way):** met. See the diff trace above. Choosing the inline fix over `probeView` is
  justified in design D1: this spec measures pressed, text, the focus ring and named controls, none of which `probeView`
  covers.
- **AC2 (a mutation that restores the rest read turns a hovered-ancestor case red):** met, and I re-proved it
  independently.
  - Fresh green at HEAD (lane DB + ports exported, 2 workers, nice 19): **2 passed (27.0s), exit 0**. The output is in
    scratch `skeptic-green.txt`.
  - My own mutation, in a detached `git worktree add --detach` copy at c4340fe81 (removed afterwards). `readBackdrop` was
    read once at rest before the loop, and the loop used that result. I also restricted the D5 loop to **light only**,
    to close the gap the evaluator noted (only the dark half had been shown red). Result: **1 failed / 1 passed**, with
    `Error: light: step row (hovered-row mutation) hover verdict Expected "fail" Received "pass"` at spec :147. The
    `hovered` assertion at :146 passed. So both themes' halves are now shown red under the rest read, and the cause is
    the backdrop read, not a missed hover. The executor's and evaluator's dark-half mutation runs agree with this.
  - The red-run commit 8f825fb94 comes before the fix commit e254f2350 (git log order).
- **AC3 (fix real low-contrast hovers):** none were found, and I checked that independently. A node comparison of
  ratios-before.json vs ratios-after.json gives 72/72 rows and **0** differing
  surface/text/indicator/verdict/control/state/theme fields. 0 rows are unresolved or not-hovered. This matches the live
  CSS: the step row is transparent on hover (`PipelineSpine.rowMenu.css`), so every control's hovered backdrop is the
  same opaque layer it had at rest. No app CSS changed, so there is nothing to fix.
- **Driver note (boot wait):** implemented. The evaluator and executor sibling runs (26 and 18 passed) cover other
  `openPipeline` callers. I did not re-run those; the change there is a bounded wait.
- **UI judgment (step 4):** skipped. There are no `frontend/**` changes; this is a test-only change.
- **Flakes:** none observed in my runs. The candidate :244, :184 and :217 were not in scope of my runs.

### Verdict: CONFIRM

### Non-blocking notes
- The D5 loop asserts each theme in turn, so a regression in dark hides the light result in a single run. Collecting
  both results and then asserting once would report both. I demonstrated the light half separately above.
- The ADDED spec requirement could be a MODIFIED delta on the existing phone touch-floor/state-contrast requirement
  (the evaluator and the design skeptic noted this too).
