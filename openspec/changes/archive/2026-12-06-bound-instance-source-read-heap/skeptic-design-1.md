## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 9004b57f4b12d9a83744a71c47d49498ebb20d67 (no code yet; the artifacts are untracked in the worktree).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Every SQL read reaches `SqlRowReader`: TRUE.** `SqlConnectorDriver.runGuarded` -> `queryRows` -> `SqlRowReader.read` is the only query
  path for `execute`/`executeRaw` (unpooled), `executePooledRaw` (pooled), `fetch`, `fetchPooled`, `inferSchema*`. `testConnection` uses a
  `SELECT 1` probe and keeps no rows. The running estimate and the `estimate + reserve > caps.budgetBytes` check are in `SqlRowReader.loop`
  (SqlRowReader.scala:87-118).
- **REST rows accumulate in `RestPagedFetch.loop`: TRUE** (`acc ++ rows` inside `reads.extracting`, RestPagedFetch.scala:80). The parse
  reservation goes to `heldParse` and is released only at the next `begin` or at `finish` (ReadReservations.scala `parsed`/`releaseHeldParse`/
  `finish`), and `finish` runs in `withReads`' `transform` after the read's future (RestApiConnectorDriver.scala:83-86). So D3's "no moment
  where extracted rows are priced by neither" holds on the success path.
- **Single-page REST path exists: TRUE** — `RestApiConnectorDriver.fetch(config, maxRows, ...)` non-paged branch, `fetchWithRetry` +
  `toRowsEither` + `take(maxRows)` (RestApiConnectorDriver.scala:255-263). Task 3.4 names it; task 2.3 has no explicit unpaged case (note).
- **Run release point:** `InProcessExecutionBackend.execute` loads roots with `Future.sequence` (lines 54-56) and then calls
  `engine.executeTree` (line 64). Root frames are charged to the run tally at walk start (EngineTreeWalkOps.scala:194 `tally.add`). D4's
  root release point is correct.
- **Secondary loads:** `makeContext.loadSource` (InProcessPipelineEngine.scala:256-261) -> `PipelineExecutionContext.secondaryRows`
  (PipelineStep.scala:170-178) -> e.g. `JoinStep` `ctx.secondaryRows(rightDsId, "join").map(apply)` (JoinStep.scala:113). The
  `LiveCellTally` charges root frames and node outputs only (EngineTreeWalkOps.scala:194, 284, 316); a secondary source frame is never
  charged. See CR 3.
- **HEL-1964 busy classification:** `SourceReadLimits.isBusyError` is equality on `LargeReadGate.BusyMessage`/`PerPrincipalBusyMessage`
  (SourceReadLimits.scala:98-101); `SourceReadRefusal.fromConnectorError`/`fromThrowable` map busy to `ServiceUnavailable(...,
  BusyRetryAfterSeconds)`; it is used by refresh/preview (SourceRefreshPreviewOps), infer (SourceInferTestOps), analyze-proposal, sample
  (SourceSampleService:151) and runs (PipelineRunSupport). D5's route coverage for REST and SQL is plausible. CSV/text/PDF/dataset load
  failures are `IllegalArgumentException` in `EngineSourceLoadOps` today (no classification point) — see notes.
- **HEL-1963 D7** (archive/2026-12-04-bound-sql-read-memory/design.md) and **HEL-1961 D6** (archive/2026-12-04-bound-default-rest-read-heap/
  design.md) read in full; numbers from HEL-1963 measurements.md: R1 est 50.0 MB, R2 est 112.3 MB, B1 157.4, B2 154.5 (each + 32 MiB
  PostgreSQL reserve); R1/R2 25,001-row reads take ~0.14-0.18 s. HEL-1961 D6: S3 25,000 Sleeper rows kept = 89.8 MB.
- **`WeightedReadPool`** (DefaultReadPools.scala): grant-if-fits, arrival-order re-check on release, no preemption, `require(weight <=
  capacity)`. A holder that waits for more keeps what it holds.

### Verdict: REFUTE

The pool mechanism is reusable and the root release point is right, but the design's incremental-reservation scheme introduces
hold-and-wait deadlocks that turn workloads that complete in under a second today into 30-second stalls ending in a refusal. The archived
numbers already show this happens at the candidate capacity, including for two of the design's own "realistic workloads". The design
files these cases as "accepted bounded failure" in Risks instead of recognising them as deadlocks the design causes. Separately, D4
leaves secondary source frames unpriced for the whole step that uses them.

### Change Requests

1. **D2 / Risks — the incremental SQL top-up deadlocks; it is not just contention.** Each read takes its 32 MiB reserve, then grows in
   4 MiB chunks and keeps what it holds while it waits (`WeightedReadPool` never preempts). Two concurrent R2 reads from different
   tenants (each up to 112.3 + 32 = 144 MB) both grow to about 128 MB, which fills the 256 MB pool. Each then waits for capacity only the
   other can free. Nothing is released until the first waiter's bound expires (30 s, which is also the SQL whole-read deadline), and that
   read fails. Today both finish in about 0.2 s. D6 workload (b), four concurrent R1 reads (4 x 82 = 328 MB > 256), deadlocks the same way.
   A plain permit would only have serialised these reads for a fraction of a second, so on this case the design does worse than the
   option HEL-1963 D7 rejected. Required:
   (a) Choose an admission scheme that cannot hold and wait, and argue in D2 why it cannot deadlock. Options include an up-front claim
   (the per-read budget, or a claim derived from maxRows) shrunk to the real estimate at read end; a single "grower" token so only one
   partial holder may wait at a time; or a fail-fast victim when every holder is waiting.
   (b) Add a red-first spec to 2.1/2.2: two or more readers whose combined growth passes the injected capacity, each of which fits alone.
   Assert that all complete, or that a defined one fails fast, never after a full 30 s wait. It must be red on the naive design.
   (c) Rewrite D1's reply to D7 to match the chosen scheme. If it uses up-front claims, it serialises large SQL reads across tenants above
   about 64 MB at 256 MB capacity, which is D7's own objection. State that and route it to D9.

