## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63; the planning artifacts are untracked in the change dir.
My probe and bytecode listings are in the main checkout's `.concertino/scratch/HEL-1963/skeptic6/`
(`DeadlineProbe.java`, `deadline-probe.txt`, `deadline-probe-rerun.txt`, `pgconn.txt`, `qeca.txt`, `myconn.txt`,
`mysess.txt`, `rrs.txt`). The probe ran twice against the lane DB `helio_hel1963` with pgjdbc 42.7.13, and both
runs gave the same result.

### Round-5 change request: status

| Item | Status |
|------|--------|
| CR 1 (a) whole-read bound on both dialects, constant in the limits object, outcome named | Addressed in text. D2a adds one timer per read that calls `conn.abort` at the deadline, a CAS guard, a per-row check, `SqlReadTimeoutSeconds` in `SqlReadLimits`/`SourceReadLimits`, and the generic "SQL execution failed" result. The Non-Goals line was amended, and a spec requirement was added. |
| CR 1 (b) red test, mutation, MariaDB check | Present, but the planned test does not exercise the mechanism that matters (finding 1 below). |
| CR 1 (c) connection discarded after a deadline refusal | Addressed in text for the timer path. The per-row path is not covered (finding 2). |

### What I verified (with evidence)

- **The abort mechanism works on both drivers and takes no lock that a blocked reader holds.**
  - pgjdbc 42.7.13: `PgConnection.abort(Executor)` → `AbortCommand.run` → `QueryExecutorBase.abort` →
    `QueryExecutorCloseAction.abort`. This is a CAS on the `pgStream` field followed by `Socket.close()`, with no
    monitor or lock (`pgconn.txt:3396-3419, 2444-2449`, `qeca.txt`).
  - Connector/J 8.3.0: `ConnectionImpl.abort` → `abortInternal` → `NativeSession.forceClose`. That method closes the
    socket (`NetworkResources.forceClose`, no monitor) before it takes the session monitor for the cancel timer
    (`myconn.txt:5967-5989, 1009-1014`, `mysess.txt:167-208`).
  - `ReadAheadInputStream.close` is not `synchronized`, although its `read` is. So a direct-executor abort on the
    shared timer thread cannot be blocked behind a reader stuck in a read.
  - Live (pgjdbc): a scheduled `conn.abort(Runnable::run)` at 2 s ends the read at 2.00 s with SQLSTATE `08006`, and the
    connection is closed. Class 08 is already a poisoning state in `SqlPooledAccess.poisonsConnection`.
- **The CAS race design is sound.** The timer aborts only on RUNNING→TIMED_OUT. The reader's `finally` does
  RUNNING→FINISHED and then cancels the task. The pool is PostgreSQL-only (`SqlPooledAccess` scaladoc), and
  `giveBack` closes a connection whose reset fails. So even a mis-ordered exit cannot return an aborted connection to
  the idle deque.
- **New finding 1: the planned red test passes without the timer.** In `deadline-probe.txt` the deadline is 2 s and
  the fetch size is 500:
  - `EVEN per-row-check only` uses D2a's own test query (every batch inside the deadline). It ends at 2.04 s with
    **no timer at all**. The per-row `nanoTime` check alone satisfies the D2a red spec, the task 2.1 assertion and the
    mutation "drop the whole-read deadline" (unless the mutation removes both halves).
  - `STALL per-row-check only` uses a query whose row 501 sleeps 15 s inside the second fetch. It runs 15.02 s: the
    per-row check cannot run while the thread is blocked inside a fetch.
  - `STALL per-row + scheduled abort` stops at 2.00 s.
  - Round 5 named this blocked-fetch case: "a stalled server mid-result", a slow function per row, a slow view. Only
    the scheduled abort bounds it, and no planned test or mutation fails when the abort is missing or broken. The
    MariaDB check in task 1.3 has the same flaw if its slow query streams rows steadily.
- **New finding 2: the per-row deadline exit has no stated cleanup path.**
  - D2a says the per-row check "stops" the read but does not say it takes the CAS to TIMED_OUT and D3's abort-first
    cleanup. D3 and D5 say "either refusal", meaning the fetch limit and the budget.
  - If the per-row exit just throws, the reader's `finally` moves the state to FINISHED and cancels the timer. Then
    `Try(rs.close())` runs on a Connector/J streaming result, and `ResultsetRowsStreaming.close` drains the result by
    calling `next()` until null (`rrs.txt:96-126`). For a slow streamed query that drain runs as long as the server
    keeps producing rows, with no deadline. That brings round 5's defect back on MySQL, through the very path D2a
    added.
  - On PostgreSQL the per-row exit leaves the connection open (`closed=false` in the probe). Whether it is discarded
    then depends on the exception type, which is finding 3.
