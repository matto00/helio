## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed: `000886961...139e61cdb`, with most weight on `d3326a4c5..139e61cdb`, and the two files not committed yet (`evaluation-3.md`, the shorter `skeptic-final-1.md`). "The private note" is
`skeptic-final-2-private.md` in the run's private evidence.

### What I verified (with evidence)

1. **No way round the checked socket.** `SqlConnectorDriver.connect` is the only place that opens a source's connection: direct and pooled reads, schema read, preview, connection test, syncs and their
   save-time probe end there. Read in the driver (42.7.15): `enableSSL`, `MakeSSL`, its reconnects, the fallbacks and the cancel connection take their stream from the same factory, which makes only
   `PgCheckedSocket`. Both TLS factories refuse any other socket. A cancel's socket has a holder of its own, so it is never taken for the connection's.
2. **Nothing beyond the plan.** Each new file answers D1 to D4. No file is over 400 lines. `SqlRowReader.scala` is untouched.
3. **The ASCII price (D3) is an upper bound.** Measured through the whole reader, with a sync's own per-row count: 12 kinds of large ASCII cell allocate their cell, their price and the read buffer, no more. Number, date, boolean and
   bit columns cannot reach the mark, and the column's type follows from its id alone. Private note, item 2 b.
4. **The charge.** Followed `RowsAccount` and `RowsHold` through charge, refund, settle and close: for sources that are not PostgreSQL the sum is the same as on main. `SqlClaimedRead` and `SqlSyncRead`
   attach the account around each statement and detach in a `finally`. The pool is at zero after every read of my probes.
5. **What a pooled connection keeps.** `giveBack` asks after the rollback and the reset. My probe, plain and over TLS: settings that arrive with the reset on return, with the reset on borrow, or with a query's
   own error each close the connection afterwards, and the read keeps its answer. A connection over the limit on borrow is replaced before the read. Ordinary ones stay pooled. Private note, item 2 c.
6. **Nothing accepted before is refused.** 44 queries over the ordinary PostgreSQL types, with their longest and most extreme values, twice over one pooled source, give the same rows or the same message as the
   plain driver. The one difference is a batch over the fetch limit, which my reference connection did not have set; it gives the existing message. Private note, item 2 a.
7. **Changed tests.** `SqlConnectorGuardSpec` has exactly the cases the owner agreed to; the write-through case is split and keeps its check of the server's state. `SqlTlsSpec` and `SqlRowReaderSpec` have one
   assertion each. `removed-tests.json` matches. No other guard, permission or TLS test changed.

Requests of `skeptic-final-1.md`: #1 resolved (point 5, and the new cases in `PgAnswerRoomSpec`). #2 resolved for the lines it named.

Acceptance criteria: an answer that does not add up or is over its limits ends with an existing error (`PgAnswerStreamSpec`, `PgAnswerServerSpec`); before and after login, plain and TLS (the same spec, three transports);
a connection test has its own limit (the same spec); driver 42.7.15 (`build.sbt`); ordinary sources as before (`PgAnswerPostgresSpec`, `SqlSync*`, point 6). The four "must not" lines hold. For the speed I read the run's
recorded measurements and did not repeat them.

### Gates

- On a detached copy of `139e61cdb`, removed again: `PgAnswer*`, `PgChecked*`, `PgStatement*`, `RowsAccount*`, `SourceRows*`, `SqlSync*`, `SqlConnectorGuard*`, `SqlTls*`, `SqlRowReader*`, `SqlConnectionPool*`,
  `SqlOpenConnection*`, `SqlConnectDeadline*`, `EmptyCluster*` and `ServerClasspathLinkage*` specs: 592 passed, 0 failed, 16 canceled (gated measurements). My own probes ran apart from them.
- `check:scala-quality`, `check:test-rules`, `check:openspec`: pass. The frontend gates do not apply.
- `backend-test` and the gate spot check were **not** run, as instructed. The full suite has not run on this code; it runs after this verdict, and it must pass before the merge.

### Verdict: CONFIRM

The code ships once the full suite has passed on it.

### Before the first push

- Shorten some wording in the earlier review reports.

### Non-blocking notes

- Two small remarks with nothing to do now: private note, item 3.
