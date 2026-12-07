## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 07c921cb059edbbb888cdc6ce6255e090c71b049 (the change dir is untracked; artifacts read from the worktree).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/read-pool-waiters-outside-lock/HEL-2001`. I read the lane brief (C1-C14) and followed it. I opened no env file.
- **Artifacts read:** ticket.md, proposal.md, design.md, tasks.md, `.openspec.yaml` (`skip_specs: true`) and workflow-state.md. Searching for TODO, TBD or deferred decisions found nothing.
- **Ground truth for the design's Context section** (`DefaultReadPools.scala`):
  - `acquire` runs entirely inside `lock.synchronized` (lines 38-59).
  - The zero-wait branch calls `drop()` inside that section (line 52). `drop` removes the waiter under a nested lock (line 46), runs `trySuccess(false)` (line 47), and with fairness on calls `release(0L)` (line 50).
  - `release` completes `trySuccess(true)` after its own `synchronized` block (lines 76-79). When it is reached from the zero-wait `drop`, the outer `acquire` lock is still held, so grants are completed under the pool lock.
  - The timed path (timer `Runnable`, line 54) and `Acquisition.cancel` (line 56; called from `RowsHold.close` outside the hold lock, `SourceRowsPool.scala:190`) run `drop` from outside the pool lock.
  - `RowsHold.claim` maps the future with `ExecutionContext.parasitic` and takes the hold lock in that callback (`SourceRowsPool.scala:89-96`).
  - Every claim in the Context section matches the code.
- **(a) Is behaviour identical?**
  - Decision 1 changes where completion happens, not what is decided. The scan, the fairness stop and `waiters --=` stay in one lock section; `complete` keeps the race hand-back (`if (!trySuccess(true)) release(w.weight)`, line 78).
  - Decision 2 keeps every zero-wait state transition (enqueue, remove, `releaseLocked(0L)`) in today's single section.
  - The completion order stays the same: own `false`, then grants in scan order. Today line 47 runs before line 50; the design says the same.
  - `acquire` still returns only after both completions, so the caller still receives an already-completed refusal. That keeps `RowsHold.claim`'s synchronous `map` on a refused zero-wait claim working as it does today.
  - Moving the grants' `trySuccess(true)` outside the lock adds no new state. Handed waiters are already removed and counted in `used`, exactly as in a direct `release`. A concurrent timed `drop` racing the completion is already possible today, because `trySuccess` never takes the pool lock, so the set of possible interleavings does not grow.
  - The rejected alternative (a separate, later scan) is correctly rejected because it would open a new window.
- **(b) The monotonic-clock reachability claim holds.** I enumerated every way a queued waiter can become grantable without a scan in the same section:
  - `used` only falls in `release`, which scans in the same section.
  - `tryGrow` only raises `used`.
  - A non-aged, non-fitting waiter never blocks a scan, so removing one unblocks nothing.
  - With a monotonic clock, a waiter never stops being aged.
  - The zero-wait caller's own waiter Z is fresh, so it is not aged when fairness > 0.
  - The only remaining route is an aged blocker removed by `drop` section 1 (timeout or cancel) before its `release(0L)` section 2. In that window, another thread's zero-wait scan grants the waiter W that X was blocking, under the pool lock.

  The probe fixture is sound.
  - With an injected clock (`SourceRowsPoolSpec` already uses an `AtomicLong` clock, lines 128-206):
    1. Occupy capacity.
    2. Queue X (does not fit).
    3. Age X.
    4. Queue W (fits, but `behindAged`).
    5. Rewind the clock.
    6. Run a zero-wait Z that does not fit. `behindAged` is now false and Z does not fit, so Z is enqueued and dropped, and `release(0L)` skips X (not fitting, not aged) and grants W.
  - Today that grant runs inside `acquire`'s outer `synchronized`, so a parasitic callback on W reads `Thread.holdsLock(lock) == true`. The probe is red on today's code.
  - The rewind is a test device that reaches the exact code path the real race reaches, and the design labels it as such. Decision 4's mutation exercises the same branch.
