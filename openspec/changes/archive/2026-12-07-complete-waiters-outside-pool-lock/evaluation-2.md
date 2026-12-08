## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed:** HEAD `09b27bfe58726ac28432a1ce25a838c60fac1b4d`. The only commit since cycle 1 is 09b27bfe5. Its only code change is in the test file `WeightedReadPoolLockScopeSpec.scala`, which grew from 109 to 152 lines. The production file `DefaultReadPools.scala` is unchanged since a1314e9a7, which cycle 1 reviewed.

**Evidence:** the raw logs are in `/home/matt/Development/helio/.concertino/runs/HEL-2001/evidence/eval2-*.txt`.

### Phase 1: Spec Review — PASS
Issues: none. Both acceptance criteria stay met, because the production code is unchanged from cycle 1. The corrected `evidence/green-mutations-repeats.txt` now says plainly that the cycle-1 GroupAllotment claim was wrong and why (the wrong package name), and it records counts that use the engine-package name. The executor's earlier `files-modified.md` was updated. The hand-back test the executor did not add was a non-blocking suggestion, and the reason it gives (adding it needs a production test hook) is sound.

### Phase 2: Code Review — PASS
Gates I ran myself:
- **Full one-shot run:** 11 suites at HEAD in WORKTREE_PATH. Result: "Suites: completed 11, aborted 0 / Tests: succeeded 90, failed 0, canceled 1". The canceled test is the env-gated workload test.
  - Per suite: LockScope 8, Pool 21, DefaultReadPools 19, GroupAllotment 11 (`com.helio.domain.engine`), SqlDirectClaimRoutes 8, Rest 6, Sql 6, SqlDirectClaimResiduals 6, Deadlock 3, Workload 2, SqlDirectClaimBound 1.
  - This matches the executor's claimed 90/1.
- **Mutation B,** in a detached scratch worktree at 09b27bfe5. I changed `release` to `lock.synchronized(complete(releaseLocked(w)))`. 3 of 8 tests went red: the direct-release guard (line 78), the fairness-on timed-drop guard (line 112) and the fairness-on cancel guard (line 126), all "true was not equal to false". The other 5 stayed green. This matches the executor's claim, and the timed and cancel paths now have real lock-scope guards.
- **Mutation A,** same scratch worktree. I changed the zero-wait branch to `complete(releaseLocked(0L))` inside the lock. Only the probe went red (line 66); the other 7 stayed green. The probe stays red after the switch to the latch-based observation.
- **Contention re-run** (HEL-1850 method: two `taskset -c 0,1 nice -n 19` busy loops, with sbt pinned by `taskset -c 0,1`). The cycle-1 run failed this check.
  - 12 runs of the 62-test set: 12 of 12 "succeeded 62, failed 0".
  - Then 40 more runs of the lock-scope spec alone: 40 of 40 "succeeded 8, failed 0".
  - Zero FAILED lines in total, so the cycle-1 flake on the timed-refusal check does not reproduce.
  - Load PIDs 3619839 and 3619840 were stopped by exact PID and confirmed gone. The executor's load PIDs (3479332 and 3479333) and my cycle-1 load PIDs were also confirmed gone.
- **Hook checks:** `check:scala-quality` and `check:openspec` are clean. The test file is 152 lines, under the 250 soft budget.
- **Race-free fix review:** every check of `Probe` now awaits a `CountDownLatch`, and the callback counts it down only after it has stored `held`. That gives a happens-before edge, so `heldLock` is read safely after `await` returns true.
  - The new `agedBlockerFixture` pins its weights (10/6/8/2).
  - It also checks `waiting`/`inUse` before and after the drop, and that W is granted, so it cannot pass without testing anything.
  - Its comment explains why the fixture is shaped this way, which CONTRIBUTING allows in tests.
- The scratch worktree `eval-c2` was removed.

Cycle-1 change requests:
1. The flaky check at `WeightedReadPoolLockScopeSpec.scala:72`: RESOLVED. The latch fix is in, and the evidence is 52 contended runs with 0 failures.
2. The evidence file that overstated what ran: RESOLVED. It is corrected with the right package name, and the counts it states (62 per run; 90/1 one-shot) match my own runs.

### Phase 3: UI Review — N/A
No UI-trigger paths changed.

### Overall: PASS

### Non-blocking Suggestions
- The race hand-back in `complete` is still not pinned by any test. Cycle 1's mutation C showed that removing it leaves every spec green. The gap predates this PR, and closing it needs a test-only hook between `releaseLocked` and `complete`. Raise it with the orchestrator for triage as a possible follow-up; do not file it here.
- Process: the executor disclosed piping one 3.2 run through `tail`. In my own cycle-2 runs I read the full logs unfiltered (saved above). My summaries were tallied with `grep` from those saved files.
