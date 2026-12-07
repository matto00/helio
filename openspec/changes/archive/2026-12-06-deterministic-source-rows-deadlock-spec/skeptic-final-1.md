## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 3d0b6d505c7f7416b2544814e22cc5e365677f3a. Review base resolved live with resolve-review-base.sh (main/origin):
13fb5ffac55ee2688d8b3ebbd8657f3cc5302072. The product-code diff is empty. The only code change is
`backend/src/test/scala/com/helio/domain/connectors/SourceRowsDeadlockSpec.scala`; everything else is the change dir.

### What I verified (with evidence)

- **Root cause (probe).** I read `WeightedReadPool` (DefaultReadPools.scala:24-93) and `RowsHold`/`RowsAccount` (SourceRowsPool.scala).
  The old spec released each reader's holdings as soon as that reader returned, and it ordered readers only by a latch
  placed before the first grow. If one reader runs ahead (a 2-vCPU runner), it reaches 60 of 100 and releases before
  the others contend. No reader ever parks, so all four return `true`, and that happens at any elapsed time (ms=2,
  ms=15, ms=303 in probe.txt). That matches probe.txt, and it does not implicate the pool code. The red run was
  committed as f3243d282, before the rewrite e862df538.
- **AC1 (deterministic), traced against the code:**
  - Red case: the 4 x 20 prefix (80) fits, and nothing is released before every reader returns. After the barrier only
    two more 10-unit grants fit, so every reader must end on a queued `acquire`. Fairness is 0 and nothing is released,
    so a queued waiter can never be granted: the stall predicate (every handle pending, `waiting == n`, no future done)
    is a final state, not a transient one. `inUse == Cap` holds in every interleaving.
  - Shipped cases: the prefixes are 40 or 80, and the remaining need passes what is free (2 x 60 > 100; 4 readers with
    only 20 free). `count(!_) >= 1` is therefore arithmetically forced, and `tryGrow` never blocks.
  - The only use of time left is a ceiling: barrier await, poll deadline, `Future.get`, each 10 s. Nothing asserts
    elapsed time.
- **AC1, adversarial check of my own.** In a throwaway detached worktree (`.concertino/scratch/HEL-2004/skeptic-mut`,
  removed afterwards, `git worktree list` shows 0 entries for it), I made reader i sleep `i*250 ms` both before its
  prefix AND after the barrier. This is the CI condition, one reader running ahead, applied in both phases. Result:
  `Tests: succeeded 3, failed 0` (4.2 s run).
- **AC2 (fails on round-1, passes on shipped).** My own mutation, distinct from the executor's (a) and the evaluator's
  (c): the most faithful round-1 design, a `RowsHold` whose `grow` is a waiting `pool.acquire(need, 800.millis)`. The
  800 ms is the original round-1 bound, so readers terminate by timing out instead of hanging. Result: both shipped
  cases FAIL with `10 was not equal to 0 (SourceRowsDeadlockSpec.scala:111)` (the post-claim acquire count), and the
  red case passes. Together with the recorded (a) (unbounded wait: TimeoutException at the ceiling) and (b) (red case
  through `tryGrow`: stall gate false), both decisive assertions are shown failable. mutations.txt is consistent with
  what I observed.
- **AC3 (repeat).** Fresh at HEAD: 5 sequential runs of `nice -n 19 sbt -J-Xmx3g testOnly ...SourceRowsDeadlockSpec`,
  5/5 `succeeded 3, failed 0`. 6 runs under CPU contention (two `taskset -c 0,1 nice -n 19` busy loops, PIDs 4107417
  and 4107418 killed by exact PID, sbt pinned to the same CPUs): 6/6 pass, 1.6-2.5 s each (against about 0.7 s
  without contention). repeat-runs.txt (50/50) and contention-runs.txt (50/50) are summaries, not raw logs. My fresh
  runs plus the evaluator's (10 + 10) corroborate them independently.
- **Siblings:** I did not re-run them. The diff cannot reach them (the spec's helpers are private inner classes), and
  the evaluator pasted a package-wide run of `connectors.*` (1021 succeeded, 0 failed).
- **CI-ceiling question:**
  - The work under each ceiling is microseconds: 4 threads, a few dozen synchronized calls. Tripping a 10 s ceiling
    would need a 10 s stall of the forked test JVM. That would be an environmental failure, the same exposure as every
    other `Await` in the suite, not this spec's logic.
  - A tripped barrier fails loudly (BrokenBarrierException, then futures done, then the stall gate is false). It never
    flips a result. No ceiling can turn a correct run into a wrong assertion; it can only turn an absurdly stalled JVM
    into a failure.
  - The old spec's failure mode, a decision made by interleaving, is gone.
- Iron Laws: the probe-confirmed root cause is recorded; the red run was committed first; the guard was shown red by
  mutation. No mtime-ordering evidence is relied on: the commit order is from `git log`.

### Verdict: CONFIRM

### Non-blocking notes
- `Ceiling` of 10 s could be raised to 30 s (the old spec's `Future.get` bound) for extra headroom on loaded CI
  runners. It costs nothing on a pass. It would only lengthen mutation (b)'s failing run.
- repeat-runs.txt and contention-runs.txt carry grep summaries rather than raw per-run output. That is acceptable here
  because it was reproduced independently, but a raw tail would make them self-authenticating.