- **(c) Lock order at the hold level.** The AC is about the pool lock only. After the change, the pool lock is never held while a hold lock is taken. `grow` still takes the hold lock and then the pool lock (`tryGrow`, line 164), but the reverse pool-then-hold order is gone. That removes the pool-lock half of HEL-1987's argument by construction, as the ticket asks. Leaving the hold-then-hold order (A's `claim` granting B under A's lock) is acceptable: changing it would alter `pending`/close race handling, which the brief's "identical" requirement rules out. I checked that the reverse order cannot close a cycle: B can only grant A's pending waiter if A has a pending claim, and then A holds no accounts and is not in `claim` (it throws while `pending != null`). So A is never inside a hold-lock section that completes a pool grant.
- **(d) Workload label.**
  - The literal is real: the doc comment at line 15 says "1,000 ms" and the evidence line at line 69 prints "fairness 1000 ms", while the pool runs at `fairnessMs` (line 34, `SourceReadLimits.SourceRowsFairnessMillis` = 10000L, or `HELIO_ROWS_FAIRNESS_MS`).
  - Decision 5 prints the values passed to the pool (`fairnessMs`, `SourceReadLimits.SourceRowsPoolBytes` = 352 MB).
  - It adds an ungated test with a non-default value (2,500), which is red against the extracted function while that function keeps today's literal (task 1.2). That test is red-first and fails under mutation.
- **AC coverage:** AC1 is covered by tasks 1.1, 2.1, 3.1, 3.2 and 3.3. AC2 is covered by tasks 1.2 and 2.2. There is no scope drift: `PrincipalSlots` is explicitly out of scope, and its fresh promise has no callbacks at completion time (line 121). No API or schema contract is touched. The `SqlDirectClaim*` specs exist on this base (`backend/src/test/scala/com/helio/services/sources/SqlDirectClaim{Bound,Routes,Residuals}Spec.scala`).

### Verdict: CONFIRM

### Non-blocking notes

1. **Decision 3 overstates which guards a mutation can turn red.**
   - It says the guards (direct `release`, timed refusal, cancel, own zero-wait refusal) are "red under a mutation that completes inside the lock", but tasks 3.1 and Decision 4 plan only the zero-wait-branch mutation.
   - The own-refusal guard cannot detect lock scope at all, because no callback can be registered before `acquire` returns. It is a behaviour guard, not a lock-scope guard.
   - The executor should label each guard honestly: green before and after, with the specific mutation, if any, that turns it red. Optionally, add a second mutation that moves `complete` into `releaseLocked`'s section to prove the direct-release/timed/cancel guards can fail.
2. **The Non-Goals hold-level argument names only `RowsHold.claim`.** `RowsHold.accountEnded` also calls `pool.release(surplus)` under the hold lock (`SourceRowsPool.scala:176`), so after this change it can complete another hold's grant (hold A lock, then hold B lock) too. The same "a pending hold has no accounts" reasoning covers it. Mention it for completeness; no code change is required.
3. **Pin concrete probe weights in the spec** (for example: capacity 10, hold 6, X = 8, W = 2, Z = 5). Assert `p.waiting` and `p.inUse` before and after Z, so a fixture that silently grants Z immediately, or never queues W, cannot pass vacuously. Also assert W's future is `Some(Success(true))` after Z. Without that, a callback that never fires would leave the probe "not red".
4. **Consider adding `SourceRowsRestSpec` and `SourceRowsSqlSpec` to task 3.2.** Both are cheap, in-package users of the pool.
5. **The workload evidence line keeps other literals that are true to the code** ("large claim 352 MB", "39 MB", "queued over 1 s"); they are not fairness or pool-size labels. The doc comment's "(352 MB, ...)" pool mention should name `SourceReadLimits.SourceRowsPoolBytes` alongside the fairness constant, so a future change to the pool size does not recreate the same false label.
