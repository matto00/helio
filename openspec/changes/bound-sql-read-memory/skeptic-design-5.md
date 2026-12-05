## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63. The planning artifacts are untracked in the change dir.
My probe and listings are in the main checkout's `.concertino/scratch/HEL-1963/skeptic5/` (`TimeoutProbe.java`,
`timeout-probe.txt`, `rs5.txt`, `st5.txt`). They ran against the lane DB `helio_hel1963` with pgjdbc 42.7.13 from the
coursier cache.

### Round-4 change request: status

| Item | Status |
|------|--------|
| CR 1 (a) admitted non-uniform shapes | Addressed. D6 adds R6 (growing width, 6-12 KiB), R7 (round 4's narrow-then-wide `skew2` table) and R8 (2,000 rows x 32 KiB). Task 5.1 requires them admitted with unchanged digests. |
| CR 1 (b) re-choose the batch mechanism | Addressed. Adaptive fetch is dropped. D2 uses a fixed `SqlFetchRows = 500`, and task 1.2 asserts `adaptiveFetch` is off. |
| CR 1 (c) trade-off text and the 1.2 obligation | Addressed. D2 states one refusal rule. Task 1.2 records the per-batch counter against the limit for R6, R7 and W6. |

I checked the arithmetic myself. 32 MiB / 500 = 67,108 B, which matches "about 64 KiB" as the average-width threshold.
The largest R6 batch is 500 x 12 KiB = 6 MiB. R7's first batch is 100 x 100 B + 400 x 8 KiB, about 3.2 MiB. R8 is
16 MiB per batch. All three are well under 32 MiB. W6 is 500 x 70 KiB = 35.8 MB, which is over 33.55 MB, so it is
refused on batch 1 as claimed. Round 4's batch traces already showed the counter is per batch: refusals reported
`Received: ~33.5M` on later batches of much larger results. With a fixed size, a batch's bytes do not depend on earlier
rows, so the round-4 defect cannot recur. Cost: 50 Execute round trips at 25,000 rows, 0.5 s at 10 ms, inside the 1.0 s
STOP. **Round 4's CR is resolved.**

### What I verified afresh (with evidence)

- The choke point, the `setQueryTimeout(30)`/`setMaxRows` pair, `getString` materialisation and the engine's SQL arm
  (`InProcessPipelineEngine.scala:836-843`, whose `flatMap` passes a failed future through) match D-Context against
  `SqlConnectorDriver.scala:184-235` at HEAD.
- `SqlReadOnlyTxn.begin` turns autocommit off before the query, so a portal fetch is possible.
- **New finding: the 30 s query timeout stops bounding the read once a fetch size is set.**
  - Bytecode (`st5.txt`, `rs5.txt`): `PgStatement.executeInternal` calls `startTimer` and `killTimerTask` around the
    execute (`st5.txt:905, 921, 925`). `PgResultSet` has no timer at all; its `next()` → `fetch` runs with no
    cancel task.
  - Live probe (`timeout-probe.txt`). Query: 6,000 rows, about 1 ms of server work per row, evaluated lazily per
    portal fetch. `setQueryTimeout(2)`, autocommit off, read-only, `maxResultBuffer` 32 MiB:
    - `fetch=0` (today's code): cancelled at 2.01 s, SQLSTATE `57014`;
    - `fetch=500` (D2): `executeQuery` returned after 1.02 s, then the read COMPLETED all 6,000 rows in 12.21 s,
      six times the timeout.
  - Nothing else bounds the read. `SqlConnectorDriver`/`SqlConnectionPool` set no `socketTimeout`/`setNetworkTimeout`,
    and `SqlReadOnlyTxn` sets no `statement_timeout` (grep of `Sql*.scala`). The engine awaits `fetchPooled` with no
    deadline (`:837`).
  - On MySQL the same applies: with `Integer.MIN_VALUE` streaming, Connector/J reads rows after `executeQuery` has
    returned and its cancel task has been cleared. This is inference from the driver design; I did not probe MariaDB.
  - Consequence: a query that today fails at 30 s (a slow view, a lateral join, a function per row, a stalled server
    mid-result) would run with no time bound. It would hold a blocking thread and a pooled connection for the whole
    read. A real run would keep counting against `PIPELINE_RUN_MAX_CONCURRENT`, and its heartbeat would keep it from
    being reaped, so a user could pin their run slots indefinitely.
  - The design lists "changing the 30 s query timeout" as a Non-Goal and never mentions this. D2's cost model and the
    delaying-proxy STOP rule measure only added latency, not a lost bound, so no task or gate would notice.
- I found no other new defect. D3's abort-first cleanup, D4's fit conditions and the provisional/authoritative split,
  D5's mapping and connection poisoning, and the D8 sequencing are unchanged from round 4, where they were checked.
  No TODO, TBD or deferred decision remains. The spec delta covers AC1-AC3.

### Verdict: REFUTE

### Change Requests

1. **Keep a whole-read time bound after switching to cursor/streaming fetch.** (D2, D3, Non-Goals, tasks 1.2, 2.1, 3.2)
   - Measured above: with `setFetchSize(500)`, pgjdbc's `setQueryTimeout(30)` covers only `executeQuery` (the first
     batch). Every later `rs.next()` fetch runs with no timeout. Today the 30 s covers the whole read.
   - Required (a): **state it in D2/D3 and choose a mechanism that keeps a 30 s bound on the whole read, on both
     dialects.** For example, the row reader arms one cancel at read start (a scheduled `stmt.cancel()`, or
     `conn.abort` after the deadline) and cancels it in `finally`. Or the row loop checks a deadline between batches
     and also sets `conn.setNetworkTimeout` so a stalled socket cannot block forever. The constant belongs in
     `SqlReadLimits`/`SourceReadLimits`, not a call-site literal. The refusal reaches the caller as today's timeout
     failure, or as a curated message if the executor chooses one, and the design names which.
   - Required (b): **a red test** against embedded PostgreSQL with an injected short timeout. Use a lazily evaluated
     slow query whose every 500-row batch finishes inside the timeout but whose total does not, e.g.
     `select g, (select 1 from pg_sleep(0.001 + g * 0)) from generate_series(1, 6000) g`. Assert that the read fails at
     roughly the timeout and does not complete. Add the mutation "drop the whole-read deadline" to task 2.2. For MySQL,
     add the same check to task 1.3's MariaDB transcript, with a STOP if the bound does not hold.
   - Required (c): **the connection after a deadline refusal** follows D5: aborted and not reused, the same as the
     other refusals.

### Non-blocking notes

- D2 says "every Execute carries limit 500 until the last". With `setMaxRows(n)`, pgjdbc sends
  `min(500, n - fetched)`, so for a cap that is not a multiple of 500 the last Execute is smaller. The task wording
  already allows for this.
- This is the last round in the budget. CR 1 is a contained addition (one deadline in the new `SqlRowReader`, one red
  test, one transcript line). It does not reopen any earlier decision.

### Gate-defect check (CON-160)

No report I read discloses unsound evidence mtimes, and nothing here rests on mtime ordering. The evidence is
bytecode listings and a live probe transcript with its own timings.
