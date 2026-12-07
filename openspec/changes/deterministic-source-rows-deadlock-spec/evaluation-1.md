## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: e862df5387d5710633d50a9cec80ad11e70fea21 (commits f3243d282, e862df538). Review base, resolved live:
249b43f643ee1f21b5d590eb1bb4d0af66c0c101. Product-code diff: none. Only
`backend/src/test/scala/com/helio/domain/connectors/SourceRowsDeadlockSpec.scala` plus the change dir.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (deterministic): the over-capacity state is forced by a fixed 2-step prefix, a `CyclicBarrier(n)` with a timeout,
  and release deferred until every reader returns. The stall is checked as published pool state: every handle
  pending, `pool.waiting == n`, no future done. I checked this against `DefaultReadPools.scala`. With fairness off and
  nothing released, a queued waiter is never granted, so the stall gate is a final state. The red case's
  `inUse shouldBe Cap` also holds in every interleaving: after the barrier 20 units are free, exactly two 10-unit grants
  fit, and every further acquire queues. The only `nanoTime` left (lines 81-82) is a ceiling on the poll. No elapsed
  time is asserted (grep recorded in mutations.txt, and I re-checked it).
- AC2 (mutation): recorded in mutations.txt. I re-ran every mutation myself (see Phase 2).
- AC3 (repeats): repeat-runs.txt records 50/50 runs. I ran 10 more sequential runs (10/10 pass) and 10 contended runs
  (10/10 pass).
- Tasks 1.1-2.8 are all checked and match the work. There is no scope creep and no product code changed.
  `skip_specs` is correct (test-only change).
- Lane constraints: test-only, no forbidden specs touched, red run committed first (f3243d282), evidence committed as
  `.txt`.

Questions the orchestrator asked about:

1. **Mutation (a) recorded only the termination signal.** Decision 4 asks for "post-claim acquire count > 0 and/or not
   terminating within the ceiling". The "and/or" means termination alone satisfies it. The executor's unmeasured remark
   that the count "would also be > 0" was the weak point, because that assertion had never been shown red. I closed
   that gap with an extra mutation (M-c below): a non-waiting `acquire(need, Duration.Zero)` grow terminates, so only
   the count can catch it. The count assertion then fails with `9 was not equal to 0` (n=2) and `10 was not equal to 0`
   (n=4) at line 115. Both assertions are therefore proven failable. **Meets Decision 4.**
2. **`taskset -c 0,1` contention.** This is the same command shape HEL-1850's archived evidence used
   (`evidence-base-red.txt`: two `taskset -c 0,1 nice -n 19 sh -c 'while :; do :; done'` loops, with the workload
   pinned to the same CPUs). Two load workers stay under the 3-4 worker cap. No sbt server persists between runs (no
   lane java process was listed between runs), so the affinity reaches the forked test JVM. My contended runs slowed
   from about 0.75 s to 1.7-2.3 s per run, so the contention was real. Squeezing four reader threads onto 2 CPUs is
   close to the CI condition (a small runner where one reader runs ahead), which makes this a good stressor for this
   spec. **Acceptable.**
3. **The 1 canceled sibling test** is `SourceRowsFairnessWorkloadSpec` "record the queueing and refusals of the small
   claims (gated)". It is an evidence workload gated by
   `assume(evidencePath.isDefined && scenario.isDefined, ...)` (line 33) on `HELIO_ROWS_HEAP_EVIDENCE_PATH` /
   `HELIO_ROWS_FAIRNESS_SCENARIO`. This branch does not touch the file. **Pre-existing and expected.**

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (fresh, run by me in WORKTREE_PATH, every sbt run started with `nice -n 19 sbt -J-Xmx3g`):
- `testOnly com.helio.domain.connectors.SourceRowsDeadlockSpec` x10 in one session: 10/10 runs, 3 succeeded, 0 failed.
- Contention: two `taskset -c 0,1 nice -n 19` busy loops (killed by exact PID afterwards), with
  `taskset -c 0,1 nice -n 19 sbt -J-Xmx3g` and the spec x10: 10/10 runs pass, 1.7-2.3 s each.
