## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `48b895bc1d8dc178b4fa3eefb110e91937ac5a75`. The diff base was resolved live with `resolve-review-base.sh` (main/origin) and is `6cca881e433665e269c8888f3e4681d104ee77ff`. The diff changes three code files: `DefaultReadPools.scala` (+61/-23 including context), `SourceRowsFairnessWorkloadSpec.scala` and the new `WeightedReadPoolLockScopeSpec.scala`. The rest is change artifacts. There is no UI, schema, API or migration change, so step 4 (UI) is N/A.

### What I verified (with evidence)

**Behaviour equivalence (read against the base code).** I read both versions in full.
- Before the fix, the zero-wait branch called `drop()` inside `acquire`'s `lock.synchronized`. `drop()` removed the waiter (a reentrant nested section), then ran `trySuccess(false)`, then `release(0L)` (scan, then `trySuccess(true)` for each handed waiter). All of this ran with the pool lock held.
- After the fix, the same section does the remove and then `releaseLocked(0L)`, which is the identical scan body moved verbatim into its own method. Then, outside the lock, it completes the caller's own `false` first and the handed grants second, in scan order, before `acquire` returns.
- So grants, refusals, scan order, the aged-waiter stop and the moment `used` is charged are all decided in the same single lock section as before. The completion order is unchanged too.
- `release(w)` = `complete(lock.synchronized(releaseLocked(w)))` is the same as the old `release`. The timed/cancel `drop` closure is untouched.

**AC1 (completions after the lock is released).** Met. `DefaultReadPools.scala:57-73` collects `refused`/`handed` inside the section, and `:74-75` completes them after it. Every other completion site is already lock-free: `release`, `complete`, and `drop` (whose `release(0L)` now completes lock-free). `PrincipalSlots` is unchanged, as the design's Non-Goal states.

**AC2 (the workload label).** Met. `SourceRowsFairnessWorkloadSpec.scala:83` prints `evidenceHeader(label, sc, fairnessMs, SourceReadLimits.SourceRowsPoolBytes)`. Those are the same `fairnessMs` and the same `SourceRowsPoolBytes` the pool at `:48` is built with. `fairnessMs` is either `HELIO_ROWS_FAIRNESS_MS` or `SourceReadLimits.SourceRowsFairnessMillis` (10000L, at `SourceReadLimits.scala:114`). No new fairness or pool literal exists, and the doc comment names the constants.

**Full related spec set, re-run by me at HEAD** (lane DB env, `nice -n 19 sbt -J-Xmx3g`).
- The run covered 11 suites: WeightedReadPoolLockScopeSpec, SourceRowsFairnessWorkloadSpec, SourceRowsPoolSpec, SourceRowsDeadlockSpec, engine.SourceRowsGroupAllotmentSpec, DefaultReadPoolsSpec, SourceRowsRestSpec, SourceRowsSqlSpec, and SqlDirectClaimBound/Residuals/RoutesSpec.
- Result: `Suites: completed 11, aborted 0` / `Tests: succeeded 90, failed 0, canceled 1`. The canceled test is the env-gated workload test. All 11 suite headers appear in the output, so the GroupAllotment wrong-package problem from cycle 1 is not repeated.

**Repeat runs (mine).** I ran the 5-suite pool set (LockScope, Pool, Deadlock, GroupAllotment, DefaultReadPools) 10 times in one sbt session. All 10 reported `Tests: succeeded 62, failed 0`, so the tests really executed (no sbt-2 cache skip). I did not repeat the contention runs. The evaluator's 52 contended runs (eval-2) and the executor's 30 sequential plus 25 contended runs are recorded. I treat those as corroborated by my own clean runs and the latch design, not as re-proven.

**Red evidence, reproduced by me with the FINAL spec.**
- Setup: a detached scratch worktree at `a9b0a06af`, which is the pre-fix pool logic plus only the test accessor (I confirmed this with `git diff 6cca881e4 a9b0a06af -- backend/src/main`; the only pool change is the accessor). I overlaid HEAD's 8-test `WeightedReadPoolLockScopeSpec`.
- Result: `Tests: succeeded 7, failed 1`. The probe failed with `true was not equal to false (WeightedReadPoolLockScopeSpec.scala:66)`.
- The failure is at `probe.heldLock`, after the probe's line 62 asserted `w.future.value shouldBe Some(Success(true))` and lines 63-64 asserted `waiting`/`inUse`. So the red comes from lock scope and is not vacuous.
- The committed `red-lock-scope-spec.txt` was produced by an earlier 6-test version of the spec (one test name differs). My run shows the final spec is red on the old code as well.

