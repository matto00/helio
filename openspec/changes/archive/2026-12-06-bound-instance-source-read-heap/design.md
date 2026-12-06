## Context

Per-read heap bounds exist for every remote source kind: HEL-1012 (opt-in REST permit, 122 MB per instance, one
permit), HEL-1961 (default-limit REST: 256 MB body pool + 384 MB parse pool per instance, 4 slots per connector owner),
HEL-1963 (SQL: 192 MB per read, no per-instance bound, D7 "stated, not built"). What is still unbounded per instance:

1. **Concurrent SQL reads.** All SQL reads go through one choke point, `SqlConnectorDriver.runGuarded` ->
   `queryRows` -> `SqlRowReader.read` (pooled and unpooled, runs, dry runs, sample, preview, refresh, infer; verified by
   the design-gate skeptic). Each read keeps a running estimate (`estimate + driverReserve <= SqlReadBudgetBytes`) but
   nothing limits how many run at once.
2. **The rows a read keeps after it**, for every kind (HEL-1961 D6). REST: `RestPagedFetch.loop` accumulates
   `acc ++ rows` across pages; the non-paged branch of `RestApiConnectorDriver.fetch` reads one page. A page's parse
   reservation covers its rows only while that page is held. Rows become `Seq[Row]` in
   `EngineSourceLoadOps.loadRowsWithStats` (`jsRowToRow`), are collected by `InProcessExecutionBackend.execute`
   (`Future.sequence` over roots, concurrently) and handed to `executeTree`, whose `LiveCellTally` charges root frames
   and node outputs per run (`RunLimits.MaxLiveCells`, 192 MB per run). A join/union/lookup secondary re-enters through
   `makeContext.loadSource` -> `ctx.secondaryRows` and is NEVER charged by the tally. Non-run callers:
   `SourceSampleService.sample` (loads up to the row cap, keeps 1,000), and the SQL refresh/preview/infer paths. CSV
   (15 MiB, `CsvLimits`), text, PDF, image and dataset loads are in `EngineSourceLoadOps`; their failures are
   `IllegalArgumentException` today (no limit classification point).

Concurrent runs are capped per user (`PIPELINE_RUN_MAX_CONCURRENT`, default 3), not per instance.

Stated per-instance bounds today (HEL-1961 D6): 640 (REST transient) + 122 (opt-in) + 192 (draft preview) = 954 MB of
the 1,536 MB modelled heap (2 GiB container x 75%).

## Goals / Non-Goals

**Goals:** one stated per-instance bound on (a) the heap of concurrent SQL reads and (b) the rows every source kind
keeps until the run walk takes them over (for a secondary source: until the step that consumes it completes); past it
a bounded wait then a curated busy refusal, never an OOM and never a deadlock; worst concurrent case measured BEFORE and
AFTER; realistic concurrent workloads stated and kept working; every new busy failure for a workload that works today
ruled on by the owner before shipping.

**Non-Goals:** a per-instance bound on concurrent run WALKS (frames after the walk takes them over are priced per run
by `RunLimits`; see D8: this leaves the ticket's "runs holding large source frames" OOM case open, raised as a
follow-up triage at Delivery); changing HEL-1961's pools, HEL-1012's permit, the 192 MB per-read SQL budget, the SQL
estimate's coefficients, or any status code rule (HEL-1964); a new per-source config field; any change to
`api/ApiRoutesServiceWiring.scala` or `api/http/TopLevelErrorHandlers.scala` (another lane; if one is needed, the
executor parks and reports).

## Decisions

### D1. One new per-instance pool, priced in the kept-rows estimate, admitted by up-front claims

A new `SourceRowsPool` (an instance of the existing `WeightedReadPool` class: grant-if-fits, no head-of-line
blocking, futures that park no thread, cancellable waiters, timer-bounded), capacity
`SourceReadLimits.SourceRowsPoolMb`, shared per process (`SourceRowsPool.shared`, lazy, like `DefaultReadPools.shared`;
tests inject their own). It composes with HEL-1961's pools; it does not replace them.

**Admission is by up-front claim; nothing waits while holding (standing constraint C1).** The unit that holds pool
capacity is a **loader unit**: a run's whole root set, or one standalone load (a secondary source, the sample, a
dry-run-less preview, refresh/infer). A unit acquires its whole **claim** in one acquisition while it holds nothing
from the pool; that is the only waiting acquisition (bounded, D5). Once admitted, a load whose real estimate grows past
its claim asks for the difference with a **non-waiting** acquisition (`maxWait = 0`): granted if it fits the free
capacity, otherwise the load fails at once with the busy message (D5) and its unit releases everything. When a load
finishes, its claim is shrunk to its real estimate (the surplus is released at once).

