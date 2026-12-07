## 1. Probe

- [x] 1.1 Reproduce the CI failure locally (e.g. stagger reader start or limit threads so one reader finishes first) and record that `results` are all `true` with no reader parked; save as `probe.txt` in the change dir
- [x] 1.2 Confirm the shipped pool code is not implicated (the probe explains the failure by interleaving alone); otherwise STOP and escalate

## 2. Tests

- [x] 2.1 Record the red: a run of the current spec under the probe's forcing that fails, committed as `red-run.txt` before the rewrite (C12)
- [x] 2.2 Rewrite the red case per design Decisions 0-2 (deferred release, barrier with timeout and barrier-action precondition, long `acquire` and `Await` bounds, handles published via `AtomicReferenceArray`, stall = every handle pending + `waiting == n` + none returned, cancel exactly those, every reader `false`, `inUse == 0`); verify the case passes
- [x] 2.3 Rewrite the shipped cases per Decisions 0, 1, 3 (deferred release, barrier, >= 1 refused, post-claim acquire count 0 via a test `WeightedReadPool` subclass, no elapsed-ms assertion); verify they pass
- [x] 2.4 Mutation (a) via a test `RowsHold` subclass with a waiting `grow` (n=2 and n=4 each fail) and mutation (b) red case through `tryGrow` (fails); record the failing assertion of each in `mutations.txt`
- [x] 2.5 Record a grep showing no `nanoTime` / elapsed-ms assertion remains in the spec (in `mutations.txt` or `repeat-runs.txt`)
- [x] 2.6 Run the full spec file 50 times sequentially under `nice -n 19`, zero failures; record in `repeat-runs.txt`
- [x] 2.7 Run the full spec file under CPU contention (HEL-1850's method, <= 4 load workers, nice), zero failures; record in `contention-runs.txt`
- [x] 2.8 Run every sibling `SourceRows*` spec once, all pass; record in `sibling-runs.txt`
