## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `1198c2f3937ed562724b4fac613fdee0dc4119b3`. Review base resolved live with `resolve-review-base.sh` (exit 0): `1c0faea99256b358fc9abff0b34faad441dd9b58` (origin/main, HEL-1983). The branch diff is 48 files. The production files are `SqlConnectorDriver.scala`, `SqlPooledAccess.scala`, `SqlReadCaps.scala` (new), `SqlRowReader.scala` (new) and `SourceReadLimits.scala`, plus CLAUDE.md. The rest is tests and openspec. The worktree has one uncommitted edit: the evaluator's merged-head addendum in `evaluation-2.md`.

Evidence persisted under `/home/matt/Development/helio/.concertino/runs/HEL-1963/evidence/.concertino/scratch/HEL-1963/skeptic-final-1/`:
- `gate-connectors.out`
- `gate-sources-engine.out`
- `mut-perrow-noabort.out`
- `mut-perrow-noabort-rerun.out`

### What I verified (with evidence)

**Gates (fresh runs at HEAD, lane DB `helio_hel1963`, `nice -n 19 sbt -J-Xmx3g`)**
- `testOnly com.helio.domain.connectors.*` plus `SqlReadLimitMessagesSpec`, `SqlSourceReadLimitEngineSpec` and `SourceReadLimitsSpec`: 944 passed, 0 failed, 2 canceled. The 2 canceled are the two gated `SqlReadHeapSpec` measurements. Exit 0. This matches the evaluator's addendum.
- `testOnly com.helio.services.sources.* com.helio.domain.engine.*`: 2445 passed, 0 failed, 3 canceled. Exit 0.
- `npm run check:scala-quality` exits 0 (clean, soft warnings only). `npm run check:openspec` exits 0.

**AC1: per-read heap budget of 192 MB, bytes capped or a curated refusal, never an OOM. Met.**
- PostgreSQL:
  - `maxResultBuffer` is set from `SqlFetchBufferBytes` (32 MiB) at `SqlConnectorDriver.scala:98-99`.
  - The fetch size is `SqlFetchRows` (500), set at `SqlRowReader.scala:57`.
- MySQL:
  - `maxAllowedPacket` is set from `SqlMaxRowBytes` (8 MiB) at `SqlConnectorDriver.scala:101-103`.
  - Row-by-row streaming uses `Integer.MIN_VALUE`.
- The running estimate is checked before the row is appended (`SqlRowReader.scala:103-109`). The limit is `estimate + reserve > budgetBytes`, with `SqlReadBudgetBytes = 192 * MiB` (`SourceReadLimits.scala:425-426`).
- The three curated messages carry no value, query text or driver text (`SourceReadLimits.scala:442-459`).
- `fetchPooled` names the source through `SourceReadLimits.forSource` (`SqlConnectorDriver.scala:291-296`). The engine's SQL arm passes the failed future through unchanged (`InProcessPipelineEngine.scala:837-838`), and `SqlSourceReadLimitEngineSpec` pins that through the real engine.
- Measured AFTER (`evidence/after-heap*.txt`): W1, the 1.6 GB worst case, is refused at a 117.7 MB peak (95.3 MB on the re-run after the move). It was an OOM at 2,702 MB BEFORE. Every W shape is refused at or below 192 MB. W3, a 100 MiB value, grows the heap by 0.1 MB.

**AC2: worst case measured before and after in HEL-1012's format. Met.**
- `measurements.md` follows HEL-1012's method: double GC, an after-GC sampler, MB = 1,048,576, and both row-loop and full-path peaks.
- It has a BEFORE/AFTER table for W1-W6, R1-R8, B1/B1-over and B2/B2-over. The raw reports are committed under `evidence/`.
- I checked the W rows against `evidence/after-heap.txt` and the after-move re-run figures against `after-heap-after-move-to-SourceReadLimits.txt`.

**AC3: realistic shapes keep working, with the shapes stated. Met.**
- R1-R8 are stated in `measurements.md`. Each is asserted against a SHA-256 digest literal recorded on main's path (`SqlReadShapesSpec`), and all 8 pass in my run.
- The W6 trade-off is named plainly: 500 rows of 70 KiB are refused by the per-batch limit.

**Design stop rules**
- **D2 latency:** through the 10 ms proxy, AFTER minus BEFORE is 0.49 s (R1) and 0.47 s (R2), under the 1.0 s limit. Source: `evidence/before-timing.txt` and `after-timing.txt`.
- **D2a deadline:**
  - One deadline is armed per read (`SqlRowReader.scala:46-49`), aborted through a CAS from RUNNING to TIMED_OUT.
  - The finish does its own CAS, and if it loses the read reports the deadline (`:60`).
  - The per-row check also moves RUNNING to TIMED_OUT (`:104-107`).
  - In the catch, the mapped `SqlReadDeadlineException` is a new instance, so `abort()` runs before the `finally` closes the result (`:62-67`). An `AtomicBoolean` makes sure the connection is aborted only once.
  - MariaDB transcript (`probe-1.3`): a row stalled mid-stream ran 15.0 s with the per-row check alone and 2.0 s with the timer abort; cleanup took 0 ms.