2. **D4 + D7 rule 1 + D9 — a run can deadlock on its own roots.** `Future.sequence` loads a run's roots concurrently
   (InProcessExecutionBackend.scala:54-56). Under D4 every root holds its rows until `executeTree` starts, and the walk cannot start
   until every root has loaded. If one run's roots together exceed the pool, the run can never start: it fails every time, always after
   the wait bound. D6 workload (c) is one such run: R2 kept 112 MB, a second R2 in flight up to 144 MB, plus two 5,000-row Sleeper REST
   roots (about 18 MB each) comes to more than 256 MB. Today that workload works: the run's cell budget, not the instance, prices it.
   D7 rule 1 sizes only for the largest single read, and D9 names only cross-tenant contention (i) and single oversized reads (ii).
   Required:
   - Extend rule 1 to the largest root set of a run that works today.
   - Add an intra-run case to D9 with numbers.
   - Specify the outcome: refuse at once with a message naming the limit, or load roots so they cannot block each other. Never a 30 s
     stall.
   - Add a 2.4 test: a two-root run whose sum exceeds the injected capacity.

3. **D4 — secondary (join/union/lookup) source frames are unpriced while the step uses them.** D4 closes the secondary hold when the load
   completes ("the step then owns the frame"). But `LiveCellTally` never charges a secondary frame: it charges root frames
   (EngineTreeWalkOps.scala:194) and node outputs (:316). So a secondary of up to the row cap, up to about 190 MB for a SQL source, lives
   through the join, union or lookup with nothing pricing it. That is the "rows every source kind keeps after a read" the ticket asks to
   bound. Required:
   - Hold a secondary's reservation until the consuming step's node completes, either by closing it in the walk after that node's frame
     is charged or by wrapping `secondaryRows` so the hold closes when the step's future completes.
   - Add a 2.4 assertion that the secondary reservation is held while the step runs and released after it, on success and failure.

4. **D3 — REST can deadlock across the parse pool and the rows pool.** Under D3 a REST page waits for rows-pool capacity while it still
   holds its parse reservation (`heldParse`, released only at the next `begin` or `finish`). Meanwhile another REST read that already
   holds rows-pool capacity (earlier pages, or a run's held root) can wait for body or parse capacity on its next page, so each waits on
   what the other holds. Required: state a consistent acquisition order, or argue why the two waits cannot form a cycle, or name it in D9.
   Cover it with a test (recording pools) or a measured case.

5. **D7 rule 2 and D8 — make the bound statement honest.**
   - Rule 2 adds exactly "one run walk (192 MB)" to reach at most 1,536 MB, with about 4 MB of margin if the idle heap is 130 MB. Walks
     are bounded per run, not per instance (D8 says so), so the total is not an instance bound once two runs are walking. Say this
     beside the arithmetic.
   - Say plainly that the ticket's "runs holding large source frames" OOM scenario stays open once frames move to the walk. That
     residual needs the follow-up triage.
   - Keep the 4 MB margin as an explicit go/no-go in task 1.6. "Under about 130 MB" is not yet a measurement.

### Non-blocking notes

- **CSV/text/PDF/dataset busy refusals have no classification point today.** `EngineSourceLoadOps` raises their failures as
  `IllegalArgumentException`. D5 ("every existing HEL-1964 classification point") does not cover them: they must throw
  `SourceReadLimitException(..., busy = true)` directly. Say so in D5 and test one of them in 2.5.
- **`RowsHold.release(bytes)` after `close()` must be a no-op (a ledger).** Otherwise an in-flight SQL root releases its driver reserve
  after the run's hold has already closed and released everything, and the pool is released twice. Add this to 2.1's close semantics.
- **Task 2.3 has no explicit unpaged single-page REST case.** Add one beside the paged and truncated cases.
- **The sample path's hold closes when the load completes.** `SourceSampleService` then cuts up to 25,000 loaded rows to 1,000 while
  nothing prices them. The window is short, but state it as a residual.
- **Spec delta overlap.** HEL-1964's requirement "A read-limit refusal answers one status on every source-reading route" lists the busy
  refusals as "the instance's read pool, or the account's concurrent-read slots". Consider a MODIFIED delta that names the rows pool, so
  the two requirements do not overlap silently.
- **Task 1.6's stop is right.** The red-first order (2.7 commits red before 3) and the mutations (4.2) are sound. Add CR 1's deadlock
  spec and CR 2's intra-run spec to the 4.2 mutation list: "remove the deadlock avoidance" must turn a spec red.
- **D10 (deadline abort off the timer thread)** is small and well-proven as planned.
