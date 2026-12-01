## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 51766dcf5ce4eeac6864a18eeb4c09461726fd0f. Base resolved live with `resolve-review-base.sh`: 81089422211e354ac793f48009a24556dcf70da6.
Commits: 53830fa61 (evidence, root cause, forced-straddle red) and then 51766dcf5 (the fix).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/deflake-public-viewer-layout/HEL-1908`. I read the lane constraints and followed them: lane DB, empty API key, 2 workers, no pkill or pgrep, no .env reads, and scratch output in `.concertino/scratch/HEL-1908/`.
- **Scope**: `git diff BASE...HEAD` touches only `e2e/hel1587-public-viewer-layout.spec.ts`, the new `e2e/support/settledCellBoxes.ts` and the change dir. No product code changed. The probe spec (`hel1908-probe.spec.ts`) was not left in the tree.
- **No assertion or tolerance weakened**: I read the spec diff line by line. The five md comparisons (`< 2`, `- 2`) and the two lg comparisons are character-identical. Only the source of the boxes changed, from `cellBox` to `settledCellBoxes`. `expect(width).toBeLessThan(1440)` is kept. The old `>= 1100` poll became `w >= 1100 && w < 1440`, which is stricter, not looser.
- **C1** (`settledCellBoxes.ts`):
  - All rects are read in one `page.evaluate`, and `getAnimations()` is read after the rects in the same evaluate.
  - A read is accepted only when two consecutive snapshots are identical (JSON-equal), all cells are present, and `running === 0` in both snapshots (running CSSTransitions on `.react-grid-item`).
  - The helper is bounded at 10 s and throws naming the last two snapshots.
  - It is used for both the md block and the lg block. The md screenshot is taken after the settled read.
- **C2**: the md-range poll (spec lines 242-247) comes before the width read, the content waits, the settle, the assertions and the screenshot.
- **Root cause**: I checked it against the committed evidence, not the narrative.
  - `ci-trace-evidence.txt` shows that in CI the grid first mounts at processed width 1440 with lg geometry. Each cell is then read by its own `boundingBox` call (about 13 ms apart), shortly after the md re-layout.
  - `probe-log-throttled6.txt` shows grid-item transitions starting (t=2930, 6 running) before the width var commits 1408 (t=3228). Interpolation continues until about t=3476.
  - In every frame of that transition the atomic gap `md.x-(out.x+out.w)` is 12.00-12.01. So a negative gap like CI's can only come from a non-atomic read.
  - The settled gap is 12 in both themes. Cells do not overlap at rest, so no product escalation is needed.
  - The race did not reproduce locally on its own. The red is the forced-straddle mutation on the original cell-by-cell reads (`red-straddle-mutation.txt`): both themes fail `md.x > out.x + out.width - 2` (received 726, needed > 761.47). That file is committed in 53830fa61, before the fix commit. I consider the trace plus the forced red a sufficient probe-confirmed cause, because the trace numbers cannot be reconciled with any atomic read.
- **Mutation, fixed spec still catches bad geometry**: `red-overlap-mutation.txt` serves an overlapping md layout (md x=2), and both themes fail (`md.y - out.y` = 384).
- **Gates (my own fresh runs, after `cd frontend && npm ci`)**:
  - `tsc --noEmit -p e2e/tsconfig.json` exit 0.
  - `eslint --max-warnings=0` on both e2e files exit 0.
  - `prettier --check` exit 0.
- **Determinism (my own runs)**: full spec file, `--workers=2`, lane DB `helio_hel1908`, `ANTHROPIC_API_KEY=` empty, servers on 7340/10247 from `start-servers.sh` with `assert-phase servers` PASS.
  - `HEL1651_CPU_THROTTLE=4` (a throttle level the executor did not use), `--repeat-each=12`: **24 passed (1.1m)**.
  - Unthrottled, `--repeat-each=12`: **24 passed (56.0s)**.
  - Logs: `.concertino/scratch/HEL-1908/skeptic-determinism-throttled4.txt` and `skeptic-determinism-unthrottled.txt`.
  - These add to the committed 40/40 unthrottled and 40/40 at throttle 6.
- **`maybeThrottleCpu` hook**: I read `e2e/support/cpuThrottle.ts` (HEL-1651, pre-existing). It returns immediately when `HEL1651_CPU_THROTTLE` is unset, empty or 1, so a normal and CI run is untouched.
- **UI judgment**: not applicable. No `frontend/**` change, and no view changed.
- Servers stopped with `stop-servers.sh` (`STOPPED ports=7340,10247`).

### Verdict: CONFIRM

### Non-blocking notes
- The md-range poll returns a boolean, so a timeout would not print the observed width. Returning the width and asserting the range, or adding a poll `message`, would make a future CI failure self-describing.
- No run shows the forced-straddle scenario passing through `settledCellBoxes`. The probe's constant atomic gap covers the argument, so this would only strengthen the evidence.
- The red overlap mutation fails on the y assertion, because the viewer pushes the colliding cell down. It does not fail on the x check. It still proves that wrong geometry fails the fixed spec.
- Task 2.7 (the PR body clears `:211`/`:259` from the flake list) is still open and belongs to the orchestrator at Delivery.
