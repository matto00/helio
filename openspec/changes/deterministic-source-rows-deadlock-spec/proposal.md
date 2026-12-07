## Why

`SourceRowsDeadlockSpec`'s red-design control ("should stall on the round-1 design") failed on PR CI at least three
times (#1394, #1395) while main stayed green. It relies on four reader threads interleaving their growth by chance and
on elapsed milliseconds; on a runner where one reader finishes before the others grow, nothing stalls and the case
fails in ~2 ms. A flaky control blocks unrelated PRs and, worse, can pass or fail regardless of the design under test.

## What Changes

- Rewrite `SourceRowsDeadlockSpec` so the over-capacity interleaving is forced by an explicit barrier, and the stall is
  observed as pool state (every reader parked waiting, none finished) rather than as elapsed time.
- The shipped-design cases assert termination and a clean pool through the same barrier, with no `ms < 500` bound.
- Record a mutation check: the shipped-design assertions run against the round-1 waiting grow fail, and the red case
  run against the shipped non-waiting grow fails.
- Record 50 sequential runs of the full spec file plus runs under CPU contention, and the sibling `SourceRows*` specs.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change; no product behavior changes (`skip_specs: true`).

## Impact

- `backend/src/test/scala/com/helio/domain/connectors/SourceRowsDeadlockSpec.scala` only.
- No product code. If the probe implicates `WeightedReadPool` / `SourceRowsPool` / `SourceReadLimits`, the run stops
  and escalates instead.

## Non-goals

- `ApiRoutesCorsExposeRunGuardSpec` (HEL-1993, a separate run).
- Any change to the rows pool, its fairness, or its limits.
- Other timing assertions in other `SourceRows*` specs (they are run, not rewritten).