- **New finding 3: the deadline's exception type is ambiguous.**
  - D2a says the result is the generic "SQL execution failed" and that `poisonsConnection` "treats the deadline the
    same as the other refusals".
  - D5 says `fetchPooled` turns a `SqlReadLimitException` into a named `SourceReadLimitException`.
  - An implementer who reuses `SqlReadLimitException` for the deadline, which is the natural way to get the poisoning,
    produces `Source "x": ...` as a source limit error on runs, not today's timeout outcome. The design does not name
    the type or its `fetchPooled` mapping.
- **The rest of the design still holds.** D1, D2's fixed 500-row batch and refusal rule, D3's packet argument and stop
  rules, D4's fit and the provisional/authoritative split, D5's mapping, D6's shapes and D7/D8 are unchanged from the
  versions rounds 4 and 5 checked. The only edits since round 5 are D2a, the Non-Goals line,
  `SqlReadTimeoutSeconds` in the D4 limits list, the spec requirement and the task 1.3/2.1/2.2/3.1 additions. There is
  no TODO, TBD or deferred decision. The spec delta covers AC1-AC3 plus the time-limit requirement.

### Verdict: REFUTE

The mechanism is right. The gaps are in how its load-bearing half is proven and in one exit path. All three revisions
are small text and test changes inside D2a and tasks 1.3, 2.1, 2.2 and 3.1, and none reopens an earlier decision.

### Change Requests

1. **Prove the scheduled abort on its own.** (D2a Tests, tasks 2.1, 2.2, 1.3)
   - Add a red spec in which a LATER fetch blocks past the deadline, so only the timer can end it. Example:
     `select g, (select 1 from pg_sleep(case when g = 501 then 15 else 0 end)) from generate_series(1, 1000) g`, fetch
     size 500, injected deadline 2 s.
   - The spec asserts the read fails with "SQL execution failed" at about the deadline, well under the stall, and that
     the connection is discarded.
   - Split the task 2.2 mutation in two: "drop the scheduled abort, keep the per-row check" (this new spec goes red),
     and "drop the per-row check".
   - In task 1.3, the MariaDB deadline check must use a stalled row mid-stream, e.g. `IF(seq = 101, SLEEP(15), 0)` over
     a sequence, not only a steadily slow stream. Its wall time must be measured through the cleanup.
   - Evidence: `skeptic6/deadline-probe.txt`. EVEN with the per-row check only stops at 2.04 s; STALL with the per-row
     check only runs 15.02 s; STALL with the abort stops at 2.00 s.
2. **Route every deadline exit through one path.** (D2a, D3 cleanup)
   - State that a deadline hit by the per-row check does the same RUNNING→TIMED_OUT CAS and then D3's abort-first
     cleanup before `rs.close()`, exactly as a timer hit does.
   - D3/D5's "either refusal" becomes "any refusal or deadline".
   - The reason: Connector/J's streaming `close()` drains the remaining rows (`skeptic6/rrs.txt:96-126`), so a per-row
     exit that closes without aborting lifts the bound on MySQL.
   - Add a CI-checkable assertion. Either run the per-row path against embedded PostgreSQL and show the connection is
     aborted (`isClosed`) after a per-row deadline exit, or cover it with a fake-connection unit test that records
     abort-before-close order.
3. **Name the deadline's failure type and mapping.** (D2a, D5, task 3.3)
   - The deadline is NOT a `SqlReadLimitException`. Name the type, e.g. a distinct `SqlReadDeadlineException`, or
     state that the reader rethrows the driver's `08006` after a TIMED_OUT state.
   - `poisonsConnection` recognises it.
   - `failureMessage` maps it to "SQL execution failed".
   - `fetchPooled` returns `Left("SQL execution failed")` for it, as for a timeout today, never a named
     `SourceReadLimitException`. A task 2.1 assertion pins this for `fetchPooled`.

### Non-blocking notes

- PostgreSQL sources may connect over TLS (no `sslmode` is set, so pgjdbc defaults to `prefer`). `SSLSocket.close()`
  from the timer thread while another thread reads is expected to unblock the reader, but the probe was plaintext. If
  the executor can add a TLS variant cheaply, it is worth one line in the transcript.
- The setup statements that run before the deadline is armed (`SqlDriverSendCheck`, `SqlSessionModeReader.read`,
  `SqlReadOnlyTxn.begin`) and the pooled release (`rollback`, `DISCARD ALL`) still have no time bound. That was also
  true before this change, so it is not a regression.

### Gate-defect check (CON-160)

No report I read discloses unsound evidence mtimes, and no conclusion here rests on mtime ordering. The evidence is
bytecode listings and a probe transcript with its own timings, reproduced in a second run.