- **D3 MySQL:** a 20 MiB value is refused with `PacketTooBigException` with 0.0 MB heap growth, against a server `max_allowed_packet` of 64 MiB. A 7 MiB value reads normally. Cleanup takes 0-1 ms after the refusal and after an early stop. No stop rule tripped.
- **D4 fit:** I recomputed both conditions for every row of the fit table and they hold. The binding cases are R1 (50.0 >= 1.10 x 44.7 = 49.2) and B2 (154.5 >= 145.6). Condition 2 holds everywhere.
- **D6 shapes:** every R shape, B1 and B2 is admitted. B1-over, B2-over and every W shape are refused at or below 192 MB. The largest AFTER peak is 132.5 MB (B2).

**skeptic-design-6's three additions**
1. **The scheduled abort is proven on its own. Met.**
   - Specs:
     - `SqlReadLimitSpec.scala:137,147-153`: embedded PostgreSQL; row 501 sleeps 15 s, the fetch size is 500 and the deadline 2 s. The spec asserts 1.5-5.0 s and `isClosed`.
     - `SqlRowReaderSpec.scala:118-127`: a fake whose fetch blocks on a latch.
   - Mutations (`evidence/mutations-2.2-run.txt`):
     - "Drop the scheduled abort, keep the per-row check" turns the three stalled-fetch specs red.
     - "Drop the per-row check" turns the steady slow-stream spec red (`SqlRowReaderSpec.scala:107-116`).
   - Caveat: that mutation run predates the move into `SourceReadLimits`. The `fetchPooled` sed still matches the pre-move `s"""Source ..."""` text. `git diff 59bbfa901 HEAD -- SqlRowReader.scala` shows only renamed constant references, so the mutated logic is identical.
2. **Every deadline exit goes through RUNNING to TIMED_OUT and abort-before-close. The code is correct, but the CI order test does not pin the per-row exit. NOT met.**
   - The only per-row order assertion is `SqlRowReaderSpec.scala:115`. In that spec the reader sleeps 20 ms inside each `next()`, so the scheduled timer fires first, wins the CAS and records the `abort` event. The per-row check then loses the CAS and throws.
   - I applied the mutation "a deadline exit never aborts on the reader thread" in a detached scratch worktree: `SqlRowReader.scala:65-66` replaced by `if (mapped.isInstanceOf[SqlReadLimitException]) abort()`.
   - All 26 tests of `SqlRowReaderSpec` and `SqlReadLimitSpec` still pass (`mut-perrow-noabort.out`). A re-run of `SqlRowReaderSpec` gave the same result, 14 of 14 passing (`mut-perrow-noabort-rerun.out`). The result is stable.
   - In production that mutation leaves no abort at all whenever the per-row check wins the CAS. The timer's CAS then fails, so it does not abort either, and the `finally` calls `rs.close()`. On Connector/J that drains the rest of the stream: exactly round 6's finding 2.
   - The per-row check winning is not exotic. `deadlineAt` is computed before `schedule` is called (`:46-49`), so a reader working through already-buffered rows across the deadline instant reaches the check first. The design's D2a Tests ("a third spec pins the per-row exit path") is therefore not met by a test that can fail.
3. **A distinct `SqlReadDeadlineException`. Met.**
   - Defined at `SqlRowReader.scala:18`. It is not a `SqlReadLimitException`.
   - `poisonsConnection` recognises it (`SqlPooledAccess.scala:87-89`).
   - `failureMessage` maps it to "SQL execution failed" (`SqlConnectorDriver.scala:237-239`).
   - `fetchPooled` returns it as a `Left` (`:295`, `case Left(e)`). Only `SqlReadLimitException` becomes a failed `SourceReadLimitException`.
   - Pinned by `SqlReadLimitSpec.scala:155-158` and `:127-131`, and by `SqlRowReaderSpec.scala:129-134`. The `fetchPooled-deadline-as-limit-exception` and `deadline-as-limit` mutations turn them red.

**Other checks**
- **C12 ordering:**
  - Red commit `70d426eef` precedes the implementation commit `6b3c75399`.
  - Its production scaffolding changes no behaviour: `SqlRowReader` is the old loop moved verbatim with `setQueryTimeout(30)`; `caps` is threaded through but ignored; there are no new properties; and `poisonsConnection` only changes visibility.
  - The red run shows 24 failures. The 12 passing specs are labelled as guards.
