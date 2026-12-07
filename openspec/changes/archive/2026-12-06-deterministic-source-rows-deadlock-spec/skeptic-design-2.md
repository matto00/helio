## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 249b43f643ee1f21b5d590eb1bb4d0af66c0c101. The change dir is untracked, so I read the artifacts from disk.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/deterministic-source-rows-deadlock/HEL-2004`.
- I read the lane constraints, ticket.md, proposal.md, design.md, tasks.md and skeptic-design-1.md. I also read the
  ground truth: `SourceRowsDeadlockSpec.scala` (69 lines), `WeightedReadPool` (`DefaultReadPools.scala:24-93`) and
  `ClaimBudget` / `RowsHold` / `RowsAccount` (`SourceRowsPool.scala`).
- Round-1 CRs are addressed. CR1: the invariant `Cap-(n-1)*prefix < need` is stated, and the precondition moves into
  the barrier action. CR2: release is deferred in every case. CR3: a post-claim `acquire` counter, the `RowsHold`
  `grow` override and a long mutation bound. CR4: cancel-all is the single unwind and also runs in `finally`.
- I checked the barrier numbers myself.
  - Red case, n=4, round-1 grow. The prefix phase never exceeds 80 <= 100, so every prefix `acquire` is granted at
    once (`DefaultReadPools.scala:41`). The barrier action sees `inUse == 80`. After the barrier, at most two more
    10-unit grants happen (free 20). No reader can hold more than 100-60 = 40 < 60. Nothing releases: release is
    deferred, and with fairness off `drop` never calls `release` (`:50`). So all four end parked, `waiting == 4`, and
    none has returned. After cancel-all, every reader returns `false`. That outcome is forced.
  - Shipped, n=4. `claim(10)` plus `open(10)` gives an allotment of 10. The second prefix step goes
    `charge -> grow -> tryGrow(10)`, so `inUse == 4*20 == 80` at the barrier. After the barrier, `tryGrow` grants at
    most 20 more, so every reader is refused at once. Forced.
  - Shipped, n=2. 40 is used at the barrier. The combined total is capped at 100 < 120, so at least one refusal is
    forced. Teardown: `settle` gives surplus 0 (`charge` raises `allot` by exactly `need`), and `close` releases
    `held` (claim plus growth), so `inUse == 0` and `waiting == 0` are forced.
- The "never waits" proof is concrete and can fail. On the shipped path the only `acquire` is in `RowsHold.claim`
  (`SourceRowsPool.scala:87`). Growth is `tryGrow` (`:164`), and `close` cancels only a pending claim. So a
  `WeightedReadPool` subclass that counts `acquire` after the claim phase reads 0. `acquire` is public and
  `WeightedReadPool` is not final, so dynamic dispatch reaches the override.
- Mutation (a) distinguishes the designs. Every override `grow` calls `acquire`, so the post-claim count is > 0 on
  every interleaving. In both n=2 and n=4, someone has to park at `used == 100`, and with deferred release that
  reader is never granted. So the termination ceiling fails too. Precedent: `SourceRowsRestSpec.scala:20-21` already
  overrides `private[connectors] def grow` in a test subclass.
- Mutation (b) distinguishes the designs. The red case through `tryGrow` never queues, so `waiting` never reaches 4.
  Readers return `false` immediately, and the case fails at its ceiling.

### Verdict: REFUTE

### Change Requests

1. **The red case's stall detection and cancel-all race the handle publication. This adds a new nondeterministic
   failure to the very case being de-flaked (design Decision 2; task 2.2).** A waiter joins `waiters` inside
   `acquire`, under the pool lock (`DefaultReadPools.scala:44`). The reader can publish that `Acquisition` handle
   only after `acquire` returns. So the test thread can see `pool.waiting == n` while one reader's slot still holds
   its previous `Acquisition.granted` (whose `cancel` is a no-op, `:17`) or null. The test then "cancels all n
   recorded handles", misses that reader, and the reader parks for the 60 s bound. The case then fails at the
   `Future.get` ceiling (the `finally` cancel-all does clean it up afterwards, so it fails rather than hangs). The
   window is small, but this lane's own evidence step runs the spec under CPU contention, where a reader can be
   descheduled exactly between `acquire` returning and the store.

   Required:
   - Gate the stall on published state, not only the pool count. Wait until every reader's published handle is a
     pending one (`!handle.future.isCompleted`), with `pool.waiting == n` and no reader returned. A pending handle can
     only be in `waiters`, and with nothing released and fairness off it can never be granted. So once that condition
     holds, cancelling exactly those handles is race-free.
   - Publish the handles through a thread-safe structure (`AtomicReferenceArray` or a `@volatile` array element).
     A plain `Array` gives the polling test thread no visibility guarantee.
   - State this condition in design Decision 2 and in task 2.2.

### Non-blocking notes

- The red `waitingGrow` has two bounds: the `acquire` bound and the `Await.result` bound (5 s in the current spec).
  Both must be above the stall-poll ceiling. Otherwise a reader's `Await` throws `TimeoutException` before the
  cancel, and the case fails for the wrong reason. State both, for example `acquire(by, 60.s)` and
  `Await.result(..., 60.s)`.
- In mutation (a), the parked readers block in `Await` inside the overridden `grow`, and the shipped cases'
  `close()` does not cancel them (it cancels only a pending claim). To keep the mutation run from hanging for the
  whole mutation bound, have the mutation subclass record its acquisitions and cancel them in the `finally`, or use
  `shutdownNow`. This affects only how long the recorded mutation run takes, not its verdict.
- In mutation (a), the overriding `grow` cannot update `RowsHold`'s private `held`. Any `inUse` left over after
  `close` in the mutated run is an artifact of the mutation. When recording which assertion fails first, don't
  present it as the distinguishing signal: the acquire count and the termination ceiling are.