**Mutations (mine, distinct from the executor's A/B), on HEAD in the scratch worktree, then restored and removed.**
- **Mutation C:** I wrapped `drop`'s fairness re-scan in the lock: `lock.synchronized(release(0L))`.
  - Result: 2 red, at `:112` (fairness-on timed drop, timer thread) and `:126` (fairness-on cancel), both `true was not equal to false`. The other 6 stayed green.
  - This confirms the fairness-on guards genuinely see lock scope on the timer and cancel paths.
- **Mutation D:** I deleted the zero-wait re-scan (`handed = releaseLocked(0L)` replaced by `()`). This is a refactor that silently loses the grant.
  - Result: the probe went red at `:62` (`None was not equal to Some(Success(true))`). Pool, Deadlock and DefaultReadPools stayed green (50/51 overall).
  - So the probe also pins the behaviour of the path it exercises, not only the lock flag.
- The executor's A/B mutations, which the evaluator reproduced independently, cover the remaining production paths. The guards are labelled honestly: fairness-off timed/cancel and own-refusal are behaviour guards, because Mutation B cannot reach them.

**Is the probe real evidence, or only evidence-shaped?**
- `Thread.holdsLock(lock)` is read inside a `parasitic` callback, so it runs on the completing thread. That is the exact mechanism that matters (`RowsHold.claim` at `SourceRowsPool.scala:96` uses `parasitic`).
- A `CountDownLatch` gives happens-before for the cross-thread (timer) cases.
- The probe's fixture uses a clock set back so that X is no longer aged. That is a non-monotonic test device, and the spec comment discloses it.
  - It models a production race: a timed drop of an aged X sits between its remove section and its `release(0L)` while a zero-wait claim scans.
  - Only that clock setback makes the race deterministic. The production-reachable paths are guarded with a monotonic or real clock.
  - I judge this acceptable and honestly labelled.

**Non-Goals (hold-level lock order).** I read `RowsHold` (`SourceRowsPool.scala:80-96, 171-191`).
- `claim` still calls `pool.acquire` under the hold lock (`:87`), and non-group `accountEnded` calls `pool.release` under it (`:176`). So a zero-wait grant of hold B can still run B's `lock.synchronized` callback while hold A's lock is held.
- The design states this rather than hiding it.
- The argument against the reverse order holds:
  - A's own zero-wait waiter is enqueued and removed in one pool-lock section.
  - `claim` refuses a second waiting claim on the same unit (`:83`).
  - So B cannot grant a pending A waiter while A is inside `claim`.
- Fixing this would change the claim/close race handling, which this ticket's "identical behaviour" requirement rules out. I accept the Non-Goal. The pool lock is no longer part of any such chain, which is what this ticket set out to achieve.

**Hygiene.**
- `npm run check:scala-quality`: `clean`, EXIT=0, and none of the touched files is flagged.
- `wc -l`: DefaultReadPools 185, WorkloadSpec 87, LockScopeSpec 152. All are under 400.
- No env file was read. No load was started by me. The scratch worktree `skeptic-red` was removed (`git worktree list` shows 0 matches).

### Verdict: CONFIRM

### Non-blocking notes
- **Hand-back gap.** The race hand-back in `complete` (`if (!trySuccess(true)) release(w.weight)`) is still unpinned by any test (the evaluator's mutation C). One thing is newly true: on the zero-wait path, a handed waiter whose own timer fires between the section's end and `complete` can now lose the race and be refused. Before the fix that window did not exist on this path, because the grant completed under the lock.
  - The outcome is the same race the direct `release` path has always had, at the waiter's own deadline. Its weight is handed back and re-scanned, so nothing leaks.
  - Any implementation of AC1 opens this window, so it is inherent to the ticket and not a defect.
  - Worth a test if a hook is ever added between `releaseLocked` and `complete`.
- **Workload header source.** The header could read `pool.capacity`/`pool.fairnessMillis` from the constructed pool instead of passing the same expressions again, which would make "the values it ran with" true by construction. Today the two are the same expressions, so the header is correct.
- **Line length.** The workload doc comment's line 22 is now 296 characters. The file already had long lines and the quality check is clean.
- **Follow-up suggestion for triage.** Move `pool.acquire`/`pool.release` out of `RowsHold`'s lock (the hold-level half of the HEL-1987 argument, per design Non-Goals). This needs a behaviour-change ruling.
