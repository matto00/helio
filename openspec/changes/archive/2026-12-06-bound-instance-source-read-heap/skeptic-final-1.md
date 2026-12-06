## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 790e434f668b4650f3c81f5ee9125da95600ccce. The live review base is 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6, resolved with `resolve-review-base.sh` (main/origin). The change is backend only, so the UI review is N/A.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Gates, re-run by me on the lane DB** (`nice -n 19 sbt -J-Xmx3g`, sequential shards):
  - every HEL-1987 spec (`SourceRows*` across connectors, engine, services and services.sources, plus `SqlRowReaderSpec`): 76 passed, 0 failed, 7 canceled (the gated measurement specs);
  - the existing read-limit suites (`DefaultRead*`, `LargeReadGate*`, `SqlRead*`, `RowCap*`, `SourceReadLimit*`, `SourceReadRefusalSpec`, `ProposalReadLimitStatusSpec`, `InProcessExecutionBackend*`, `DraftPreview*`): 114 passed, 0 failed;
  - `services.sources.*` plus the Join, Union and Lookup step suites: 555 passed, 0 failed;
  - every shard printed `hel1468-guard failed=0`;
  - `npm run check:scala-quality`: clean.
- **File length:** I counted every backend file this change creates or grows. The largest is `RestApiConnectorDriver.scala` (381 lines, was 369), then `SqlConnectorDriver.scala` (377, was 354). `SourceRowsPool.scala` is new at 251. No file passes 400.
- **AC1-AC3 (bound and measurements):**
  - I read `SourceReadLimits` (pool 352 MB, SQL claim 7271 B/row, REST claim 8 KiB/row, the `restRowBytes`/`csvClaimBytes` coefficients) against D12, and the evidence files `kept-before.txt`, `concurrent-and-scaled-before.txt`, `after-concurrent-scaled-h.txt`, `fit-output.txt`, `after-cycle2/3/4*` and the `red-*` files.
  - The stated bound is 256 + 384 + 122 + 352 = 1,114 MB of 1,536, beside the 192 MB draft preview.
  - The BEFORE peaks are 528/470/616 MB at 3 GiB. The scaled BEFORE runs at `-Xmx400m` ended in OOM three of three. The scaled AFTER runs had no OOM and refused busy within 0.3-0.9 s.
  - The AC wording excludes run walks. The pre-read raw input, the PDF extraction and the sample's 25,000-to-1,000 cut are stated as residuals.
  - I accept AC1-AC3 as measured.
- **Code read in full:** `SourceRowsPool.scala`, the `WeightedReadPool` diff, `EnginePreReadOps`, `EngineSourceLoadOps`, `InProcessExecutionBackend`, `EngineTreeWalkOps`, and the SQL/REST driver, `SqlRowReader` and `TruncationSink` diffs.
  - C1 holds: the only waiting acquisition is `RowsHold.claim`, and growth goes through `tryGrow`.
  - Lock order is safe: hold.lock goes to pool.lock, and the pool completes its promises outside its lock.
  - Group order is deterministic: remote roots' `claimAndOpen` registers synchronously. Each join, union and lookup reads one secondary (`ctx.secondaryRows`, one call per step).
  - Background budgets are wired on Scheduled, AutoRun and both backfill sites. The busy message is in `isLimitError` and `isBusyError`. `SourceRowsSampleBusySpec` shows 503 + `Retry-After` + the curated body through a bound server between 9 and 20 s.