Why this cannot deadlock: a wait-for cycle needs a unit that waits while holding. Under C1 only units holding nothing
wait, and a holder never waits on the rows pool, so no holder is ever part of a rows-pool wait chain. Across pools
(HEL-1961's slot, body and parse pools, the opt-in permit), the acquisition order is fixed: **rows pool first**, then a
REST read's per-page slot -> body -> parse (HEL-1961's existing order). A REST page that holds body/parse never asks the
rows pool for anything but a non-waiting grant, so no cycle can span the rows pool and the REST pools (skeptic CR4).
SQL reads take no other pool. The opt-in permit is acquired inside the rows-pool claim and never waits on the rows
pool.

**HEL-1963 D7, revisited honestly.** D7 rejected (1) joining HEL-1012's single opt-in permit, because it serialises
every large SQL read with every opt-in REST read across tenants; and (2) joining HEL-1961's REST pools, because they
price REST bodies and a SQL read has no body to reserve. This design takes neither: it is a separate weighted pool
priced in the kept-rows estimate every kind has. But D7's first objection applies to it in a weaker form, and it is
stated, not hidden: up-front claims DO serialise large reads across tenants once their claims together pass the
capacity (for example two 25,000-row SQL reads whose claims are about 130 MB each, at a 256 MB capacity: the second
waits for the first to finish and release). The difference from a permit: small reads (any claim that fits the free
capacity) are not queued behind a large one until that larger claim has waited past the fairness threshold (D5), and a large read waits only for capacity, not for every other large
read. Incremental top-up with waiting (the round-1 design) was rejected because it deadlocks (skeptic CR1: two R2 reads
growing to about 128 MB each fill a 256 MB pool and wait on each other until 30 s pass). The serialisation is routed to
the owner (D9).

### D2. Claim sizing per kind

All coefficients live in `SourceReadLimits` and are measured in task 1.
- **SQL**: `claim = driverReserve + min(SqlReadBudgetBytes - driverReserve, maxRows x SourceRowsClaimBytesPerSqlRow)`,
  capped at the pool capacity. `SourceRowsClaimBytesPerSqlRow` (candidate 4 KiB) is chosen from the measured realistic
  shapes (R1-R8: estimate per row 2.0-25 KiB; R2 4.5 KiB) so the realistic 25,000-row reads fit their claim or overflow
  only slightly. For a standalone read the claim is taken before the connection is acquired (in the driver entry
  point, outside the blocking body), so a waiting read holds no connection; inside a run it comes from the run's group
  claim (D4). In `loop`, the existing estimate grows per row; when `estimate + reserve` would pass
  the load's granted amount, the load asks for the difference without waiting (D1) BEFORE keeping the row. The per-read
  budget check stays first and unchanged (a read over 192 MB is still refused with the budget message, never busy).
  At the end of a successful read the claim shrinks to the estimate (the driver reserve and slack are released);
  HEL-1963 D1 fitted the estimate to the full-path peak (batch, JSON rows AND their conversion), so the remaining hold
  also covers `outcomeOf` + `jsRowToRow`.
- **REST** (default-limit and opt-in, paged and the non-paged single page):
  `claim = min(capacity, maxRows x SourceRowsClaimBytesPerRestRow)` (per-row coefficient measured, task 1), taken before
  the read's first slot/body acquisition. Each page's kept-rows estimate (`SourceReadLimits.restRowBytes`, fitted at
  >= 1.10 x the measured kept heap through `jsRowToRow` of every measured shape) is charged against the claim as its
  rows are extracted, BEFORE the page's parse reservation or the opt-in permit is released (both are released only at
  the next `begin`, at `finish`, or when the outermost future completes), so extracted rows are never priced by
  neither. Past the claim: a non-waiting grant or an immediate busy refusal. A truncated final page charges only the
  rows kept (`all.take(cap)`). The HEL-1901 probe keeps no rows and charges nothing.
- **CSV / text / PDF / dataset: pre-read, then claim, then parse.** `EngineSourceLoadOps` is split into a raw pre-read
  (`preRead(ds)`: the CSV/text/PDF bytes from `urlFetch` or `fileSystem.read`, the dataset rows object from
  `readDatasetRows`) and a parse of that raw input. The pre-read happens while the unit holds nothing; its estimate
  (`byteLength x SourceRowsBytesFactor` for CSV/text/PDF, measured; for a dataset, `SourceReadLimits.restRowBytes`
  applied to the pre-read `JsArray` of rows that `readDatasetRows` returns, the same JSON-value shape REST rows have,
  its 1.10 x fit verified on dataset shapes in task 1 or, if it fails there, a separately fitted
  `SourceRowsClaimBytesPerDatasetValue`) is folded into the
  unit's ONE waiting claim (a standalone load's, or the run's group claim, D4). So a CSV-only or dataset-only run waits
  for capacity exactly like its standalone sample, never fails at once on an idle or busy pool (skeptic round-2 CR2).
  The claim is shrunk to the parsed rows' estimate after parsing. The raw bytes/rows are in heap before the claim:
  a residual stated in D8 with its measured worst size (CSV at the 15 MiB cap, a URL fetch at its limit, the dataset
  at its row cap).
- **Image**: one row of metadata; exempt, stated.

### D3. Busy refusal for every kind

