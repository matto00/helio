## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 9c729e10d032e14ed80fb1373862f60d6c127477. The base was resolved live by resolve-review-base.sh as db252ac8c56e4d7fc8f6fb8760d78e20feeb4b36.
The only code change is in `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala`. No production code changed.

### What I verified (with evidence)

- **CI failure facts (AC1 premise).** I checked the raw logs myself, in scratch (`/home/matt/Development/helio/.concertino/scratch/HEL-1971/`):
  - `f1.log:14022-14023` (main 149e3d138, `backend (1)`) and `f2.log:8238-8239` (PR #1355 merge of 7cd25261c, `backend (0)`) both show "R6/M11 order ... *** FAILED ***" with `2 was not equal to 1 (RowCapRunSpec.scala:162)`.
  - In both logs the R6 busy test ran immediately before.
  - Base line 162 is `events.count(_ == "RELEASED") shouldBe 1`, so the extra event is a RELEASED. The ACQUIRED count on line 161 passed.
- **Root-cause mechanism, from source.**
  - `LargeReadGate.withPermit` releases the permit in its own `transform` around the thunk.
  - In the base spec, `recordingGate` logs RELEASED in a sibling `f.onComplete`, which is unordered with respect to anything that awaits the gate.
  - In the base spec, the R6 test discards its `withPermit(held.future)` future and completes `held` in `finally`. Its RELEASED callback can therefore land after M11's `log.clear()`. That matches exactly one extra RELEASED and no extra ACQUIRED.
  - The committed probe (`evidence/probe-tagged-events.txt`) tags read 10, the R6 held read, as the late RELEASED. Every read has exactly one ACQUIRED and one RELEASED, so this is a test race and not a double acquire.
  - `PagingRunHarness.log` is a per-suite-instance `val` (`PagingRunHarness.scala:45`), so no other suite can write into it. The coupling is only between tests in this suite.
- **Fix removes the coupling at its source (AC2).** The fix has two parts:
  - RELEASED is now logged in `f.transform` inside the thunk, so it lies within the future that the gate's own release `transform` wraps.
  - R6 awaits `holder` (bounded at 10 s).
  - Once `holder` completes, both the recorded RELEASED and `release()` have run. The other opt-in reads in the spec (R5, R8, M11) go through `run()`, which awaits the gate chain, and each is single-source. No other test holds the permit directly.
- **M11 not weakened.** I extracted the M11 block from base and from HEAD and diffed them: byte-identical, title and every assertion included.
- **C2.** `body` is a `Try`, `held` is completed unconditionally, and `body.get` is rethrown before `released.get`. A wait timeout cannot mask a body failure.
- **Independent red/green, my own temporary probe.**
  - The probe was a 40 ms `Thread.sleep` before `log.add("RELEASED")`, armed only by R6 through an AtomicLong. It was reverted with `git checkout`, and the worktree was verified clean.
  - Fixed shape (`transform`) with the delay: GREEN, 15/15, sbt exit 0 (`scratch/HEL-1971/skeptic-green-d40.log`).
  - Mutation A (sibling `onComplete` restored, R6 await kept) with the same delay: RED, `2 was not equal to 1 (RowCapRunSpec.scala:175)`. Line 175 in the probed file is the RELEASED count line, which is the CI symptom (`scratch/HEL-1971/skeptic-mutA-d40.log`).
  - Together with the evaluator's own runs (base + delay 100 red; mutation B, R6 await removed, red; fixed green), each half of D2 is shown to be load-bearing by two independent hands. That satisfies C1.
- **AC3.** The executor reports 80 full-file runs under `HEL924_TEST_GROUP_CONCURRENCY=2` with 0 failures (`final-iterations.txt`), and the evaluator ran 6/6. Both disclose honestly that the natural window is about 1 ms (42/42 unfixed natural passes), so these loops are corroboration only. The proof is the structural fix plus the forced-delay red/green, which I reproduced.
- **Probe cleanup.** The committed spec has no PROBE, sleep or delay code; that was checked by grep and by reading the full diff.
- No UI change, so the design-judgment step is N/A. No servers were started.

### Verdict: CONFIRM

### Non-blocking notes

- `evidence/probe-tagged-events.txt` mixes up job IDs and attempts. It says job 144611116264 "is the original attempt-1 job, not a rerun job". But the scratch file `job-144611116264.log` is a PASSING run (R6/M11 green at 21:54:39), and the failure is in `f2.log` (21:36:19). The same holds for `job-144138567986.log`: it passes at 17:28, while the failure in `f1.log` is at 09:15. The quoted failure facts (test, message, line 162, preceded by R6, commits) are correct. Only the job-ID-to-attempt mapping is wrong.
- There is no permanent deterministic guard once the probe hook is removed. The race is closed structurally. Per C11, a RowCapRunSpec failure on this PR's CI is a finding.
- No mtime-ordering evidence was relied on.
