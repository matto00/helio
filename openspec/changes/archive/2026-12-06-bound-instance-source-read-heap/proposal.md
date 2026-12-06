## Why

Each source read has a heap bound of its own (HEL-1012, HEL-1961, HEL-1963), but one backend instance has no bound
across reads that run at the same time: any number of SQL reads (192 MB each) can run at once, and the rows every
source kind keeps after its read are never priced per instance until the run walk takes them over. Concurrent runs are
capped per user, not per instance, so several tenants' large reads together can exceed the 1,536 MB production heap
and end in an `OutOfMemoryError` instead of a curated refusal (HEL-1963 D7, HEL-1961 D6 name this residual).

## What Changes

- A new per-instance **source rows pool** (`SourceReadLimits.SourceRowsPoolMb`, a weighted pool beside HEL-1961's two
  REST pools, not replacing them and not joining HEL-1012's opt-in permit), admitted by **up-front claims**:
  - a **loader unit** (a run's whole root set, or one other load: a secondary source, the sample, SQL
    refresh/preview/infer) takes ONE claim, while it holds nothing from the pool; that is the only acquisition that
    waits, so concurrent loads can never wait on each other in a cycle;
  - a **SQL read's** claim is its driver reserve plus a per-row allowance for its row cap; a **REST read's** a per-row
    allowance for its row cap; a **CSV, text, PDF or dataset** load reads its raw bytes/rows first and claims their
    measured estimate; an **image** load (one row) is stated exempt;
  - a SQL or REST read whose real estimate grows past its claim asks for the difference **without waiting**: granted if
    it fits, otherwise the read fails at once with the busy refusal; at the end each claim shrinks to the real estimate;
  - a fairness rule stops a large waiting claim from being starved by a stream of small ones.
- The reservation is held until the consumer is done with the rows: a run releases its roots' reservations when the
  run walk starts (the walk's per-run `RunLimits` budget takes over); a join/union/lookup secondary's when the step that
  consumes it completes; every other load when it returns. A failed or refused unit releases everything it holds once.
- Two refusal paths, both a new curated **busy message naming the pool's limit**, classified as a busy refusal (`503`
  with `Retry-After: SourceReadLimits.BusyRetryAfterSeconds`, HEL-1964 rules) on every route that reads a source, for
  every source kind: a claim still unable to fit after its bounded wait (one shared deadline per HTTP request, under the 20 s request timeout; a longer per-claim wait for background runs), and a growth past the claim that does
  not fit at once. No OOM, no deadlock.
- Worst concurrent case measured BEFORE and AFTER (`measurements.md`, HEL-1012/HEL-1963 format) against the 1,536 MB
  heap, plus the realistic concurrent workloads that must keep working, with their shapes and concurrency stated.
- Any new busy-failure mode for a workload that works today (large reads serialised across tenants behind slow
  upstreams, a per-instance ceiling on concurrent default-cap SQL reads from the driver reserve, a read overflowing its
  claim under contention, a run larger than the pool, the pool-size conflict with the heap arithmetic) is measured,
  named and taken to the owner for a ruling before shipping.
- Minor: the SQL whole-read deadline's abort no longer runs on the single shared timer thread, if small and proven
  (otherwise reported, not filed).
- CLAUDE.md's per-source read limits paragraph updated to state the new per-instance bound.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `source-read-limits`: adds a requirement bounding, per instance, the heap of concurrent SQL reads and of the rows
  every source kind keeps after a read until the run walk takes them over, with a bounded wait and a curated busy
  refusal past the bound.

## Impact

- Backend only. `domain/engine/SourceReadLimits.scala` (constants, messages, classification),
  `domain/connectors/` (`SqlRowReader`, `SqlConnectorDriver`, `RestPagedFetch` and the REST single-page path, a new
  rows-pool/hold file), `domain/engine/EngineSourceLoadOps.scala`, `InProcessExecutionBackend.scala`,
  `InProcessPipelineEngine.scala` (`makeContext`), tests and measurements. No schema, API shape, migration or frontend
  change; a busy refusal uses the existing `503` busy class.
- Not touched: `api/ApiRoutesServiceWiring.scala`, `api/http/TopLevelErrorHandlers.scala` (another lane's files).
- New busy refusals under contention: escalated to the owner before shipping.
