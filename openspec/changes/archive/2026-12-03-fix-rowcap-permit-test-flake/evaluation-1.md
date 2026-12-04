## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 9c729e10d032e14ed80fb1373862f60d6c127477. The base was resolved live as db252ac8c56e4d7fc8f6fb8760d78e20feeb4b36.
Commits: a6913216a (probe and red evidence only, committed before the fix, as C12 requires) and 9c729e10d (the fix).

### Phase 1: Spec Review — PASS
- AC1, root cause confirmed by a probe: PASS. probe-tagged-events.txt tags every gate event with its read id and owning test. The extra RELEASED belongs to read 10, the R6 busy test's directly held permit, and it lands after M11's `log.clear()`. Each read has exactly one ACQUIRED and one RELEASED, so this is a test race and not a double acquire.
  - I checked the quoted CI facts against the attempt-1 logs in scratch (f1.log line 14022-14023, f2.log line 8238-8239). Both show `2 was not equal to 1 (RowCapRunSpec.scala:162)`, and in both the R6 busy test ran immediately before.
- AC2, the test no longer depends on another test's async event order: PASS. Both halves of D2 are present:
  - `recordingGate` now logs RELEASED inside `f.transform`, in the future chain and not as a sibling `onComplete`.
  - The R6 test awaits its own `withPermit` future (`holder`) before it returns.
- AC3, repeated passes under `HEL924_TEST_GROUP_CONCURRENCY=2`: PASS. The executor reports 80 runs with 0 failures. My own fresh runs are listed under Phase 2.
- No AC was reinterpreted. No scope creep: the only code change is in RowCapRunSpec.scala, and production code is untouched. All tasks are ticked and match the work.
- Standing constraints:
  - C1: PASS. The executor's hook sits on the RELEASED-logging step in both shapes (scratch probe.patch: onComplete; green-and-mutations.txt: transform). Each D2 half has its own mutation red (A: line 179, B: line 180).
  - C2: PASS. The await is bounded at `Await.result(holder, 10.seconds)` inside a `Try`. `body.get` is rethrown before `released.get`, and `held` is completed unconditionally between them, so a timeout cannot mask a body failure.

### Phase 2: Code Review — PASS
Fresh gate runs (my own, nice -n 19, -J-Xmx3g, HEL924_TEST_GROUP_CONCURRENCY=2, HELIO_TEST_JVM_XMX=3g):
- The committed spec, 6 consecutive full-file `testOnly com.helio.services.pipelines.RowCapRunSpec` runs: 6 of 6 `Tests: succeeded 15, failed 0`, sbt exit 0.
- My own forced-delay hook (a 100 ms Thread.sleep on the RELEASED-logging step, armed by the R6 test), applied temporarily and then reverted:
  - Unfixed base spec (onComplete), delay 0: green, which matches the executor's "natural window is about 1 ms".
  - Unfixed base spec, delay 100: RED with the CI symptom, `2 was not equal to 1 (RowCapRunSpec.scala:163)`. That is base line 162 shifted by +1 for the hook.
  - Fixed spec (transform), delay 100: GREEN, 2 of 2 runs, 15/15.
  - Fixed spec with R6's await removed (mutation B), delay 100: RED, `2 was not equal to 1 (RowCapRunSpec.scala:177)`. So the R6 await is load-bearing and the hook really fires in the forked JVM.
- `node scripts/check-scala-quality.mjs`: clean. RowCapRunSpec.scala is 215 lines, under budget.
- There is no scalafmt sbt key in this build (`Test/scalafmtCheck` is "Not a valid key"), so no formatter gate exists to run.
- Full `sbt testFull` was NOT run. The diff touches only this one spec file and no shared harness. Under C5 (sharded runs under 600 s), the touched spec was run in full instead.

Code checks:
- M11 test: I extracted the block from base and HEAD and diffed it; it is byte-identical, title and assertions included.
- No probe or delay code remains: grep for `PROBE|Thread.sleep|EvalProbe|releasedDelay|MUTATION|println` in the committed spec found no match.
- The new imports (`Await`, `Try`) are both used. Comments explain why. No dead code, no over-engineering.
- Ordering is correct. `LargeReadGate.withPermit` releases in its own `transform` outside the recording thunk. So once `holder` completes, both the recorded RELEASED and the gate's `release()` have run, and the permit is free before the next test.

Noted, not a defect in the deliverable: the executor admitted one constraint lapse, a compound python in-place edit that was reverted. The committed diff carries no trace of it.

### Phase 3: UI Review — N/A
This is a test-only backend change, and no Phase 3 trigger paths changed.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- final-iterations.txt already says this, and I agree: there is no permanent deterministic guard once the probe hook is removed, and the CI shard (with real dispatcher contention) is the first real measurement. Under C11, a RowCapRunSpec failure on this PR's CI is a finding.
- The `if (limit > systemDefault) f.transform {...} else f` branch could read slightly more clearly with braces, but this is a style preference only.

Evaluator scratch logs (C13): /home/matt/Development/helio/.concertino/scratch/HEL-1971/eval-green-x6.log, eval-green-delay100.log, eval-red-base-d0.log, eval-red-base-d100.log, eval-mutB-delay100.log. After these runs I confirmed the worktree is clean (`git status --short` was empty, and RowCapRunSpec.scala is identical to HEAD).
