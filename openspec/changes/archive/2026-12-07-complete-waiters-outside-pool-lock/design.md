## Context

See proposal.md (Why). Current code, `backend/src/main/scala/com/helio/domain/connectors/DefaultReadPools.scala`, `WeightedReadPool`:

- `acquire` runs entirely inside `lock.synchronized`. When a claim does not fit (or queues behind an aged waiter) it enqueues a `Waiter` and builds `drop`. With `maxWait <= 0` it calls `drop()` **inside that lock section**. `drop` removes the waiter (nested, reentrant `lock.synchronized`), calls `waiter.promise.trySuccess(false)`, and with fairness on calls `release(0L)`. `release` scans under the lock and completes the granted waiters' promises after its own `synchronized` block, but that block is nested inside `acquire`'s, so the lock is still held: **other waiters' promises are completed under the pool lock**.
- The timed path (timer thread) and `Acquisition.cancel` call the same `drop` from outside any pool lock, so their completions already run lock-free. `release` called directly (a holder releasing) also completes lock-free.
- Promise callbacks can run synchronously on the completing thread: `RowsHold.claim` maps the acquisition future with `ExecutionContext.parasitic` and takes the hold's lock in that callback. So today a grant completed under the pool lock runs another hold's `lock.synchronized` while the pool lock is held.

When is the under-lock grant reachable? With a monotonic clock, a zero-wait scan finds nothing new to grant in a quiescent pool: every waiter that fits and is not behind an aged waiter was already granted by the last `release`. It is reachable through an interleaving: a timed `drop` of an aged waiter X removes X (section 1) and, before its own `release(0L)` (section 2), a zero-wait `acquire` on another thread runs its scan, which now grants the waiter W that X was blocking, under the pool lock. That race is real but not deterministic to reproduce, so the test models it deterministically with the injected clock (Decision 3).

## Goals / Non-Goals

**Goals:**
- No `WeightedReadPool` waiter promise (the caller's own refused waiter or another waiter's grant) is completed while the current thread holds the pool lock.
- Identical behaviour: the same grants, refusals, scan order, fairness stop, race hand-back (`trySuccess(true)` lost to a timeout returns the weight), and the same lock sections making those decisions.
- The fairness workload spec states the fairness and pool values it ran with.

**Non-Goals:**
- `PrincipalSlots`: its zero-wait `drop` completes the caller's own fresh promise under its lock, but that promise has no callbacks registered yet (the future has not been handed out), so the completion runs no code. Left unchanged.
- `RowsHold.accountEnded` (non-group) likewise calls `pool.release(surplus)` under its hold lock, so it can complete another hold's grant (hold A lock then hold B lock); the same "a pending hold has no accounts" reasoning below covers it.
- `RowsHold.claim` still calls `pool.acquire` inside the hold's own lock, so after this change a zero-wait grant of another hold B can still complete while the CALLING hold A's lock is held (A lock then B lock). This is the hold-level half of HEL-1987's argument and is not changed here: moving `acquire` outside the hold lock changes the claim/close race handling (`pending`), which is a behaviour change this ticket rules out. The pool lock is no longer part of any such chain. The reverse order (B lock then A lock) needs B to grant A's pending waiter from under B's lock while A is inside its own `claim`, and A's zero-wait waiter is enqueued and removed in one pool-lock section, so no other thread can grant it. Recorded so a reviewer can judge it; a follow-up, if wanted, goes through triage.
- No change to the HEL-1961 pools' behaviour (fairness off: `drop` never calls `release(0L)`).

## Decisions

1. **Split decide from complete.** Factor `release`'s lock-held scan into a private method that must be called with the lock held and returns the handed waiters (`releaseLocked(weight): Seq[Waiter]`), and a private `complete(handed)` that runs `trySuccess(true)` with the existing race hand-back (`release(w.weight)`), called only outside the lock. `release(weight)` becomes `complete(lock.synchronized(releaseLocked(weight)))`, unchanged in effect.
   - Alternative rejected: make the zero-wait path skip the enqueue and run its scan in a separate, later lock section. That opens a window between the refusal and the scan that does not exist today; "identical" rules it out.
2. **Zero-wait path collects, then completes after the lock.** In `acquire`, the zero-wait branch performs today's state transitions in the same lock section (enqueue, remove, and with fairness on, `releaseLocked(0L)`), carries the handed waiters out of the `synchronized` block, and after the block completes the caller's own promise `false` first and then the handed grants, the same order as today. `acquire` returns only after both completions, so the caller still receives an already-completed refusal. The timed/cancel `drop` closure keeps its current two-section shape (already lock-free).
3. **Lock-held probe.** Add a test-only accessor on `WeightedReadPool`, `private[connectors] def lockHeldByCurrentThread: Boolean = Thread.holdsLock(lock)`. The test registers a callback with `ExecutionContext.parasitic` on a waiter's future that records `pool.lockHeldByCurrentThread` at completion. Deterministic fixture for the under-lock grant: with an injected clock and fairness on, X (does not fit) becomes aged, W (fits) arrives and queues behind aged X, the clock is then set back so X is no longer aged (this models X's timed removal racing ahead of its own re-check, the only production route; the non-monotonic clock is a labelled test device), and a zero-wait claim Z that does not fit triggers the scan that grants W. On today's code the probe records `true` (red); after the fix `false`. Guards (green before and after, red under a mutation that completes inside the lock): the direct `release` grant, a timed refusal, a cancel, and the caller's own zero-wait refusal (asserted via a callback registered before return is not possible, so assert the future is already completed `false` when `acquire` returns).
4. **Mutation.** Move the zero-wait branch's completion back inside the `synchronized` block: the probe test goes red. Record both runs.
5. **Workload label.** Extract the evidence-line header into a pure function on the spec's companion (or a small test-support object) taking the values the pool was built with (`fairnessMs`, `SourceReadLimits.SourceRowsPoolBytes`), and print them; fix the doc comment to name `SourceReadLimits.SourceRowsFairnessMillis` instead of "1,000 ms" and `SourceReadLimits.SourceRowsPoolBytes` for the pool size. An ungated test calls the function with a non-default fairness (for example 2,500) and asserts the line names it; red against a header that still hardcodes the literal. No new numeric literal for fairness or pool size.

## Risks / Trade-offs

- [A subtle ordering change in completions] → Order kept: own refusal first, then grants in scan order, both before `acquire` returns; all existing pool/deadlock/group-allotment/fairness/SqlDirectClaim specs run, plus 30 sequential runs and runs under CPU contention.
- [Probe relies on a non-monotonic injected clock] → Labelled in the test as modelling the timed-drop race; the guards cover the production-reachable paths with a monotonic clock.
- [Hold-level lock order remains] → Documented under Non-Goals with the argument; not hidden.

## Migration Plan

None. Internal refactor; no data, API or config change. Rollback is a revert.
