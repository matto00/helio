## Why

`WeightedReadPool.acquire` with a zero wait budget runs its `drop()` inside the pool lock, and with fairness on that `drop()` calls `release(0L)`, which can complete other waiters' promises while the pool lock is still held (the lock is reentrant). Promise callbacks that run synchronously (`ExecutionContext.parasitic`, as `RowsHold.claim` uses) then take a hold's lock under the pool lock. HEL-1987's evaluator and skeptic argued no lock cycle exists today, but that safety rests on an argument about hold state rather than on lock scope. Separately, `SourceRowsFairnessWorkloadSpec` prints a hardcoded "fairness 1000 ms" label, which is false for the owner-ruled 10,000 ms value it actually runs at.

## What Changes

- `WeightedReadPool`: every waiter promise (granted or refused, the caller's own and other waiters') is completed only after the pool lock is released. The lock-held decisions (what is granted, what is refused, scan order, the fairness stop) stay in the same lock sections they are in today, so behaviour is identical.
- A test-only probe pins "no waiter promise is completed while the pool lock is held", red on today's code.
- `SourceRowsFairnessWorkloadSpec`: its doc comment and evidence line state the fairness (and pool size) values it actually ran with, read from the values passed to the pool (`SourceReadLimits` or the `HELIO_ROWS_FAIRNESS_MS` override), not literals.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. No requirement changes: grant/refuse/order behaviour is identical, and the workload spec is test evidence. `.openspec.yaml` sets `skip_specs: true`.

## Impact

- `backend/src/main/scala/com/helio/domain/connectors/DefaultReadPools.scala` (`WeightedReadPool` only; `PrincipalSlots` untouched).
- `backend/src/test/scala/com/helio/domain/connectors/SourceRowsFairnessWorkloadSpec.scala`.
- A new or extended pool spec for the lock-scope probe.
- No API, schema, migration or frontend change.