- **Red-first and mutation evidence:** the evidence files hold real test failures for D4a (cycle 2), the race and the wait bound (cycle 3), ruling C (cycle 4), D10, and mutations M1-M8, J1, S1, D1, F1, G1, P1, R1, B1 and B2. Specs 2.1 and 2.2 were only compile-red, but their behaviour is later pinned by mutations (M1-M3, G1). I accept this evidence, and did not re-run the mutations: I did not edit source.
- **Fairness, probed independently (not covered by any spec): DEFECT FOUND.**
  - I wrote a Java probe in lane scratch, compiled against this HEAD's freshly built classes, and ran it three times on `WeightedReadPool` directly and twice through `RowsHold.claim` at the ruled values (352 MB capacity, 1,000 ms fairness). It reproduced every time.
  - Evidence: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1987/evidence/.concertino/scratch/HEL-1987/skeptic/probe/fairness-leave-probe.txt` (probe source and output).
  - What it shows: a holder holds 200 MB. A 192 MB claim waits and ages. A 39 MB claim (a default-cap PostgreSQL read) arrives, fits the 152 MB free, and queues behind the aged claim as designed. The 192 MB claim then times out and leaves. **The 39 MB claim is never re-checked.** It stays queued with 152 MB free and is refused at its own bound (`Success(false)` after 6,005 ms, pool in use 200 of 352). A later claim of the same size is granted at once, so the stranded claim is starved by later arrivals: the opposite of fairness.
  - Root cause: `WeightedReadPool.acquire`'s `drop` (DefaultReadPools.scala:45) removes a timed-out or cancelled waiter without walking the queue. Only `release` (lines 56-74) walks it, and that walk stops at an aged waiter (line 65). So once an aged waiter leaves, nothing grants the waiters it blocked until some unrelated release happens.
  - This contradicts design D5 ("nothing queued after that waiter is granted until it is granted **or leaves**") and the spec scenario "...granted only after the large claim is granted or leaves".

### Verdict: REFUTE

### Change Requests

1. **Re-walk the queue when an aged waiter leaves** (`backend/src/main/scala/com/helio/domain/connectors/DefaultReadPools.scala:45`, and `release` at lines 56-74).
   - When fairness is on and a waiter is dropped by timeout or `Acquisition.cancel`, run the same grant walk `release` runs, with no weight freed.
   - Add a `SourceRowsPoolSpec` case with the injected clock: a holder, then an aged waiter that does not fit, then a small claim that fits and queues. Then the aged waiter (a) times out, and (b) is cancelled through `RowsHold.close()`. In both cases the small claim must be granted at once.
   - The case must be red on HEAD 790e434f6. My probe is the reproduction.
2. **Report and name the fairness busy-failure mode, as D12 required.**
   - D12 kept `SourceRowsFairnessMillis` at 1,000 ms "not ruled; reported in task 5", and D9 (iv) promised workload (i)'s "measured residual". `measurements.md` lists workload (i) as "Not measured".
   - Fairness creates a new busy failure for small reads that work today, and it is not among the five accepted modes. A request-bound small read that fits the free capacity is queued behind an aged large claim and refused at its 10 s bound if the large claim is not granted in time. The large claim can be a background run's 352 MB group claim, which waits up to 30 s, so every sample, preview and default-cap read on the instance can get 503 during that window.
   - Measure workload (i) (and this small-behind-aged case), state it in `measurements.md`, D9, the spec and the CLAUDE.md paragraph, and route it per AC4 for an owner ruling before shipping. Alternatively, show with evidence that it falls under an existing ruled mode. The current "serialisation of large reads" wording does not cover small reads.
3. **Make the CLAUDE.md read-limits paragraph accurate** (CLAUDE.md, "Per-source read limits" bullet, the HEL-1987 text).
   - (a) "Fairness: a claim that has waited past 1 s ... is served before later claims" is false on HEAD (see the probe). After CR1, it should also say that small claims queue behind an aged claim and may be refused busy at their bound (CR2).
   - (b) "A loader unit (... one standalone, secondary, sample, preview, refresh or infer load) takes ONE up-front claim" and "prices the kept rows of every source kind" read as covering REST preview and infer. Those go through `RestApiConnectorDriver.fetch(config, ctx)` and `inferSchema`, which take no rows claim, and `measurements.md` says they are "covered by the parse pools only". Say so.
   - (c) "Measured: `openspec/changes/bound-instance-source-read-heap/measurements.md`" will dangle after the archive step. Use the `openspec/changes/archive/<date>-bound-instance-source-read-heap/measurements.md` form the neighbouring citations use.
   - (d) In the SQL part of the bullet, "The 192 MB budget is per read; the per-instance bound is the rows pool below (HEL-1987)" points the wrong way: the rows-pool text comes before this sentence in the same bullet. Change "below" to "above".

### Non-blocking notes

- Task 2.6 is still partly undone (no separate REST-sample, dry-run, step-preview, SQL refresh/preview/infer or real-run-errorLog busy specs), and tasks 2.8 and 5.4 are unchecked. The classification is shared and pinned by `SourceRowsRefusalSpec` (mutation M4), so I accept it. The PR should state it.
- I agree with evaluation-4's wording note on the fifth-mode scenario ("never waits behind it" rather than "is never refused").
- `SqlRowReader.aborts` is an unbounded `newCachedThreadPool`. CLAUDE.md calls it "a small daemon pool". A pile of hanging aborts would grow threads without limit. This is theoretical, but name it accurately.
- The PR body must carry all five modes, plus CR2's sixth if ruled, and the D8 residuals: per-run walks, pre-read raw input with no concurrency limit, the PDF true-up, the sample cut, and HEL-1961's 30 s waits against Pekko's 20 s request timeout.
