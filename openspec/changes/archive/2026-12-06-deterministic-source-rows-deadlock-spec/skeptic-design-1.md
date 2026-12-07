## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 249b43f643ee1f21b5d590eb1bb4d0af66c0c101 (the change dir is untracked; artifacts read from disk).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/deterministic-source-rows-deadlock/HEL-2004`.
- Read ticket.md, proposal.md, design.md, tasks.md, the lane constraints, and the ground truth:
  `SourceRowsDeadlockSpec.scala` (69 lines), `WeightedReadPool` (`DefaultReadPools.scala:24-93`), `RowsHold` /
  `RowsAccount` / `ClaimBudget` (`SourceRowsPool.scala`).
- Failure hypothesis is plausible from the code. The red case's only ordering is the `started` latch
  (spec:25). After it, one reader can take all six 10-unit `acquire` steps (60 <= 100, each granted at once,
  `DefaultReadPools.scala:41`) and release before the others grow. With that interleaving all four return `true`
  and the case fails in about 2 ms, which matches the CI output. Task 1.1 still has to reproduce it, as planned.
- Barrier numbers on the round-1 design (red case, n=4, Cap 100, Step 10, prefix 20). After the barrier
  inUse = 80 and free = 20. The design's reasoning ("free 20 is below every reader's remaining need 40, so every
  reader parks holding its prefix") is wrong: growth is in 10-unit steps, so two readers can each take one more
  step before anyone parks. The conclusion still holds for a different reason. No reader can reach 60 before
  someone releases, because the most one reader can hold is Cap - (n-1)*prefix = 100 - 60 = 40 < 60. Nothing
  releases while every reader is parked, and with `fairnessMillis = 0` a `drop` never calls `release`
  (`DefaultReadPools.scala:50`). So `waiting == 4` with no reader finished is reached on every run. Mutation (b)
  (red case through `tryGrow`) never parks, so `waiting` never reaches 4 and the case fails at its ceiling. The
  red case and mutation (b) therefore distinguish the two designs.
- Shipped cases and the "never waits" claim are where the plan is unsound. See CR2 and CR3.
- `RowsHold` is not final, and `grow` is `private[connectors]` in the spec's package (`SourceRowsPool.scala:65,159`).
  `WeightedReadPool` is a non-final class with a public `acquire`. Both can be subclassed in test code, so a
  mutation can be done without editing product code.

### Verdict: REFUTE

### Change Requests

1. **The barrier precondition as written is racy and would add a new flake (design Risks, first bullet; Decision 1).**
   `pool.inUse == n * prefix` "right after the barrier", read from the test thread (not a barrier party), can see
   80, 90 or 100, because readers continue as soon as the barrier trips. Fix: check it in the `CyclicBarrier`
   barrier action, which runs while every party is still held. Also replace the incorrect "remaining need 40 >
   free 20" argument with the invariant that actually forces the stall: Cap - (n-1)*prefix < need. Assert that
   invariant, or state it, for every case that relies on it.

2. **The shipped n=2 case's "at least one refused" (Decision 3) is not deterministic as planned.** With n=2 and
   prefix 20, one reader can reach 80 >= 60 and finish. The current reader releases at once (spec:28, settle and
   close), and the second reader can then finish too. Both return `true` and the new assertion fails by chance.
   Fix: defer every reader's release until all readers have returned (a second latch), in every case. Then n=2
   holds at most 100 < 120 combined, so at least one refusal is guaranteed. This also fixes CR4.

3. **Mutation (a) does not reliably distinguish the designs, and "never waits" has no concrete proof.**
   - If the waiting grow used in mutation (a) has a bound shorter than the termination ceiling (the current
     spec uses 800 ms), every parked reader times out and returns `false`. Every reader then terminates within the
     ceiling, at least one is refused, and afterwards `inUse == 0` and `waiting == 0`. Every planned shipped
     assertion passes, so the mutation survives.
   - `pool.waiting == 0` "sampled after the barrier" is true by construction on the shipped code, since nothing
     ever calls `acquire` after the claims. It proves nothing on its own.

   Required: state the mechanism concretely. One of:
   - (a) Pin mutation (a)'s waiting-grow bound well above the termination ceiling. With deferred release (CR2), a
     reader that waits can never be granted, so termination within the ceiling then proves no grow waited.
   - (b) Use a test subclass of `WeightedReadPool` that counts `acquire` calls that queue (or all `acquire`
     calls) after the claim phase, and assert the count is 0.

   Also name how the swap is made: a test subclass of `RowsHold` overriding `grow` with `acquire` + `Await`, not a
   temporary product edit. Record that the mutated run fails in each shipped case (n=2 and n=4).

4. **The red case's unwind is ambiguous and, done one way, races into a hang (Decision 2).** "Cancel the parked
   acquisitions (or let a short bound expire)" leaves two incompatible options, and the first contradicts the
   "long wait bound". Suppose the test cancels per-reader handles while readers release at once. Reader A is
   cancelled and releases, a parked B is granted, B issues a new long-bound `acquire` the test holds no handle for,
   and the case hangs until that bound. Fix: pick one mechanism. Deferred release (CR2) plus cancelling all n
   handles recorded once `waiting == n` is race-free: with no release and fairness off, a cancel can never cause a
   grant. Apply the same mechanism in the `finally` clean-up. Then assert every reader returned `false` (not just
   ">= 1"), and `inUse == 0` after the deferred releases.

### Non-blocking notes

- Use `barrier.await(timeout)` so that an unexpected prefix refusal fails the case instead of hanging the
  executor. Bound every `Future.get` with the same ceiling.
- tasks.md has an empty "Standing Constraints" heading. Either add the lane constraints by reference or remove it.
- Task 2.4 should record which assertion failed in each mutated run, not only that it failed.
- Add a final check in the change (a grep, recorded) that no `nanoTime`/`ms` assertion remains in the spec. That
  confirms the first AC mechanically.
