## Standing Constraints

## 1. Red first

- [x] 1.1 Add `lockHeldByCurrentThread` (test-only accessor) to `WeightedReadPool` and the lock-scope spec (probe test for the zero-wait grant plus guards for direct release, timed refusal, cancel, own zero-wait refusal) per design Decision 3; run the full spec file on today's pool logic and verify the zero-wait probe is RED and the guards green; commit the red output as `.txt` evidence before implementation.
- [x] 1.2 Extract the workload spec's evidence header into a pure function keeping today's literal text, add an ungated test asserting a non-default fairness value is printed; run it and verify RED; commit the red output as `.txt`.

## 2. Implementation

- [x] 2.1 Split `release` into a lock-held scan and a lock-free completion; make the zero-wait branch of `acquire` complete its own refusal and the handed grants after the lock is released (design Decisions 1-2); verify the probe spec is green.
- [x] 2.2 Print the fairness and pool values the workload spec ran with and fix its doc comment (design Decision 5); verify the label test is green and no new fairness/pool literal exists (grep).

## 3. Verification

- [x] 3.1 Mutation: move the zero-wait completion back inside the lock, verify the probe goes red, restore, record both runs. Second mutation: move `complete` into the lock section of `release`, verify the direct-release/timed/cancel guards go red, restore, record. Label each guard honestly (the own zero-wait refusal guard is a behaviour guard, not a lock-scope guard). The probe pins concrete weights and asserts `waiting`/`inUse` before and after Z and that W's future is `Some(Success(true))`, so it cannot pass vacuously (design-gate skeptic notes 1, 3).
- [x] 3.2 Run SourceRowsPoolSpec, SourceRowsDeadlockSpec, SourceRowsGroupAllotmentSpec, DefaultReadPoolsSpec, SourceRowsRestSpec, SourceRowsSqlSpec, the new lock-scope spec, the workload spec (ungated part) and every `SqlDirectClaim*` spec green; record results.
- [x] 3.3 Run the touched/new pool specs at least 30 times sequentially and again under CPU contention (HEL-1850 method, contention stopped by exact PID); record pass counts.
- [x] 3.4 Every file this change creates or grows stays under ~400 lines; verify with `wc -l`.
