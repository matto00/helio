# HEL-2001: Complete fairness waiters outside the read-pool lock; fix the workload spec's fairness label

## Description

origin_kind: followup
origin_ticket: HEL-1987

Two small fixes left over from HEL-1987's reviews:

1. **Lock scope.** In `WeightedReadPool` (`DefaultReadPools.scala`), the zero-wait `drop()` runs `release(0L)` while it holds the pool lock, so it can complete other waiters' promises under that lock. Both the evaluator and the final-gate skeptic checked it and found no lock cycle today: a hold whose claim is still pending has no accounts, so it never takes its own lock and then the pool lock. Completing promises outside the lock would remove the need for that argument.
2. **Wrong label.** `SourceRowsFairnessWorkloadSpec` says "1,000 ms fairness" in its doc comment and prints "fairness 1000 ms" in its evidence line, whatever value it runs at. The owner-ruled value is 10,000 ms, so the printed label is false for any re-run.

## Acceptance criteria

* Waiter promises are completed after the pool lock is released, with behaviour unchanged. The existing `SourceRowsPoolSpec`, `SourceRowsDeadlockSpec` and `SourceRowsGroupAllotmentSpec` stay green.
* The workload spec prints the fairness value it actually ran with.

## Driver brief additions (claims, verified at Planning where noted)

* Behaviour must be IDENTICAL: no change to which claims are granted, refused, or in what order. The pool, deadlock, group-allotment, fairness-workload and HEL-2000's `SqlDirectClaim*` specs stay green.
* A test pins "no waiter promise is completed while the pool lock is held", red on today's code via a lock-held probe (a completion callback asserting the lock is free), plus a mutation.
* The label fix prints the value from `SourceReadLimits` (or the env override) it actually ran with; no new literal.
* Concurrency rigour: touched specs run at least 30 times sequentially and under CPU contention (HEL-1850 method); counts recorded.
* Triage (owner, 2026-12-06): standalone, ac_relevant=no, effort=small.