`SourceReadLimits.SourceRowsBusyMessage` (fixed text naming the limit, e.g. "Server busy holding other source reads'
rows (at most N MB per server at a time); try again shortly", N = `SourceRowsPoolMb`) is added to `isLimitError` AND
`isBusyError`, so every existing HEL-1964 classification point (`SourceReadRefusal.fromConnectorError` /
`fromThrowable`, the sample, refresh/preview, infer, analyze-proposal and run paths) maps it to
`SourceReadLimitException(busy = true)` -> `503` + `Retry-After: BusyRetryAfterSeconds`. SQL: a new
`SqlRowsBusyException` aborts the connection before closing the result and is discarded from the pool
(`SqlPooledAccess.poisonsConnection`), and `fetchPooled` maps it to `SourceReadLimitException(named, busy = true)`;
`failureMessage` returns the curated text for the unnamed paths. CSV, text, PDF and dataset loads have no
classification point today, so the engine raises `SourceReadLimitException(SourceReadLimits.forSource(name, msg),
busy = true)` for them directly (skeptic note). A run or dry run names the source; the message carries no value, query
or body.

### D4. Loader units and release points: `RowsHold`

`RowsHold` (new file `domain/connectors/SourceRowsPool.scala`) is the ledger of one loader unit: `claim(bytes, maxWait)`
(the one waiting acquisition, only while it holds nothing; a second waiting claim is a programming error, asserted),
`grow(bytes)` (non-waiting), `shrink(bytes)`, and `close()` (idempotent; releases everything held; cancels a pending
waiter; a grant racing close is released at once; `grow`/`claim` after close are refused; `shrink`/`release` after close
are no-ops, so an in-flight load that finishes after its unit closed never releases twice; skeptic note).
- **Run** (`InProcessExecutionBackend.execute`, reached by every real run, dry run, saved-step/Output preview and
  backfill): first the raw pre-read of every CSV/text/PDF/dataset root (holding nothing), then ONE group claim for the
  whole root set (SQL and REST roots' claims per D2 plus the pre-read roots' estimates), capped at the capacity and
  acquired once before any root's read or parse starts. When the uncapped sum passes the capacity, the run claims the
  whole pool; its parse-known roots are charged against the group FIRST (deterministically, before any SQL/REST root
  starts), so a mixed run's file/dataset roots never depend on completion order (skeptic round-2 CR2); each root then charges against the group (a root's overflow is a non-waiting grow; a
  finished root shrinks the group to its real estimate). Because the group never waits after its first acquisition, a
  run can no longer deadlock on its own roots (skeptic CR2): a root set whose real estimates fit the pool when it is
  otherwise idle always completes; one that does not fit fails at once with the busy message, never after a stall.
  Closed immediately before `engine.executeTree` (the walk's tally takes the frames over) and on any root failure
  (a root still in flight finds its later charges refused or no-ops).
- **Secondary load** (`makeContext.loadSource` -> `ctx.secondaryRows`): its own unit, claimed before the load (after
  its pre-read, for a file/dataset secondary), held until the consuming step's node completes (success or failure).
  Its claim inherits its run's `ClaimBudget` (D5): in a request-bound run it waits at most until the request's shared
  claim deadline; in a background run, the per-claim background bound.
  `makeContext` is built once per walk (EngineTreeWalkOps.scala:179), so the hold is attached through a per-node
  `ctx.copy` at the node evaluation site (the existing per-node pattern at EngineTreeWalkOps.scala:207) and closed after
  that node's future completes. Join, union and lookup each read at most one secondary and the walk evaluates one node
  at a time, so no step holds one secondary while waiting to claim another. A walk holds no rows-pool capacity of its
  own, so this claim is taken while the unit holds nothing.
- **Every other caller** (`SourceSampleService.sample`, SQL refresh/preview/infer, and the ~20 test call sites of
  `loadRows`/`loadRowsWithStats`): a default unit closed when the load's future completes, so signatures stay
  source-compatible. Residual, stated: the sample cuts its up-to-25,000 loaded rows to 1,000 after its hold closed
  (a short window, bounded by the row cap).

### D5. Waits, fairness and the grow ceiling

- **The claim wait is passed by the caller, and a request-bound wait stays under the server's request timeout**
  (skeptic round-3 CR2). Pekko's `request-timeout` is the default 20 s (no override in `application.conf` or
  `HttpServer.scala`); a synchronous route whose claim waits past it would answer Pekko's generic 503 (no `Retry-After`,
  no curated message) while the server-side claim keeps waiting. So every unit's claim takes a wait bound from its
  caller: **request-bound units** (the sample, source preview/refresh/infer, analyze-proposal, dry run, step and Output
  preview, and every route that runs a pipeline synchronously: run, hook trigger, both proposal-apply routes, draft
  save) share ONE absolute **claim deadline** per request, set when the request's source work starts
  (`start + SourceRowsRequestWaitSeconds`, candidate 10 s): the run's group claim and every secondary claim its walk
  makes (skeptic round-4 CR1) wait at most until that same instant, so however many claims one request makes in
  sequence, their waits together never pass 10 s and the curated busy refusal (503 + `Retry-After`) reaches the client
  well before 20 s; **background units** (every pipeline run trigger no HTTP request awaits: the scheduler, dataset
  write-back auto-runs and any other asynchronous trigger the task 1.6 enumeration finds in the code) wait at most
  `SourceRowsBackgroundWaitSeconds` (candidate 30 s, the bound of HEL-1961's pools) per claim. The bound is carried as
  a `ClaimBudget` value (absolute deadline, or per-claim wait) on the execution context; a secondary claim inherits its
  run's `ClaimBudget` (D4). The executor enumerates which run triggers are request-bound from the code (task 1.6) and the
  owner rules on both values (D9). No change to `api/ApiRoutesServiceWiring.scala` or `TopLevelErrorHandlers.scala`:
  the bound is a parameter of the service/engine calls; if threading it needs either file, the executor parks and
  reports. A waiting claim whose caller gives up is cancelled through `Acquisition.cancel` where the caller's future is
  abandoned (best effort; the short request bound makes this rare). HEL-1961's REST pool waits (30 s) already exceed the
  request timeout on synchronous routes; that pre-existing gap is NOT changed here and is reported in D9 for a
  follow-up triage.
- Sequencing: for a standalone SQL read the claim precedes the connection, so the SQL whole-read deadline has not
  started: the claim wait, the connection acquisition (`DriverManager.getConnection` for unpooled/MySQL reads,
  `SqlPooledAccess.withConnection` for pooled PostgreSQL) and the 30 s read deadline are sequential. For a REST unit the
  claim precedes the paging budget's start the same way; for a run, the group claim wait comes before any root read
  starts. A slow read can therefore still pass the 20 s request timeout after its claim was granted, as a slow read can
  today; this change adds no unbounded wait to that path.
- **Anti-starvation (skeptic round-2 CR3b, round-3 CR1).** `WeightedReadPool` grants any claim that fits while a larger
  one waits and never ages a waiter, and its `release` walks every waiter in arrival order granting each that fits,
  skipping a head that does not. The rows pool therefore uses a fairness mode (a constructor option on
  `WeightedReadPool`, default off, so HEL-1961's pools are unchanged) that changes BOTH paths: once a waiter has waited
  longer than `SourceRowsFairnessMillis` (candidate 1,000 ms; ruled 10,000 ms, see D12) it is **aged**. In `acquire`, a new claim is not granted
  out of order while any aged waiter exists; it queues at the tail. In `release`, the walk in arrival order grants
  waiters that fit until it reaches the first aged waiter that does not fit, and then STOPS: nothing queued after that
  waiter is granted until it is granted or leaves (timeout or cancel). Waiters that arrived before it are ahead of it in
  arrival order and are still checked first. Non-waiting grows by admitted holders are still granted when they fit
  (letting running loads finish is what frees capacity, and every grow ends with its holder's release, so grows cannot
  starve an aged waiter indefinitely). The pool tells the two apart explicitly, never by a `maxWait == 0` convention:
  claims go through `acquire` (fairness applies), grows through a separate `tryGrow(weight)` entry point that bypasses
  the fairness check and never waits (skeptic round-4 CR3). C1 is unaffected: waiters hold nothing.
- `RowsHold.grow` of more than the free capacity (including more than the capacity) is the busy refusal, never the
  `IllegalArgumentException` `WeightedReadPool.acquire`'s `require` would throw (the hold checks first). A claim larger
  than the capacity is capped at the capacity for SQL and REST (their estimate is not yet known); a file or dataset
  load whose known estimate alone exceeds the capacity is refused at once (D9 iii), never waits.

### D6. Measurements (task 1 BEFORE, task 5 AFTER), HEL-1012/HEL-1963 format

Method: HEL-1963's (double GC before, background after-GC sampler, MB = 1,048,576 bytes, `nice -n 19`, one
measurement JVM at a time, deterministic data, digests for admitted shapes). Concurrency at most 4 concurrent reads
(machine cap); where a scenario needs more concurrency than 4 to reach a ceiling, it is run against an injected pool
scaled down so 4 is above that ceiling, and the scaling is stated. Report in `measurements.md`:
- **Claim coefficients**: REST kept rows (HEL-1961 shapes incl. Sleeper S3, at 1,000 and 25,000 rows, paged, default
  and opt-in, and the non-paged single page), CSV at the 15 MiB cap (narrow and wide) and its byte factor, dataset at
  its row cap; SQL per-row claim from R1-R8, B1, B2.
- **Worst single read per kind today** (BEFORE): the largest paged REST read at the row ceiling (default and opt-in),
  B1/B2, CSV at the cap, dataset at its cap.
- **Worst concurrent case BEFORE and AFTER**: 4 concurrent B2-shaped SQL reads plus the REST/CSV worst cases at the
  machine cap, peak heap; plus a scaled proof in a forked JVM with a proportionally reduced `-Xmx` and an injected
  proportionally reduced pool, showing BEFORE ends in `OutOfMemoryError` and AFTER ends in waits and/or the busy
  message, with no OOM and no stall past the wait bound.
- **Realistic concurrent workloads**, each with shape, concurrency, outcome and wait time: (a) 4 concurrent runs each
  reading one default-cap (1,000-row) SQL source; (b) 4 concurrent 25,000-row R1-shaped SQL reads; (c) one run with 4
  roots (2 R2 SQL + 2 paged REST 5,000-row Sleeper-shaped); (d) a sample request concurrent with (c); (e) 4 concurrent
  default-cap REST reads; (f) 4 concurrent CSV-rooted runs at a realistic 2 MiB, and a dataset-rooted auto-run,
  concurrent with (b); (g) a join whose secondary is a 25,000-row SQL source, concurrent with (b); (h) default-cap
  PostgreSQL reads above the per-instance concurrency ceiling (D9 i-b), scaled pool; (i) a whole-pool group claim
  against a continuous trickle of small claims (D5 fairness). Slow-upstream variants of (b), (c) and (h) (holders slowed
  by HEL-1963's `DelayingTcpProxy`) state when a waiter would pass its wait bound (D5). Any load that waits more than 1 s or fails is
  named.
- **Idle backend live heap** after GC (backend on the lane DB).

### D7. Pool size: decision rule, and the expected conflict

Candidate `SourceRowsPoolMb = 256`. Rule, on task 1's numbers:
1. capacity >= the largest **concurrent in-flight peak of one unit** that works today: for a single read its claim; for
   a run's root set the sum of the roots' real estimates PLUS each SQL root's driver reserve while it reads (the roots
   load concurrently). Workload (c) on the archived numbers: about 112.3 + 32 + 112.3 + 32 + 2 x 18 = 324 MB (kept
   rows alone about 260 MB). Below this, such a run still completes when the instance is otherwise idle only if its
   roots happen to finish in a favourable order; the rule requires it to be admitted whole.
2. **one-of-each arithmetic, explicitly not an instance bound once two runs are walking:**
   `640 + 122 + 192 (draft preview) + capacity + idle live heap + 192 (one run walk) <= 1,536`, margin recorded as a
   go/no-go in task 1.6.
3. every realistic workload (D6) completes without a busy refusal when its holders are not slow.

**Expected conflict, planned (not a surprise):** on the archived numbers rule 1 asks for about 324 MB for workload (c),
and rule 2 at 324 MB leaves 66 MB for the idle live heap, against a working figure near 130 MB. Task 1.6 measures the
real figures and, if the conflict holds, the orchestrator puts these options to the owner with numbers: (A) declare a
smaller realistic multi-root ceiling (for example one 25,000-row SQL root plus REST roots) and size to it; (B) size to
workload (c) and accept a rule-2 margin computed with the measured idle heap (possibly negative on the one-of-each
sum, which is already not an instance bound); (C) price a SQL root's driver reserve only while it reads, by shrinking
each root's reserve as it finishes (already in D2) and claiming the group for the reserve of at most K concurrent SQL
roots (roots beyond K start after one finishes, within the same unit, never waiting on the pool); (D) fund the rows pool
by lowering HEL-1961's parse pool, with that pool's measured consequences. The executor does not choose.

### D8. Stated per-instance bound (finalized in measurements.md)

`heap(source reads in flight and the rows they keep until taken over) <= 256 (REST bodies) + 384 (REST parse) + 122
(opt-in permit) + SourceRowsPoolMb`; beside it the draft preview's 192 MB.

Not bounded per instance, said plainly: **run walks.** Once a run's walk starts, its frames are priced only by its own
192 MB `RunLimits` budget; with several runs walking at once (up to 3 per user, any number of users) the instance total
is not bounded, so the ticket's "runs holding large source frames can together exceed the 1,536 MB heap" case stays
open after this change. That residual is raised as a follow-up triage at Delivery. Also stated, each with its measured
worst size: the raw input a file or dataset load holds before its claim (CSV/text/PDF bytes up to the 15 MiB CSV cap
or a URL fetch's limit, the dataset rows object at its row cap), with no limit on how many pre-reads run at once; and
the sample's 25,000-to-1,000 cut after its hold. **PDF extraction (Executor note, cycle 3):** a PDF's claim before the
load is 10-50 times too small and its extracted text (not bounded by the file's bytes) is in heap before the
post-extraction true-up charges it, so concurrent PDF extractions are unpriced until the true-up; raised for follow-up
triage.

### D9. Owner ruling before shipping (escalated by the orchestrator after task 1)

New busy-failure modes for workloads that work today, each stated with task 1's measured numbers and a recommendation:
- (i-a) **serialisation of large reads across tenants**: large claims that together pass the capacity wait for each
  other; with slow holders (a slow remote DB up to its 30 s deadline, or a run holding its roots while a slow paged REST
  root reads up to the 120 s paging budget) a waiter can pass its wait bound (D5) and fail busy.
- (i-b) **a per-instance concurrency ceiling at the DEFAULT row cap**: every SQL claim carries its full driver reserve,
  so a 1,000-row PostgreSQL read claims about 32 + 3.9 = 36 MiB (about 7 per instance at 256 MB) and a MySQL one about
  8 + 3.9 = 12 MiB (about 21); the next waits and, with slow databases, fails at its wait bound (D5). Today any number run.
- (ii) **overflow under contention**: a SQL or REST read whose real estimate passes its claim (a row wider than the
  claim coefficient assumes) fails at once if the pool is full at that moment. File and dataset loads never overflow
  (their estimate is known before their claim).
- (iii) **a single read or a run's in-flight peak larger than the pool** (D7 rule 1) fails at once even alone.
- (iv) **starvation** is mitigated by D5's fairness; its measured residual (workload i) is reported.
- (v) the D7 conflict and the rule-2 margin, with options A-D.
- (vi) **the two wait bounds** (D5; a request whose earlier reads were slow leaves its later secondary claims a near-zero wait, so they refuse at once if they do not fit): request-bound units refused busy after `SourceRowsRequestWaitSeconds` (candidate
  10 s, under Pekko's 20 s request timeout), background units after `SourceRowsBackgroundWaitSeconds` (candidate 30 s);
  plus the pre-existing gap that HEL-1961's 30 s REST pool waits exceed the 20 s request timeout on synchronous routes
  (unchanged here; reported for a follow-up triage).
- Within a capped group (uncapped sum over the capacity), the file/dataset roots are charged first and deterministic;
  the SQL and REST roots then still depend on completion order on an idle pool (D7 rule 1 territory).
  (Superseded by D4a: the allotment is deterministic, see D4a and the fifth mode below.)
- (ix) **SIXTH MODE, RULED 2026-12-06T17:29Z (option 2, D12): `SourceRowsFairnessMillis` = 10,000 ms, and the remaining refusals of small
  request-bound reads behind an aged large claim are accepted (measured at the ruled value: 0 of 49 and 20 of 89).** Fairness queues small
  request-bound reads behind an aged large claim. The analysis below was measured at the 1,000 ms candidate: a claim that fits the free
  capacity queues behind a waiter that has waited 1 s. When that waiter is a background run's 352 MB group claim (up to 30 s), every sample, preview and default-cap
  read on the instance that arrives after the first second queues with it, and is refused 503 at its own 10 s bound if the large claim is not
  granted and released in time. Not covered by the five accepted modes (those are about large reads competing, and about one run's own
  roots). Measured on the ruled pool (352 MB), a 300 MB holder, a 352 MB background claim, small 39 MB request-bound claims every 250 ms /
  500 ms (`evidence/final1-fairness-leave-and-workload-i.txt`): scenario a (the large claim granted at 8.0 s, holding 6 s): 12 of 49 small
  claims refused (arrivals 1.25-4.0 s), the others queued up to 9.8 s; scenario b (the large claim times out at 30 s): 38 of 89 refused
  (arrivals 1.5-20 s) with the leave re-walk, 68 of 89 without it (the defect fixed in this round). Options with their numbers:
  (1) keep 1,000 ms: as above (12/49 and 38/89 refused). (2) raise the threshold to the request bound, 10 s: 0/49 and 20/89 refused
  (arrivals 10.5-20 s), the aged large claim is protected only after 10 s. (3) exempt request-bound claims from queuing behind a background
  claim, or (4) turn fairness off: 0/49 and 0/89 refused, small claims granted at once whenever they fit; the cost is that a large claim can
  be starved by a continuous trickle of small ones (not shown by this trickle: its 50 ms gaps let the large claim in at 8.2 s, but a denser
  trickle would not). The owner chose option (2) (2026-12-06T17:29Z): the threshold is the request bound, 10 s, and the 20 of 89 remaining
  refusals (scenario b: a small claim that arrives after the large one has aged and is still queued when its own 10 s run out) are the
  accepted sixth mode.
- (viii) **Fifth mode, owner ruling C 2026-12-06T10:03Z (D12): a request-bound run whose large roots must run one after
  the other fails busy when the first outlasts the 10 s claim budget, on an otherwise idle instance.** In a capped group
  (root claims over 352 MB: two 25,000-row SQL roots, or a 25,000-row SQL root plus a large REST root) the second large
  root waits for the first, so a request-bound run whose first large read takes longer than 10 s (a slow remote
  database, up to its 30 s deadline) is refused 503 + Retry-After at 10 s where before HEL-1987 it succeeded if its
  slowest root finished inside Pekko's 20 s. Measured: the first 25,000-row SQL root slowed to about 16 s through
  HEL-1963's delaying proxy, request-bound: refused at 10.0 s, 3 of 3. Background runs wait for their sibling, bounded
  only by its own read deadline (measured 16.8-17.7 s, ok, 3 of 3); small roots never fail because of a large one.
The executor reports task 1's numbers and STOPS before task 3 (the wiring); the orchestrator raises the ruling;
implementation proceeds on the ruled capacity and coefficients.

### D10. Minor: the SQL deadline timer thread

`SqlRowReader`'s deadline task runs `conn.abort(_.run())` on the single `sql-read-deadline` thread, so an abort that
hangs delays every other read's deadline. Change: the timer task only flips the state and hands the abort to a small
daemon executor, so the timer thread never blocks. Proof: a stub `Connection` whose `abort` blocks; a second read's
deadline still fires within tolerance (red on the current code). In scope only if it stays this small; otherwise the
executor reports it (not filed).

### D11. Spec deltas and files

- ADDED requirement in `source-read-limits` (the rows pool) and a MODIFIED delta of HEL-1964's "A read-limit refusal
  answers one status on every source-reading route" naming the rows pool among the busy refusals.
- New: `domain/connectors/SourceRowsPool.scala`. `SourceReadLimits.scala` is 238 lines: if the HEL-1987 block would
  pass ~400, move it to a `SourceRowsLimits` object re-exported from `SourceReadLimits`. `SqlConnectorDriver.scala` is
  354 lines: plumbing that would push it past ~400 is split in this PR. Never touched: the two backend files another
  lane owns.

### D4a. Allotment inside a capped group claim (evaluation-1 item 1)

With the ruled 7.1 KiB SQL claim, a 25,000-row SQL root claims 192 MB, so workload (c) sums to about 462 MB and its
group claim is capped at the whole 352 MB pool. Handing shares out in whatever order roots happen to open would refuse
late roots depending on scheduling, which is not an owner-accepted failure mode. So inside a group the allotment is
deterministic and never consults the pool again:
- File/dataset roots are charged first (D4). The SQL and REST roots then start **largest claim first, ties by root
  position** (Executor change, cycle 2/3: not root position order, which refused (c) in the orders that put the small
  roots first).
- A root starts when the group's free share covers its **whole claim**, or when **no sibling is running** (Executor
  change, cycle 3: the cycle-2 rule, a 4 MiB start minimum, let a later root start with a fragment of its need when a
  smaller-share sibling finished first, and (c) was refused on an idle pool; evaluation-2). It takes
  `min(its claim, the free share)`. No root is left with a fragment: a root starts with less than its claim only when
  it is alone in the unit, and its share is then everything the unit still has, the group claim minus what finished
  siblings kept (their real estimates).
- A root that cannot start yet waits **inside its unit** for a sibling root to finish (and shrink to its real
  estimate) or fail. This is not a pool acquisition, so C1 holds. No cycle can form: the siblings it waits on are
  running reads, and they never wait on the rows pool.
- A running root whose real estimate passes its share grows first from the group's free share, then by a non-waiting
  `tryGrow` from the pool. Only when both fail is it refused busy (D9 ii).
- **Executor change, cycle 3 (evaluation-2 CR2):** a queued root's in-unit wait IS bounded by the unit's
  `ClaimBudget` (`remaining()`): past it the root is refused busy with `SourceRowsBusyMessage`, so a request-bound run
  still answers 503 + Retry-After before Pekko's 20 s request timeout (the shared 10 s deadline), and a background
  run waits at most its 30 s. This replaces "waiting inside the unit does not count against the claim deadline". The
  roots' own read deadlines still apply to a running root.
- **Executor change, cycle 4 (owner ruling C, 2026-12-06T10:03Z):** the bound above applies to a REQUEST-BOUND unit only.
  A BACKGROUND unit (scheduler, auto-run, Output backfill; a per-claim budget) has no in-unit bound: its queued root
  waits for its sibling, bounded only by that sibling's own read deadline (30 s SQL, 120 s REST paging), because no
  HTTP client waits. And the queue is not a barrier: a smaller queued root whose WHOLE claim fits the free share starts
  ahead of a larger head that does not fit, so a large root's wait never refuses the small roots of the same run
  (the whole-claim rule is unchanged, so no root starts with a fragment).
Result for workload (c) on the measured real estimates (R2 112.3 + 32 reserve while reading, Sleeper 5,000 rows about
28 MB each): the first SQL root starts with 192 MB; the second SQL root waits for it (160 MB free is below its
192 MB claim) and starts when it shrinks to its real estimate, so the two large reads run one after the other inside
a capped group; both REST roots then start from the surplus. Measured end to end in measurements.md.

### D12. Owner ruling 2026-12-06 (task 1.6 escalation, answered in chat, recorded as escalation.answered)

On task 1's measurements (`measurements.md`, commit b3c00e159), these values are binding and override every
candidate above:
1. **Pool size: option B, `SourceRowsPoolMb = 352`** (keeps realistic workload (c), about 345 MB claimed, working; the
   one-of-each rule-2 sum is -66 MB, stated in measurements.md as not an instance bound once two runs walk; a run whose
   two large roots claim more than 352 MB, e.g. B2 SQL + R3 REST at 373 MB, fails busy even alone, D9 iii).
2. **`SourceRowsClaimBytesPerSqlRow` = 7.1 KiB** (a 25,000-row claim reaches the 192 MB per-read budget).
   `SourceRowsClaimBytesPerRestRow` = 8 KiB (task 1 fit). `restRowBytes` = 8 B x rows + 152 B x JSON values + 36 B x
   object keys + 2 B x string chars, also used for datasets (`SourceRowsClaimBytesPerDatasetValue` not needed).
3. **CSV/text/PDF estimator: three-term**, 8 B per row + 76 B per cell + 2.45 B per byte, its row and cell counts from
   the existing allocation-free `CsvLimits.scan` run on the pre-read bytes before the claim (replaces D2's
   `SourceRowsBytesFactor`). The executor states how text and PDF loads (no CSV cells) map onto it, measured.
4. **Wait bounds accepted:** one shared 10 s claim deadline per HTTP request (`SourceRowsRequestWaitSeconds = 10`),
   30 s per claim for background units (`SourceRowsBackgroundWaitSeconds = 30`): the scheduler, dataset-write
   auto-runs and Output create/update backfill (`OutputService.triggerBackfill`, found by task 1.6).
5. **The four new busy-failure modes accepted as named:** serialisation of large reads across tenants; the
   per-instance concurrency ceiling on default-cap SQL reads from the driver reserve; an immediate refusal of a read
   that outgrows its claim while the pool is full; near-zero waits for late secondary claims of a request. Each is
   re-measured AFTER in task 5 and reported in the PR.
`SourceRowsFairnessMillis` stays at its 1,000 ms candidate (not ruled; reported in task 5). The pre-existing gap
(HEL-1961's 30 s REST pool waits exceed Pekko's 20 s request timeout) and the per-run (not per-instance) walk bound go
to follow-up triage at Delivery. `api/ApiRoutesServiceWiring.scala` is no longer reserved by another lane (its ticket
merged); `api/http/TopLevelErrorHandlers.scala` is still avoided unless needed (then reported).

**Owner ruling 2026-12-06T10:03Z (C), evaluation-3 escalation (recorded as escalation.answered; D12.1-5 above are unchanged).**
(a) A BACKGROUND run's queued root waits for its sibling, bounded only by that sibling's own read deadline, with no in-unit timeout.
(b) A smaller queued root whose whole claim fits the free share may start ahead of a larger root that does not fit, so a large root's
wait never refuses the small roots of the same run. (c) The request-bound case (10 s claim budget) is accepted as a FIFTH named
busy-failure mode, next to the four of D12.5: a request-bound run whose large roots must run one after the other fails busy when the
first outlasts the 10 s claim budget, on an otherwise idle instance. Documented in D9 (viii), spec.md, measurements.md and the PR.

**Owner ruling 2026-12-06T17:29Z (option 2), final-gate fairness escalation (recorded as escalation.answered; D12.1-5 and the ruling C item above are unchanged).**
`SourceRowsFairnessMillis` = 10,000 ms (the request bound; it was the 1,000 ms candidate, "not ruled; reported in task 5"). The remaining
refusals of small request-bound claims behind an aged large claim are accepted as a SIXTH named busy-failure mode, next to the five above
(D12.5 and ruling C): a small request-bound read that arrives after a large claim has waited 10 s, and that is still queued behind it at its own
10 s bound, is refused 503 with `Retry-After`. Measured at the ruled value (workload (i), `SourceRowsFairnessWorkloadSpec`): the large background claim granted
at 8.2 s, 49 small claims, 0 refused; the large claim timing out at 30 s, 89 small claims, 20 refused (arrivals 10.5-20 s). Documented in D9 (ix), spec.md,
measurements.md, CLAUDE.md and the PR.

**Executor note, cycle 2/3 (not part of the ruling).** On D12.1's "about 345 MB claimed": at the ruled 7.1 KiB per SQL row workload
(c)'s roots CLAIM 462 MB (2 x 192 + 2 x 40 MB), which the group claim caps at the whole 352 MB pool; the 345 MB is the REAL in-flight sum
(2 x (112.3 + 32) + 2 x 28 = 344.6 MB). Inside the capped group the large reads run one after the other (D4a). Measured end to end after
the cycle-3 start rule (5 repetitions each, real 352 MB pool): (c) with a fast REST upstream 0.6-0.8 s and with a 1,000 ms-a-page REST
upstream 6.5-6.7 s, never refused busy; see measurements.md.

## Risks / Trade-offs

- **Cross-tenant serialisation of large reads** (D1, D9 i): the price of a deadlock-free bound; small reads are not
  queued behind large ones until a larger claim has waited past the fairness threshold (D5).
- **Overflow refusals under contention** (D9 ii): a read wider than its claim fails at once only when the pool is full;
  the claim coefficients are chosen from measured shapes to make this rare, and an idle instance always grants it.
- **Conservative estimates** (SQL text at 2 bytes/char, about 2x Latin-1 reality) admit fewer concurrent text-heavy
  reads than the heap could hold; kept for consistency with HEL-1963.
- **Waiting before a JDBC read** holds no connection (the claim precedes the connection for a standalone read, and the
  group claim precedes every root for a run).
- **Run walks** remain per-run, not per-instance (D8 residual; follow-up triage at Delivery).