- **Scope:** `git diff --name-only BASE...HEAD` contains none of `DataSourceService`, `SourceService`, `ContentSourceSupport`, `services/pipelines/*`, `InProcessPipelineEngine`, `PipelineRunExecutor`, `PipelineRunSucceededWrites`, or the workspace and insight services (the grep exits 1).
- **File length:** every changed or new Scala file is at or below 353 lines (`SqlConnectorDriver.scala` 353, `SourceReadLimits.scala` 205, the largest test 160).
- **Literals:** a grep of `connectors/Sql*.scala` for 500, 30, 32L, 8L or 192 finds no code literal for these limits. Every limit is in `SourceReadLimits`. One stale doc remains: the scaladoc at `SqlConnectorDriver.scala:170` still says "Query timeout is set to 30 seconds" (note below).
- **CLAUDE.md:** the "Per-source read limits" text matches the code: the constants and values, the fetch limit being per batch, the W6 example, the check before append, the deadline as abort plus per-row check, abort before close and the pool discard, named on run, dry run and sample but unnamed on refresh, preview, infer and create, the generic deadline message, and the per-instance residual.
- **Judgment calls the evaluator accepted:**
  - **`SqlBytesPerChar` = 2: I agree.** Every measured shape is Latin-1, so the measurements cannot tell 1 from 2. A value of 1 would under-price non-Latin-1 text by half. Even at 2 bytes per char a B1-sized read stays under budget: about 156 MB against an estimate plus reserve of 189.4.
  - **The "budget after append" mutation is unproven: I agree that no behaviour can observe it.** The row object is live in both orders and is discarded on the throw.
  - **B2 is not measured on MySQL: acceptable as a stated residual.** The `JsValue` construction is the same, B1 on MariaDB tracked PostgreSQL (79.6 vs 78.1 MB), and the smaller 8 MiB reserve only admits about 6 % more estimate.

### Verdict: REFUTE

### Change Requests

1. **Pin the per-row deadline exit's own abort with a test that can fail.** (`SqlRowReaderSpec.scala:107-116`; design D2a Tests, round-6 CR 2)
   - The current spec passes with the per-row path's abort removed, because the scheduled timer has already aborted. Evidence: `mut-perrow-noabort.out` and `mut-perrow-noabort-rerun.out`.
   - Add a spec in which the timer cannot abort first, and assert that `abort` happens before `rs.close` on the per-row path. Any of these works:
     - (a) The fake records `Thread.currentThread.getName` on `abort`. Hold the single `sql-read-deadline` thread busy with a preceding read whose fake `abort` blocks on a latch, then run a fast buffered read past its deadline and assert an `abort` from the reader thread before `rs.close`.
     - (b) Add a test-only seam that leaves the read without a scheduled task, and assert the same thing.
     - (c) Any other construction in which only the per-row path can abort.
   - Commit the mutation run, in the same format as `mutations-2.2-run.txt`, showing the new spec goes red under exactly this mutation (`SqlRowReader.scala:65-66` replaced by `if (mapped.isInstanceOf[SqlReadLimitException]) abort()`) and green without it.
   - No production change is required unless the test exposes one.

### Non-blocking notes

- **A non-limit failure mid-stream on MySQL can still drain without a deadline.** `finally` cancels the timer (`SqlRowReader.scala:69`) before `rs.close()` (`:70`), and the catch aborts only on a limit or a deadline. A client-side failure mid-stream, for example Connector/J `getLong` on a `BIGINT UNSIGNED` value above `Long.MaxValue`, is a plain `SQLDataException`. So a Connector/J streaming `close()` would drain the remaining rows (at most `maxRows`) with no time bound. BEFORE, the whole result arrived under the 30 s query timeout.
  - This comes from code reading only. I did not reproduce it on MariaDB, and the design's rule covers only "any refusal or deadline".
  - Moving `task.cancel(false)` after the two closes would let the existing timer bound such a drain. The state stays RUNNING on a generic failure and is FINISHED on success, so the timer would abort only the former.
- **The `sql-read-deadline` thread is shared by the whole JVM, and it runs `conn.abort` directly.** One abort that blocks (round 6 noted TLS `SSLSocket.close()` was not probed) would delay every other read's deadline. The per-row check is then the only backstop, which is another reason CR 1 matters.
- **Stale docs and minor test gaps:**
  - The scaladoc at `SqlConnectorDriver.scala:170` still says "Query timeout is set to 30 seconds".
  - The "provisional sizes" wording remains in `SqlReadShapesSpec`.
  - The new suites have no rows in `test-suite-weights.tsv`. They get the median weight (`TestShards.scala:60-66`), which is harmless.
- **CLAUDE.md points at `openspec/changes/bound-sql-read-memory/measurements.md`.** The archive step at Delivery moves that directory, so update the pointer to the archived path when archiving, as the HEL-1012 reference already does.

### Gate-defect check (CON-160)

No report I read says its evidence mtimes are unsound, and no conclusion here rests on mtime ordering. The evidence is gate transcripts, a stable mutation result I ran twice, and line numbers at a pinned HEAD.
