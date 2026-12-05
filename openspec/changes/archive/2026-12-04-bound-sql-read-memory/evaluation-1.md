## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `6e487baf1ddf2ab1a37ffd18d0396d2315827cbf`. The review base was resolved live with `resolve-review-base.sh` (exit 0): `bbf7e3311` (current main, which includes HEL-1961 `a77d08e0f`).
Backend-only change. No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file is touched.

### Phase 1: Spec Review — PASS

- **AC1 (heap stays within a stated budget, curated refusal, no OOM):** met. pgjdbc `maxResultBuffer` (32 MiB per batch) and a fixed fetch of 500 rows are in place (`SqlConnectorDriver.scala:98-99`, `SqlRowReader.scala:320`). MySQL uses `maxAllowedPacket` 8 MiB with streaming (`SqlConnectorDriver.scala:102-103`). The running estimate is checked before the row is appended (`SqlRowReader.scala:366-367`). There are three curated, value-free messages (`SourceReadLimits.scala` HEL-1963 block).
- **AC2 (worst case measured before and after, in HEL-1012's format):** met. BEFORE: W1 ran out of memory at 2,702 MB in the 3 GiB fork, and W4 failed after 3,043 MB. AFTER: every W shape is refused at 117.7 MB or less (`evidence/after-heap.txt`). One table accuracy issue is listed under Change Requests.
- **AC3 (realistic shapes keep working, shapes stated):** met. R1-R8 are admitted, and their digests are equal to the BEFORE digests in `evidence/before-heap.txt`. The W6 trade-off (500 x 70 KiB refused) is named plainly in measurements.md and CLAUDE.md.
- **Tasks:** all are marked done and match the diff. `SqlReadLimits.scala` was deleted in 4.2: `git grep SqlReadLimits` finds no hit under `backend/src`.
- **Scope / C8:** `git diff bbf7e3311...HEAD --stat` lists only `connectors/Sql*`, `SourceReadLimits.scala`, CLAUDE.md, new tests and the change dir. The diff does not touch `DataSourceService.scala`, `SourceService.scala`, `ContentSourceSupport.scala`, `services/pipelines/*`, `InProcessPipelineEngine`, `PipelineRunExecutor`, `PipelineRunSucceededWrites`, or any workspace or insight service. The merge commit `3a00a58a8` brings in only main's changes: the base...HEAD diff has nothing beyond the branch files.
- **C9 (file size):** `SqlConnectorDriver.scala` is 353 lines (was 346), `SqlRowReader.scala` 133, `SourceReadLimits.scala` 205. Every new test file is 159 lines or fewer.
- **C6 red-first, verified:** in `70d426eef`, the diff of `SqlConnectorDriver`/`SqlRowReader`/`SqlPooledAccess` against its parent shows the following:
  - `caps` is threaded through but never read: `connectionProperties` takes `caps` and sets nothing from it.
  - `SqlRowReader.read` is main's loop verbatim: `setQueryTimeout(30)`, no fetch size, no estimate, no deadline.
  - `poisonsConnection` changed only its visibility.

  So the scaffolding enforced nothing. The red run has 24 failures and 12 passes, and the 12 passes are the labelled guards (R1-R8, B1/B2 admitted, plain 08S01, dropped connection, the 40-iteration race). The counts add up. The red commit comes before the implementation `6b3c75399`.
- **CLAUDE.md "Per-source read limits":** matches shipped behaviour and names the same constants and values as `SourceReadLimits`: 500 rows, 32 MiB per batch, 8 MiB per row, 192 MB, 30 s timer abort plus per-row check, abort before close, named for runs, dry runs and sample, unnamed elsewhere, deadline = "SQL execution failed", and the per-instance residual.
- **Spec delta** `specs/source-read-limits/spec.md` (ADDED only) matches the implementation.
- **CONSTRAINTS C1-C10:** honoured in the diff. On C2, the executor self-reported one compound python in-place edit. It is a process breach, not a code defect, and it left no trace in the reviewed diff. It is recorded here for the orchestrator.

### Phase 2: Code Review — FAIL

**Gates (fresh, run by the evaluator in WORKTREE_PATH, lane DB `helio_hel1963`, `nice -n 19 sbt -J-Xmx3g`):**
- `testOnly com.helio.domain.connectors.*`: 922 passed, 0 failed, 2 canceled. The 2 canceled are the `SqlReadHeapSpec` heap and timing measurements, gated by `HELIO_SQL_HEAP_EVIDENCE_PATH`.
- `testOnly` of `SqlReadLimitMessagesSpec`, `SqlSourceReadLimitEngineSpec`, `SourceReadLimitsSpec`, `InProcessPipelineEngine*`, `DefaultReadRunLimitsSpec`, `PipelineRunServicePersistedTruncationSpec`, `PipelineRunServiceSpec` and `com.helio.api.routes.sources.*`: 545 passed, 0 failed.
- `testOnly com.helio.services.sources.*`: 463 passed, 0 failed, 3 canceled (gated, pre-existing).
- `npm run check:scala-quality`, `check:openspec`, `check:spec-structure`, `format:check`, `check:test-temp-dir-hygiene`, `check:no-credential-leak` and `check:repo-integrity`: all exit 0.
- No frontend file changed, so no jest or frontend build was needed.

**skeptic-design-6's three mandatory additions, each verified:**
1. **The scheduled abort is proven on its own, with split mutations.**
   - Fake spec: `SqlRowReaderSpec.scala:113-121`. Row 3 blocks on `abortLatch` until the abort. It asserts 0.9-5.0 s and exactly one abort.
   - Real PostgreSQL spec: `SqlReadLimitSpec.scala:143-149`. Row 501 sleeps 15 s, fetch 500, 2 s deadline, and the spec asserts under 5 s.
   - `evidence/mutations-2.2-run.txt`: `no-scheduled-abort` turns 3 specs red, including both stalled-fetch specs. `no-per-row-check` turns 1 red, the steady-stream spec `SqlRowReaderSpec.scala:102-111`, whose `failOnClosed = false` models the rows pgjdbc already buffered.
   - The mutations are genuinely split: each is caught by a different spec.
2. **One TIMED_OUT path, abort before close.**
   - The per-row check does `state.compareAndSet(Running, TimedOut)` and then throws (`SqlRowReader.scala:368-371`). The catch sees `state == TimedOut`, `classify` returns a new `SqlReadDeadlineException`, so `mapped ne t` and `abort()` runs (`:326-330`) before the `finally` closes `rs`/`stmt` (`:332-336`).
   - The timer path aborts inside the CAS-guarded task (`:311`).
   - CI-checkable order test: `SqlRowReaderSpec.scala:110` asserts that `abort` comes before `rs.close` on the per-row path.
   - The mutation `close-before-abort` turns 3 order specs red.
3. **A distinct `SqlReadDeadlineException`, with the mapping pinned by tests.**
   - The class is at `SqlRowReader.scala:282`.
   - `poisonsConnection` recognises it (`SqlPooledAccess.scala:229`, test `SqlReadLimitSpec.scala:131-135`).
   - `failureMessage` maps it to "SQL execution failed" (`SqlConnectorDriver.scala:237-239`).
   - `fetchPooled` sends it to `Left(failureMessage(e))`, never to `SourceReadLimitException` (`SqlConnectorDriver.scala:211`). The test is `SqlReadLimitSpec.scala:151-154`.
   - The mutations `deadline-as-limit` (7 red) and `fetchPooled-deadline-as-limit-exception` (1 red) are both caught.

**Measurement stop rules (D2, D3, D6, D2a, D4), checked against the raw evidence files:**
- **D2 latency:** BEFORE 0.16/0.21 s and AFTER 0.65/0.68 s at 10 ms (`before-timing.txt`, `after-timing.txt`), so +0.49 s and +0.47 s. That is under the 1.0 s STOP threshold.
- **D3 MySQL** (`probe-1.3-mariadb-connectorj.txt`):
  - A 20 MiB value is refused with `PacketTooBigException` in 57 ms with 0.0 MB growth, against a server set to 64 MiB.
  - A 7 MiB value reads normally.
  - Cleanup after the refusal and after an early stop at row 100 takes 0-1 ms with 0.0 MB growth. The limits are 2 s and 16 MiB.
  - B1 on MySQL is admitted at 79.6 MB, and the over variant (3,600 chars, sized for the 8 MiB reserve) is refused (`after-mysql-b1.txt`).
- **D2a:** on MariaDB, a stall at row 101 ends at 2.0 s with the timer, against 15.0 s with the per-row check only. On PostgreSQL the CI spec above covers it.
- **D6** (`after-heap.txt` and `after-heap-after-move-to-SourceReadLimits.txt`):
  - R1-R8 digests are unchanged.
  - B1 is admitted at 78.1 MB and B2 at 132.5 MB, both at or below 192 MB.
  - The B1-over and B2-over variants are refused.
  - W1-W6 are all refused, the largest at 117.7 MB.
  - W3 grows the heap by 0.1 MB for a 100 MiB value.
- **D4:** I recomputed both fit conditions for every admitted shape from the table, and both hold. Condition 1 is tightest on R1 (50.0 >= 48.95) and B2 (154.5 >= 145.6). Condition 2 holds with a wide margin everywhere.

**Rulings on the executor-flagged judgment calls:**
- **`SqlBytesPerChar` left at 2, 1 not tried: accepted.** D4's "smallest first" choice is made among values that satisfy the conditions on the measured shapes. Every measured shape is Latin-1, so those shapes cannot tell 1 from 2. A value of 1 would under-price any non-Latin-1 text by about 2x, and that breaks goal (2) and the design's own stated risk mitigation ("the estimate errs high (UTF-16 for every char)"). measurements.md records the deviation honestly. No change is required.
- **"Check the budget after appending" recorded as unproven: accepted.** With no instrumented heap probe the refusal row and the outcome are identical either way. The overshoot is one row, which D2/D3 bound. Recording it as unproven, not claimed, is the right call.
- **B2 not measured on MySQL: accepted.** D4 requires only one B1-sized MySQL read plus its over variant, and both were measured. B2's numeric cost comes from the same JsValue construction, which is measured on PostgreSQL.
- **Compound python in-place edit:** a C2 process breach, recorded above. It does not change the verdict.
- **Gated heap specs canceled in CI: accepted.** D6 explicitly gates heap and W BEFORE runs behind an env flag. The behavioural half (digests, B1/B2 admitted, over variants refused, W2 and W6 refused) runs ungated in `SqlReadShapesSpec`.

**Issues found:**
- **[mechanical] CONTRIBUTING.md "Imports & Qualifiers": inline fully-qualified names in new test code.** Only the second item is a clear single-name case where an `import` at the top would do. `check:scala-quality` does not catch these prefixes, but the written rule binds.
  - `backend/src/test/scala/com/helio/domain/connectors/SqlRowReaderSpec.scala:93`: `new com.mysql.cj.jdbc.exceptions.PacketTooBigException(...)`
  - `backend/src/test/scala/com/helio/domain/connectors/SqlRowReaderSpec.scala:94`: `new com.mysql.cj.exceptions.CJPacketTooBigException(...)`
  - `backend/src/test/scala/com/helio/domain/connectors/SqlReadLimitSpec.scala:34`: `(String, java.net.InetAddress) => Boolean`
- **[evidence accuracy] measurements.md cites numbers from the wrong evidence file.** The table claims `evidence/after-heap.txt` as its AFTER source. Its W rows and two D4-fit estimates come instead from `evidence/after-heap-fit-iteration-number190.txt`, which is the abandoned `SqlNumberBytes = 190` iteration:
  - W1 119.3 (after-heap.txt: 117.7)
  - W2 77.3 (64.1)
  - W4 0.1 (32.1)
  - W5 72.7 (72.1)
  - W6 16.7 (14.7)
  - D4 table R3 est 67.3 (67.5); R5 est 112.2 (112.4)

  No stop-rule outcome changes: every W shape is still refused at or below 192 MB, and both D4 conditions still hold. But the authoritative table must match the file it cites.
- **[evidence gap] The finish-vs-deadline mutation has no recorded red run.** `mutations-2.2-notes.txt` says the deterministic spec (`SqlRowReaderSpec.scala:131-137`) catches it ("run: report a deadline, not a success ..."). The only committed run, `mutations-2.2-run.txt`, ends with `MUTATION finish-vs-deadline-no-cas: 0 failing test(s)`. By reading the code, the spec would go red: the final `next()` exits the loop with no per-row check, so `state.set(Finished)` returns the rows. Still, the claimed run is not in evidence.

Everything else is clean:
- DRY: the row loop is moved, not copied.
- No untyped escape hatches.
- Errors are handled at the driver boundary; failures are not swallowed: `executeRaw`'s `Try(conn.close())` only tolerates closing an aborted connection.
- No dead code, and no leftover TODO or FIXME.
- The behaviour-preserving parts hold: the column typing is unchanged, and R digests are identical.

### Phase 3: UI Review — N/A

No UI-affecting file changed. Every trigger path is untouched: `frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`.

### Overall: FAIL

### Change Requests

1. `backend/src/test/scala/com/helio/domain/connectors/SqlRowReaderSpec.scala:93-94`: replace the inline `com.mysql.cj.jdbc.exceptions.PacketTooBigException` and `com.mysql.cj.exceptions.CJPacketTooBigException` with top-of-file imports (`import com.mysql.cj.jdbc.exceptions.PacketTooBigException` and `import com.mysql.cj.exceptions.CJPacketTooBigException`) and use the bare names.
2. `backend/src/test/scala/com/helio/domain/connectors/SqlReadLimitSpec.scala:34`: add `import java.net.InetAddress` at the top (next to `import java.sql.Connection`) and write `(String, InetAddress) => Boolean`.
3. `openspec/changes/bound-sql-read-memory/measurements.md`: take the AFTER values in the "Shapes" table's W rows (W1, W2, W4, W5, W6) and in the D4 fit table's R3/R5 `est MB` from `evidence/after-heap.txt`, the file the doc cites. Otherwise, explicitly cite the iteration file per row and say why. Re-state "119.3 max, W1" in the decision-rule bullets to match.
4. `openspec/changes/bound-sql-read-memory/evidence/`: re-run the `finish-vs-deadline-no-cas` mutation against the current `SqlRowReaderSpec` (with the deterministic spec) and commit its output. Append it to `mutations-2.2-run.txt` or put it in a new `.txt`, and show the deterministic spec failing. The notes' claim then rests on a recorded run.

### Non-blocking Suggestions

- `SqlRowReader.scala:332-333`: in the `finally`, attempt `state.compareAndSet(Running, Finished)` before `task.cancel(false)`. A timer firing between a non-deadline failure (for example, a syntax error) and the cancel would then not abort the connection. Today that race is harmless: the original error is kept and the pool's reset fails, so the connection is closed. The fix just makes the "exactly one of finished/timed-out" invariant hold on the error path too.
- `SqlConnectorDriver.scala:170`: the scaladoc "Query timeout is set to 30 seconds" now describes the whole-read deadline (`SourceReadLimits.SqlReadTimeoutSeconds`, timer plus per-row check). Name the constant instead of the literal.
- `SqlReadShapesSpec.scala`: the test name "The boundary shapes (provisional sizes)" and the scaladoc "B1/B2 sizes are provisional until the AFTER fit" are stale. The sizes are now the authoritative AFTER fit.
- `FakeStreamingJdbc.scala:30-87`: `java.lang.Boolean`/`java.lang.Long` are qualified to disambiguate them from `scala.Boolean`/`scala.Long`. That is acceptable, but an aliased import (`import java.lang.{Boolean => JBoolean, Long => JLong}`) would follow the letter of the rule.
- `backend/project/test-suite-weights.tsv` has no rows for the new suites (`SqlRowReaderSpec`, `SqlReadLimitSpec`, `SqlReadShapesSpec`, `SqlReadLimitMessagesSpec`, `SqlSourceReadLimitEngineSpec`), so CI sharding gives them the median weight. `SqlReadShapesSpec` reads several 25,000-row shapes. Consider adding measured weights.
