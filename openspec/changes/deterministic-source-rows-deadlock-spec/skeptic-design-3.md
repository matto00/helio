## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 249b43f643ee1f21b5d590eb1bb4d0af66c0c101 (the change dir is untracked; artifacts read from disk).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/deterministic-source-rows-deadlock/HEL-2004`.
- Read: lane constraints, ticket.md, proposal.md, design.md, tasks.md, skeptic-design-2.md; ground truth
  `SourceRowsDeadlockSpec.scala` (69 lines), `DefaultReadPools.scala` (`WeightedReadPool` :24-93), `SourceRowsPool.scala`
  (`ClaimBudget` :14-34, `RowsHold` :65-197, `RowsAccount` :200-230), and the `grow`-override precedent
  `SourceRowsRestSpec.scala:21`.
- Round-2 CR1 is addressed in design Decision 2 and task 2.2: the stall gate is now "every published handle pending AND
  `pool.waiting == n` AND none returned", handles are published via `AtomicReferenceArray`, and exactly those handles
  are cancelled. Round-2 non-blocking notes (both waiting-grow bounds 60 s above the 10 s poll ceiling; mutation (a)
  cancels its own acquisitions / `shutdownNow`; leftover `inUse` under mutation (a) not treated as the signal) are all
  folded into Decisions 2 and 4.

Outcome forcing, re-derived independently:

- Red case, n=4, round-1 grow (`acquire(10, 60s)` + `Await 60s`), fairness off. Prefix-phase demand is at most
  80 <= 100, so every prefix `acquire` is granted at once (`DefaultReadPools.scala:41`); the barrier action reads
  `inUse == 80` (lock-guarded read, `:89`). After the barrier 20 is free: at most two more 10-unit grants, then
  `used == 100`. The most any one reader can hold is 20 + 20 = 40 < 60 (the invariant `Cap - (n-1)*prefix < need`:
  100 - 60 = 40 < 60), so no reader can finish. Nothing is released (deferred release; `drop` calls `release` only when
  `fairnessMillis > 0`, `:50`), so every reader ends with a pending `acquire`, and a pending one can never be granted
  (only `release` grants, `:62-79`). The stall state is therefore reached and is final. Cancel completes each with
  `false`, so every reader returns `false`. The deferred release of 100 then gives `inUse == 0`, and `drop` has already
  removed every waiter, so `waiting == 0`. Forced.
- Race-freedom of the stall gate: a reader's slot holds `Acquisition.granted` (completed) between a granted step and its
  next `acquire`, so the "all pending" condition cannot be met while any reader is between steps. A pending handle is
  published only after `acquire` returned it, and that reader goes straight into `Await` and never acquires again, so
  the handle set observed is final. `AtomicReferenceArray` gives the polling thread visibility; `pool.waiting` is
  lock-guarded; `Future.isCompleted` is thread-safe.
- Shipped, n=4: `claim(10)` + `open(10)` gives allot 10; prefix step 1 is from the allotment, step 2 goes
  `charge -> grow(10,10)` with `free == 0` -> `tryGrow(10)` (`SourceRowsPool.scala:164`), so `inUse == 80` at the
  barrier. 20 free after it; each reader needs 40 more; every reader is refused, none waits. Forced.
- Shipped, n=2: 40 at the barrier, 60 free, combined further demand 80 -> at least one refusal. Forced.
- Shipped teardown: `charge` raises `allot` by exactly `need` (`:212`), so `settle` surplus is 0 and `accountEnded(0)`
  releases nothing; `close` releases `held` (claim + growth, `:188-191`), so `inUse == 0`; no `acquire` after the claim,
  so `waiting == 0`. Forced.
- "Never waits" proof: the only `acquire` on the shipped path is `RowsHold.claim` (`:87`); growth is `tryGrow`; `close`
  cancels only a pending claim (null here). `WeightedReadPool` is not final and `acquire` is not final, and `RowsHold`
  calls `pool.acquire` through the `val pool` reference, so a counting subclass sees every call. Shipped count after the
  claim phase: 0.
- Mutation (a) (test `RowsHold` subclass overriding `private[connectors] def grow` with a waiting acquire; precedent
  `SourceRowsRestSpec.scala:21`): `RowsAccount.charge` dispatches to the override (`:212`), so the very first prefix
  growth step already calls `acquire`. The count is > 0 on every interleaving. Termination: n=4 parks every reader after
  the barrier; n=2 forces at least one reader to park at `used == 100` (e.g. A takes 40 -> 80, B takes 20 -> 100, B
  parks), and under deferred release it is never granted. Both distinguishing signals fire in both cases. The barrier
  precondition still holds under the mutation (`acquire` adds to `used` exactly as `tryGrow` does), so the mutation
  fails on the intended assertions, not on the barrier.
- Mutation (b) (red case through `tryGrow`): nothing queues, `waiting` never reaches 4, and readers return `false` at
  once. The stall gate never holds, and the case fails at its 10 s ceiling. Distinguishes.
- Hang analysis: every `barrier.await`, `Future.get` and poll is bounded. The red case's only long waits are 60 s, and
  the cancel-all (also run in `finally`) cancels them. Mutation (a)'s parked readers are cancelled through the
  subclass's recorded acquisitions in `finally`, or by `shutdownNow`. A barrier-action assertion failure breaks the
  barrier (readers throw). The red case then fails at the poll ceiling and the shipped cases at `Future.get`: the case
  fails, never hangs. The executor stays `newFixedThreadPool(n)`, so all n parties can reach the barrier.
- ACs: each maps to a task. AC1 (no elapsed-ms decision; time only as a ceiling; grep recorded) is Decision 5 /
  task 2.5. AC2 (mutations) is Decision 4 / task 2.4. AC3 (50 runs + contention + siblings) is Decision 6 /
  tasks 2.6-2.8. The probe comes first (tasks 1.1-1.2), with the product-defect stop. Scope: one test file, no contract
  change, `skip_specs` justified.

### Verdict: CONFIRM

### Non-blocking notes

- `AtomicReferenceArray` slots start `null`; the stall poll must treat a null slot as "not pending" (not dereference
  it). This matters most in mutation (b), where the `tryGrow` grow publishes no handle at all.
- Make the post-claim `acquire` counter an `AtomicInteger` and the "claim phase over" flag `@volatile`/atomic. Under
  mutation (a) the readers never complete, so the test thread reads the counter without a `Future.get`
  happens-before edge; a plain `var` could read a stale 0 (the termination signal would still fail the case, but the
  recorded mutation evidence should show both signals reliably).
- "No reader returned" is implied by "every handle pending" (a reader returns only after its `Await` completes); if
  checked separately, use the executor `Future.isDone` or an `AtomicInteger`, not a plain counter.
- In the red case, per-reader `held(i)` is fine as a plain array only if the release reads it after `Future.get` (the
  happens-before edge); keep the release on the test thread after collecting results, or in the reader after the
  second latch.
- The red case's current name ("finishing only after the wait bound") will no longer describe the assertion; rename it
  to describe the observed stall state.
