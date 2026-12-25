## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `d398d6561446ca3c7d00fd19c2314d32dede6811`, change dir untracked. This round is by reading: Helio's code, its specs and the
driver sources (pgjdbc 42.7.13, Connector/J 8.3.0). I ran no probe of my own.

### What I verified (with evidence)

- **Prior reports:** `prior-reports.sh` printed `READY count=0`. `openspec validate --strict`: valid.
- **One place opens connections.** The only source-side `getConnection` in main is the default argument of `SqlConnectorDriver.connect`,
  so registering there covers pooled and unpooled connections, inference, preview and the test.
- **Can a step cut a working query?** Not in the design. The query and fetches run only in `SqlRowReader`, between the setup step and the
  close step. A finished step cannot fire later (compare-and-set). Every way an expired step can end leads to "not reused": the setup
  exception is in `poisonsConnection`, a close expiry makes the reader `kill` inline, a return expiry is not kept.
- **Steps that wait on the server.** mysql: `sql_mode`, `set session transaction read only`, the flag, `SET net_write_timeout`
  (`ResultsetRowsStreaming.close`), `rollback`, and the second rollback inside `ConnectionImpl.realClose`. postgresql: `ROLLBACK`,
  `DISCARD ALL`, `Terminate`. All are in D3's table. pgjdbc sends nothing for `setReadOnly`, `isClosed`, `nativeSQL`, `createQuery`.
- **`kill`.** pgjdbc's `abort` is a no-op once `close()` has cleared its stream (`QueryExecutorCloseAction`), so the raw close is needed.
  Connector/J's `abort` takes no connection mutex.
- **Map.** Neither driver's connection overrides `equals`/`hashCode`. The specs' proxies return a usable `hashCode`.
- **Egress guard.** The factories change only which holder gets the socket. Address, predicate, port check and pin map stay.
- **Claim.** `claimedRead` settles when the blocking body ends, and a step runs its body on the calling thread. Holds in the design; not
  proved by the plan (request 4).
- **Cancel.** pgjdbc makes one `createSocket()` per cancel. Connector/J makes one factory call per cancel and does not retry
  (`CancelQueryTaskImpl`, `NativeSession.connect`).

### Stated selection criterion

none stated. (The nearest is the Context's reason for the raw close: "Closing the RAW socket ends a blocked step at once on both.
`conn.abort` over TLS does not return while a write is blocked".)

### Verdict: REFUTE

The mechanism is sound and I found no production step left without a limit. One decision contradicts an existing spec that must stay
green, and several planned proofs cannot go red as written.

### Change Requests

1. **D5 replaces a deadline that is already running, which breaks an existing spec.** D5: the probe "starts one `SqlConnectDeadline` of
   `connectLimit`" and opens the connection under it. `connect` and `SqlPooledAccess` both use `SqlConnectDeadline.current.getOrElse(...)`.
   `SqlConnectDeadlineLookupLoginSpec` "end an LDAP SASL login whose key takes longer than the limit" calls `SqlConnectionProbe.test` inside
   `SqlConnectDeadline.run(SqlConnectDeadline(500.millis, pools))` with default caps. Under D5 as written the inner 15 s deadline with the
   default pools wins, the injected `pools.ldap` is never used, and `helperFree shouldBe None` fails. P5 says that spec stays green unedited.
   Required: D5 says the probe joins the deadline already running on its thread, else starts one.

2. **P5: name the two specs that may be edited.** "The two specs that pin wording or behaviour this change alters on purpose may be edited"
   names neither, so the executor can choose any two. I could not identify them; the only conflict I found is request 1, which is a
   design fault and not a reason to edit. Required: name file, case, and old and new expectation, or drop the exception.

3. **Planned proofs that cannot go red.** Fix the case or the mutation:
   - a. *"A limit per address"* (P1 "a mysql cancel with two silent addresses shares one limit"). The factory loop is
     `while (this.rawSocket == null && it.hasNext)`: an address that ACCEPTS and stays silent ends the loop, so the second is never tried
     and a per-address limit gives the same time. `SqlGateProxy` accepts. The case needs addresses whose TCP connect never completes on the
     cancel (as `SqlBlackHole` does), while the first connection to the same port succeeded.
   - b. *"The probe's query timeout put back."* Limits are 0.3 to 1 s. `setQueryTimeout` takes whole seconds and the step starts before the
     statement, so with 10, or even 1, the step always wins and no second connection is opened. Either use a step limit clearly above 1 s
     with a mutation of `setQueryTimeout(1)`, or assert on a recording statement that the probe sets no query timeout.
   - c. *"Its time not counted"* (borrow reset). In P1's case the new connection opens at once, so the total is the reset time whether or not
     it is counted. Add: idle connection silent AND every later connection silent; the read fails at the one open limit, not at that limit
     plus the reset.
   - d. *"`isKilled` ignored together with the poison case."* On a pooled postgresql connection the setup and result close send nothing, and
     a killed connection fails the return reset anyway, so it is discarded even with both ignored. Name a unit case whose fake would still
     pass the reset after a kill, or drop the mutation and say it is defence in depth.
   - e. *"Each row of D3's table without its step", row "`SqlDriverCall.close` everywhere".* No P1 or P2 case reaches a blocked close outside
     another step (pgjdbc's close does not wait for an answer). Add a unit case: a connection whose `close` blocks until it is aborted,
     through the pool's sweep or eviction.

4. **C4 has no proof.** "Capacity is never released by a timer" is a standing constraint and D2 promises it, but no P1 to P4 item tests it
   for steps ("claim back" shows only the end state). `SqlHelperPool.within` makes the wrong version easy to write. Add a guard: a step whose
   driver call returns only some time after the limit still holds the thread and the claim until it returns; and the P4 mutation (the
   caller let go at the limit) that reddens it.

5. **The cancel: one false scenario and one loose rule.**
   - The spec's "the cancel connection is closed within 10 seconds and the statement ends" is not true in general. When the cancel fails, the
     original statement goes on until the server answers it (Connector/J only stores `caughtWhileCancelling`; pgjdbc ignores the
     `IOException`). Say that the statement no longer waits for the cancel connection. In P1 the statement must be one that ends by itself,
     as in `SqlDriverErrorCancelSpec` (`pg_sleep(3)`, `stallCap = 3.seconds`), or the case waits on the query and not on the cancel.
   - D7's `opening()` returns "the holder itself while its connect runs, else a new" one. After a FAILED or EXPIRED connect that is a fresh
     holder that admits sockets, where today `hold` still refuses after an expiry. I found no driver path that does this now, but the spec
     says "no further connection SHALL be opened for that attempt". Required: a new holder only after a connect that SUCCEEDED.

### Non-blocking notes

- D7 does not say where the cancel's holder is recorded so that the login classes can find it by property set (`pins` maps to the
  original `ConnectTarget`). Also, `protocol` is private in Connector/J's LDAP class and not stored at all by its Kerberos class, so both
  subclasses must capture it in `init(prot, cbh)`.
- P1's TLS case: a small query does not block on loopback (HEL-2256 measured this). Say that the proxy sets a small receive buffer on its
  listening socket before it accepts.
- A read whose cancel wins the race ends within 40 s (D7 says so). The spec text says the query keeps its own limit; add the 10 s there.
- D4's "a read's open phase stays within 30 s or 15 s in all" leaves out the closes of other expired connections that
  `poolFor`/`takeIdle` run on the borrowing thread, each with its own 10 s. pgjdbc's close only writes a few bytes, so this is wording.
