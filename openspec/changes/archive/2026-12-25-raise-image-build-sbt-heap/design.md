## Context

`RUN docker-sbt-update.sh assembly` execs `sbt --server -batch assembly`. No heap is set anywhere, so the sbt runner adds `-Xms1024m -Xmx1024m -Xss4M`. Measured on 2026-12-25 on main ca0b53247: `assembly` in the builder image, network off, 2 CPUs, 12 GB container, one run each (`evidence/summary.txt`, `evidence/gc-summary.txt`):

| `-Xmx` | result | wall | total GC pause | full GCs | peak heap after a pause |
| --- | --- | --- | --- | --- | --- |
| default (1 GB) | OutOfMemoryError | 181 s | 119.9 s | 188 | 1,023 MB |
| 1536m | passes | 99 s | 5.2 s | 1 | 1,535 MB (full) |
| 2g | passes | 85 s | 3.4 s | 0 | 1,428 MB |
| 3g | passes | 85 s | 3.5 s | 0 | 1,366 MB |
| 4g | passes | 91 s | 3.7 s | 0 | 1,889 MB |
| 8g | passes | 92 s | 3.3 s | 0 | 1,844 MB |

`SBT_OPTS=-Xmx<n>` took effect each time: the JVM's own `Heap Max Capacity` line showed the requested value.

## Decisions

1. **4 GB, in `sbt_opts_for`.** The compile needs about 1.4 to 1.9 GB, so 4 GB leaves about twice that, and is a quarter of the runner's 16 GB. One place covers `update` and `assembly`, and needs no build argument, so `cd-backend.yml`'s plain `docker build` gets it. The heap goes BEFORE `$base_opts`, so a caller's own `-Xmx` in `SBT_OPTS` still wins (last flag wins).
2. **Keep `-Xss4M` explicitly.** The sbt runner drops all its memory defaults, the 4 MB thread stack included, once it sees an `-Xmx`. Keeping it means deep compiler recursion has the same room as today. `-Xms` stays 1024m for the same reason. Its 128 MB code cache is not kept: the JDK's own default is larger.
3. **Print the effect.** `-Xlog:gc+init:stdout` makes the JVM print `Heap Max Capacity: 4G` at start. It costs nothing, unlike sbt's `eval`, which compiles.
4. **CI check on the build log.** `scripts/check-image-build-heap.sh <log>` exits non-zero when (a) either sbt step shows no `Heap Max Capacity:` line, or any such line is not `4G` (see "Changed in execution" below), or (b) sbt printed its own warning `were spent in GC`, which appears when GC takes more than half of a 10 s window. On main, that warning appeared two merges before the failure; at 2 GB and above it never appeared. The message names the file and value to raise. It fails instead of warning, because nobody reads annotations on a green run. The docker-image job saves the build output with `tee` and runs the check as its own step after the build. That build step needs `set -o pipefail`: GitHub's default shell is `bash -e` without it, and without it `tee` would hide a failed build. CD does not run the check, so a tight heap cannot block a release that builds.
   The expected value is read from one place: the script greps the heap from `docker-sbt-update.sh`, so raising it is a one-line change.
5. **Selftest.** The new cases go into `docker-sbt-update.selftest.sh`: heap present in both modes, before the caller's flags; the check's pass and each of its failures; the ci.yml wiring (tee with pipefail, check step). Fixtures for the GC warning are the real line from job 160413760433.
6. **Time budget (HEL-2142 D4).** The assembly figure "measured 108-143 s" was already stale: 168 s and 195 s on the last two main runs. The comment gets these numbers and the reason. The 180 s allowance and the job's timeouts stay.

**Changed in execution (Decision 4a).** The first plan counted lines: at least two `Heap Max Capacity:` lines, one per sbt step. The first full image build showed that `update` alone starts two JVMs on a cold boot and prints two lines, so the count would have passed an `assembly` step that showed no heap at all. `docker-sbt-update.sh` now echoes `docker-sbt-update: starting assembly` before `sbt assembly`, and the check requires a heap line on each side of it, and fails when the marker is missing.

`ci.yml` is over 400 lines already. The wiring adds a few lines to an existing job, which cannot be split out of the workflow.

## Risks

- A 4 GB maximum needs that much free memory only if the compile uses it; it peaks near 2.7 GB on an 8 GB heap.
- The compile's peak grows with the source count. The CI check reports it before it fails.
