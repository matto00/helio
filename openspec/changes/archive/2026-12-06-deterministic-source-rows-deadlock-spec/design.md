## Context

See proposal.md - Why. The spec under change is
`backend/src/test/scala/com/helio/domain/connectors/SourceRowsDeadlockSpec.scala` (69 lines). Its red case wraps
`WeightedReadPool.acquire(by, 800.millis)` (the round-1 "waiting grow") around four readers that each need 60 of a
100-unit pool in 10-unit steps. The only ordering is a `started` latch before the first grow. After it, a reader that
gets CPU first can take all six steps and release before the others are past their first steps; nobody parks, all four
return `true`, and the case fails with `results=Vector(true, true, true, true) ms=2`. On a 2-vCPU runner with four
threads this is likely; on a 12-thread desktop it rarely happens. The shipped cases also assert `ms should be < 500L`.

`WeightedReadPool` (`DefaultReadPools.scala`) exposes `inUse` and `waiting` (for tests), `acquire` returns an
`Acquisition` whose future completes `false` on timeout or `cancel()`, and `tryGrow` never waits. `RowsHold` /
`open(...).charge` (`SourceRowsPool.scala`) is the shipped non-waiting growth path.

Hypothesis to probe first (systematic-debugging law): the failure is the missing interleaving, not product code. The
executor must reproduce it (e.g. by running the red case with the readers' start staggered so reader 0 finishes first,
or pinned to fewer threads) and show `results` all `true` before changing anything.

## Goals / Non-Goals

**Goals:** the red case fails against the round-1 design and passes on nothing else, deterministically; the shipped
cases pass deterministically; no elapsed-millisecond assertion decides any outcome.

**Non-Goals:** any product-code change; other `SourceRows*` specs' assertions; HEL-1993's spec.

## Decisions

0. **Deferred release in every case (skeptic design-1 CR2/CR4).** A reader does NOT release when it returns. Every
   reader's release (`pool.release(held)` on the red case; `settle()` + `close()` on the shipped cases) runs only
   after ALL readers have returned (a second latch, or the test thread releasing after collecting every result), and
   again in a `finally`. With nothing released mid-case, the most one reader can ever hold is fixed by the others'
   prefixes, which is what makes every outcome below forced rather than likely.
1. **Force the over-capacity state with a barrier, not luck.** Each reader first grows to a fixed prefix that fits
   alone and together (2 steps = 20; 4 x 20 = 80 <= 100; 2 x 20 = 40), then all readers meet at a `CyclicBarrier(n)`
   (awaited with a timeout, so an unexpected prefix refusal fails instead of hanging) before growing further. The
   invariant that forces the outcome (CR1): `Cap - (n-1)*prefix < need`. For n=4: 100 - 60 = 40 < 60, so no reader can
   reach its need while the others keep their prefixes; with deferred release nobody releases, so on the round-1
   design every reader ends parked. For n=2: 100 - 20 = 80 >= 60, so the invariant does not hold there and n=2 relies
   on the combined bound instead: with deferred release the two readers can hold at most 100 < 2 x 60 = 120, so at
   least one is refused. The spec states which bound each case relies on. The precondition `pool.inUse == n * prefix`
   is checked inside the `CyclicBarrier`'s barrier action (runs while every party is held), never from the test thread.
   Alternative considered: an injected clock (`WeightedReadPool` takes `clock`) - rejected, the clock only drives
   fairness ageing; the stall is about ordering.
2. **Observe the stall as published state; one unwind mechanism (CR4; design-2 CR1).** The red case's waiting grow
   uses long bounds on BOTH the `acquire` and the `Await.result` (e.g. `acquire(by, 60.seconds)` and
   `Await.result(..., 60.seconds)`), each far above the stall-poll ceiling, so no reader times out before the cancel.
   Each reader publishes its current `Acquisition` handle through a thread-safe structure (`AtomicReferenceArray`)
   after `acquire` returns. The test waits (bounded poll, generous ceiling e.g. 10 s) until ALL of: every published
   handle is pending (`!handle.future.isCompleted`), `pool.waiting == n`, and no reader returned. A pending handle can
   only be in the pool's waiters and, with nothing released and fairness off, can never be granted, so this is the
   deadlock stated as a fact and the handle set is final. It then cancels exactly those n handles (race-free: a cancel
   never causes a grant, `DefaultReadPools.scala:50`), collects results, asserts EVERY reader returned `false`, performs
   the deferred releases and asserts `pool.inUse == 0` and `pool.waiting == 0`. The same cancel-all runs in `finally`.
   Time appears only as an upper ceiling on waiting for a state, never as the thing asserted.
3. **Shipped cases through the same barrier.** Readers grow the same prefix through `charge`, meet at the barrier,
   continue; with deferred release, assert every reader returned within the ceiling, at least one was refused (forced
   by the bounds in Decision 1 for both n=2 and n=4), then after the releases `pool.inUse == 0`, `pool.waiting == 0`.
   Drop `ms < 500L`. "Never waits" is proven concretely (CR3) by a test subclass of `WeightedReadPool` that counts
   `acquire` calls made after the claim phase; the shipped cases assert that count is 0.
4. **Mutation record (CR3).** Swaps are made in test code only, never by editing product code. (a) A test subclass of
   `RowsHold` overriding `grow` with the round-1 waiting grow (`acquire` with a bound well above the termination
   ceiling + `Await`): with deferred release a waiting reader can never be granted, so each shipped case (n=2 and n=4)
   must fail; record which assertion failed in each (post-claim acquire count > 0 and/or not terminating within the
   ceiling - these two are the distinguishing signals; a leftover `inUse` is an artifact of the override, which cannot
   update `RowsHold`'s private `held`). The mutation subclass records its acquisitions and cancels them in `finally`
   (or the executor is `shutdownNow`) so the mutated run does not sit out the whole bound. (b) The red case with `pool.tryGrow` as its grow: no reader parks, `waiting` never reaches n, the case
   fails at its ceiling; record the assertion. Both recorded as `.txt` in the change dir; the red run is committed
   before the rewrite per C12 where the hook allows.
5. **Mechanical AC check.** A recorded grep showing no `nanoTime` / elapsed-ms assertion remains in the spec.
6. **Evidence.** 50 sequential runs of the full spec file under `nice -n 19` (one sbt session, `testOnly` repeated or
   a loop in sbt), plus runs under CPU contention per HEL-1850's method, zero failures; plus the sibling
   `SourceRows*` specs once. Recorded in the change dir.

## Risks / Trade-offs

- [Prefix/barrier numbers leave room for a reader to finish] -> deferred release plus the bounds in Decision 1;
  precondition checked in the barrier action.
- [A parked waiter left by the red case leaks into another case] -> every case uses its own pool; cancel all recorded
  handles in a `finally`; shut the executor down; every `Future.get` and `barrier.await` bounded by the ceiling.
- [Probe shows the pool itself misbehaves] -> STOP and escalate (product defect), per the ticket's driver brief.

## Planner Notes

- Self-approved: test-only change with `skip_specs: true`; archive with `--skip-specs`.
- File stays far under the ~400-line limit.