- Sibling `SourceRows*` specs: 33 succeeded, 0 failed, 1 canceled (the gated workload above).
- `testOnly com.helio.domain.connectors.*` (the whole package the spec lives in): 56 suites, 1021 succeeded, 0 failed,
  0 aborted, 3 canceled. All 3 cancellations are env-gated evidence workloads (`(gated)` in their names). The
  hel1468 guard reports `failed=0 aborted=0 unreadable=0`.
- `npm run check:scala-quality`: clean. The spec is 124 lines, under the 250-line soft budget.
  `check:test-temp-dir-hygiene`: clean. `check:openspec`: clean.
- **Gate deviation (disclosed):** I did not run the full `sbt testFull`. Lane constraint C5 bounds every run to the
  600 s tool timeout and forbids background runs past it, and the full suite does not fit. The change is one test file
  whose only top-level definition is the spec class itself (`CountingPool` and `Rig` are private inner classes). No
  other suite can import or observe it, so the package-wide run above covers what the diff can reach. Compilation of
  the full test tree is implied by those runs.

Mutations (re-run by me in a throwaway detached worktree at e862df538 under the main checkout's
`.concertino/scratch/HEL-2004/eval-mut`. Test file only. The worktree was removed afterwards and `git worktree list`
shows no straggler):
- Baseline (clean copy): 3/3 pass.
- **M-a** (executor's mutation a): a `RowsHold` subclass whose `grow` is `Await.result(pool.acquire(need, 30.seconds)...)`.
  Both shipped cases FAIL with `java.util.concurrent.TimeoutException` at `Rig.results`, and the red case passes. This
  matches mutations.txt.
- **M-b** (executor's mutation b): the red case grows through `pool.tryGrow`. The red case FAILS with
  `waiting=0 inUse=100 done=Vector(true, true, true, true): false was not equal to true (SourceRowsDeadlockSpec.scala:83)`.
  The shipped cases pass. This matches mutations.txt exactly.
- **M-c** (mine, the count assertion): `grow` = a non-waiting `acquire(need, Duration.Zero)`. Both shipped cases
  FAIL on `postClaimAcquire` with `9 was not equal to 0` / `10 was not equal to 0` (line 115). The "never waits" guard
  is failable on its own.
- **M-d** (mine, the CI condition itself): reader i sleeps `i*100 ms` before its prefix. This is the probe's forcing,
  which turned the old spec red with `results=Vector(true, true, true, true)`. The new spec still passes 3/3, so the
  failure the probe reproduced is gone by construction.

Checklist:
- Code-quality and comment standard: no inline FQNs, and the imports are used. Comments explain why (the bounds, why
  the state is final, why handles are published before the wait). PASS.
- DRY / modular: one `Rig` is shared by the red and shipped cases. PASS.
- Type safety, security, error handling: `get`, `await` and the poll are all bounded by `Ceiling`. Cancel-all and
  `shutdownNow` run in `finally`. A refusal inside the prefix throws instead of hanging. PASS.
- Tests meaningful: every assertion that decides an outcome is shown red by at least one mutation above. PASS.
- No dead code or over-engineering. PASS.
- Probe (systematic-debugging): probe.txt reproduces the all-`true` vector by staggering the start. It explains ms=2
  and ms=15 as the duration of a sequential run, not clock resolution. The pool code (tryGrow / acquire / release) is
  not implicated. Correct, and consistent with my reading of `DefaultReadPools.scala` and `SourceRowsPool.scala`.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- mutations.txt states without measuring that the post-claim count "would also be > 0". This evaluation's M-c measures
  it (9 and 10). Optionally add that line to mutations.txt so the committed evidence carries it.
- `holds.foreach(_.close()) // the deferred release` (line 119) partly restates the call. The red case's equivalent
  comment adds "after every reader returned", which is the useful part. A trim is optional.
