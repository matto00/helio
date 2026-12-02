# HEL-1926: CI backend (0) runs into its 15-minute job timeout after its tests pass

## Description

Three times on 2026-12-01 the `backend (0)` CI job passed "Compile and test", then was cancelled by its 15-minute job
timeout in a step after the tests. Each turned `ci-complete` red and needed a rerun:

* PR #1312 (HEL-1010): cancelled in "Post Run sbt/setup-sbt".
* PR #1318 (HEL-1878, docs only): cancelled in "Post Run sbt/setup-sbt".
* main run 46708494300 (35977bf25): "Compile and test" took 10 m 53 s (18:37:38 to 18:48:31), then "Prune sbt CAS
  before save (main only)" ran 3 m 2 s until the timeout cancelled it.

Shard 0 now leaves about 2 minutes of headroom for everything after its tests, so cache pruning and post-steps tip it
over.

## Acceptance criteria

* `backend (0)` no longer hits the job timeout after a green test step: rebalance the shards, raise the job timeout
  with a stated reason, or bound the prune step, based on measured shard durations.
* The PR records the shard durations before and after.

## Driver brief (additional acceptance detail)

* Planning measures first: step timings for every backend shard across recent main runs (at least 5), and why shard 0
  is the long one (shard assignment, the HEL-1778/HEL-1789 splits, the ci-sbt 660 s deadline).
* Prefer a fix that leaves every shard real headroom over one that only raises a timeout; if raising a limit, say why
  it is safe.
* Red first: commit the measured failure evidence (the cancelled runs and timings) as .txt before changing the
  workflow. The regression demonstration is whatever proves the new balance.
* Any change that would weaken a CI guarantee (dropping tests, skipping the cache save on main) escalates.
* Files are CI only (`.github/workflows/`, shard-assignment script, ci-sbt config); no product code, no migration.
