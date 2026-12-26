## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `71461d3b143efa81cc75a24cd91c96b5df35de69` against live base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### What I verified (with evidence)
- **AC1, enough heap, measured, effect shown.** The raw measurement logs show the OutOfMemoryError path at the default heap (376 `Pause Full` log lines) and success with no sbt GC warning from 1536m up. The saved full build log has `Heap Max Capacity: 4G` at lines 46 and 62 (`update`) and 171 (`assembly`), 1,052 sources compiled, `[success] elapsed time: 95 s`. The line comes from the JVM itself, so it is the effect, not the setting.
- **AC2, builder stage only.** `Dockerfile` is unchanged against main. I re-inspected `hel2278-before:local` and `hel2278-after:local`: the `.Config` hashes are identical (`33d2bf35...`). The runtime stage copies only the jar.
- **AC3, CI, CD and developer builds.** `cd-backend.yml` runs a plain `docker build` on `ubuntu-latest`; the heap is in the script, so it needs no build argument. The CI runner itself is not proven until this PR's docker-image job runs; the merge must wait for it.
- **AC4, CI fails before it gets tight.** The check exits 1 on sbt's GC warning. Both recent main logs that still passed (1,037 and 1,052 sources) contain that warning.
- **Selftest re-run:** `docker-sbt-update.selftest.sh` PASS, exit 0. It already runs in CI (`ci.yml:206`). The commit log ends in a full jest pass.

**ci.yml wiring under BuildKit.** I looked for a way this goes red on a healthy build, or green on a bad one, and found none:
- The YAML parses to the intended two-line script. Under `bash -e` with `set -o pipefail`, a command that exits 3 into `tee` gives exit 3, so a failed build still fails its own step.
- BuildKit writes to stderr and `2>&1` captures it. The real job logs show plain progress with the prefix `#21 65.08 `. The patterns are not anchored; the real 4 GB build log with that prefix on every line passes the check.
- The two sbt RUNs are sequential steps of one stage (`#19 DONE` comes before `#21` starts in all three job logs), so the marker separates them. BuildKit echoes the RUN command, which does not contain the marker text.
- No `clipped` line occurs in the three job logs. The new lines add little output, so BuildKit's log limit is not near.
- `$RUNNER_TEMP` is outside the build context. The job uses no layer cache, so the heap lines are always printed.

**The design change after the design gate (marker plus per-step check): sound.** `update` really prints two heap lines on a cold boot, so the confirmed "at least two lines" rule would have passed an `assembly` step that showed none. The new rule is stricter, fails when the marker is missing, has selftest cases in both directions, and design.md records it openly.

**Debugging law.** Root cause and probe are recorded (`changed-files.md`), and the saved selftest runs before the fix are red.

UI review: not applicable (no UI change).

### Verdict: CONFIRM

### Non-blocking notes
1. After the docker-image job is green, read its log for the `image build heap OK: both sbt steps show a 4G maximum heap` line and compare the assembly step's time with the 180 s allowance in the `ci.yml` comment (the old heap took 195 s). This is the only proof of AC3 on the runner.
2. `heap_max=4096m` would make the JVM print `4G`, and the check would then say the setting "did not take effect". It fails safe, but the message misleads. A few words at `docker-sbt-update.sh:47` would do.
3. `docs/backend-image.md`: "Their self-tests" under the new heading has lost what "their" refers to.
4. sbt's warning did not fire at 1536m, although that heap filled completely and had one full collection. The guard is a late warning, not a measure of headroom. Main's history (two merges of notice) shows it is adequate here.
