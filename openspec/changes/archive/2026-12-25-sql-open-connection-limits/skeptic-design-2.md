## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at `d398d6561446ca3c7d00fd19c2314d32dede6811`, change dir untracked. This round is by reading: Helio's code, its specs and
fixtures, and the unpacked driver sources (pgjdbc 42.7.13, Connector/J 8.3.0). I ran no probe of my own. The measured facts in the design's
Context rest on HEL-2256's recorded measurements (`deadline-plan/skeptic-design-1.md`, "raw socket close"), which I read and did not repeat.

### What I verified (with evidence)

- **Prior reports:** `prior-reports.sh` printed `READY count=1`; read in full. `openspec validate --strict`: valid.
- **Can a step cut a query that works today?** No. The query and its fetches run only in `SqlRowReader.read`, between the setup step and the
  close step. On a successful read `loop` runs `rs.next()` to the end, so the MySQL `close()` has no rows left to drain; it only sends
  `SET net_write_timeout`. A drain can happen only on a read that has already failed. A finished step cannot fire (compare-and-set). What is
  cut is a setup or cleanup over 10 s, which AC1 asks for and the Risks section states.
- **Steps without a limit:** none found. mysql waits in `enforceMysql`, `readFlag`, `queryMysqlSqlMode`, `ResultsetRowsStreaming.close`,
  `rollbackNoChecks` and the second rollback in `realClose`. postgresql waits in `ROLLBACK`, `DISCARD ALL` and, if a write blocks, the close.
  The pool's own closes (`takeIdle`, `sweep`, `close`, `discard`, `evict`) all go through `SqlDriverCall.close`. All are in D3's table.
- **`kill`.** pgjdbc's `QueryExecutorCloseAction.abort` returns at once when `close` has already cleared the stream, and `PgConnection.abort`
  returns when `isClosed`, so the raw close is necessary. Connector/J's `abort` calls `session.forceClose()` without the connection mutex.
- **Map.** `PgConnection` has no `equals`/`hashCode`. The only hit in `ConnectionImpl.java` (lines 186 and 200) is the inner cache key, not
  the connection. The socket holds only the predicate, so the value does not keep its key alive.
- **Egress guard.** The address loop, port check, predicate, pin map and refusals stay. Only the holder that receives the socket changes. The
  two seam cancel specs use a target whose holder never ended a connect, so `opening()` gives the holder itself and they behave as today.
  `SqlConnectSocketsSpec` "leave the socket of a connect that succeeded alone" also holds: `hold` and `expire` after success do nothing.
- **Claim.** `claimedRead` settles in the `transform` after the blocking body, and a step runs its body on the calling thread. So the claim
  stays held until the driver has returned. P3 now has a guard for it and P4 its mutation.
- **D5 against the existing LDAP spec.** The probe joins the deadline on its thread, so the injected pool and 500 ms limit are used.
- **D7 login classes.** `AuthenticationLdapSaslClientPlugin` and `AuthenticationKerberosClient` both take `init(prot, cbh)`, and neither class
  is final, so both can record the protocol. The cancel thread has no target or deadline thread-local, so the lookup by property set is needed.
- **Existing specs.** No spec refers to `resumed`, to the probe's query timeout, or to a borrow reset not being counted. P5 "green without
  edits" has no conflict that I can find.
- **Spec delta.** The modified requirement keeps every scenario of the current one and adds one.

### Stated selection criterion

none stated. (The nearest is still the Context's reason for the raw close: "Closing the RAW socket ends a blocked step at once on both.
`conn.abort` over TLS does not return while a write is blocked (the server stopped reading)".)

### Prior change requests

- skeptic-design-1.md #1: "Required: D5 says the probe joins the deadline already running on its thread, else starts one." — RESOLVED (D5:
  "It joins the `SqlConnectDeadline` already running on its thread, as `connect` does, else starts one of `connectLimit`").
- skeptic-design-1.md #2: "Required: name file, case, and old and new expectation, or drop the exception." — RESOLVED (dropped. P5: "green
  without edits ... A needed edit is a finding to report, not to make"; task 3.3 agrees).
- skeptic-design-1.md #3a: "The case needs addresses whose TCP connect never completes on the cancel" — RESOLVED (P1: one `SqlBlackHole`
  listed twice, a holder whose connect succeeded, a fresh thread. `targetFor` is `private[connectors]`, so the spec can register the property
  set without connecting. With a limit per address the case takes twice as long, so the mutation goes red).
- skeptic-design-1.md #3b: "Either use a step limit clearly above 1 s with a mutation of `setQueryTimeout(1)`, or assert on a recording
  statement that the probe sets no query timeout." — RESOLVED (P2: "the probe sets no query timeout (a recording statement)").
- skeptic-design-1.md #3c: "Add: idle connection silent AND every later connection silent; the read fails at the one open limit, not at that
  limit plus the reset." — RESOLVED (P1, sixth case; the fixture can "keep every later connection silent").
- skeptic-design-1.md #3d: "Name a unit case whose fake would still pass the reset after a kill, or drop the mutation and say it is defence
  in depth." — RESOLVED (`isKilled` is gone from the design; the poison case has its own unit check in P2, which its mutation reddens).
- skeptic-design-1.md #3e: "Add a unit case: a connection whose `close` blocks until it is aborted, through the pool's sweep or eviction." —
  RESOLVED (P2: "a pool sweep over a connection whose `close` blocks until it is aborted ends").
- skeptic-design-1.md #4: "Add a guard: a step whose driver call returns only some time after the limit still holds the thread and the claim
  until it returns; and the P4 mutation (the caller let go at the limit) that reddens it." — RESOLVED (P3 last item; P4 "the caller let go at
  the limit"; also a new spec scenario).
- skeptic-design-1.md #5, first point: "Say that the statement no longer waits for the cancel connection. In P1 the statement must be one that
  ends by itself" — RESOLVED (spec scenario "The cancel connection gets no answer", D7's paragraph on a failed cancel, and P1's cancel case).
- skeptic-design-1.md #5, second point: "Required: a new holder only after a connect that SUCCEEDED." — RESOLVED (D7: "the holder itself in
  every other state (running, failed, expired)"; P2 and P4 cover it).

The four non-blocking notes of round 1 are also taken up (D7's `init` and pin map, the proxy's receive buffer, the 10 s in the spec text, D4's
wording).

### Criterion drift

Unchanged: none was stated in round 1 and none is stated now. The mechanism and its reason are the same.

### Verdict: CONFIRM

The mechanism is sound, every earlier request is answered in the artifacts, and each planned proof has a case that its mutation would redden.

### Non-blocking notes

1. **Injected connections and C5.** D2 gives a connection that is not in the map a 10 s limit. Two planned cases use an injected connection
   (P2's pool sweep and P3's late driver call). If they hand it to `readOn` or a registry `opener` directly, they wait the full 10 s, which C5
   forbids. Open it through `SqlConnectorDriver.connect(..., caps, getConnection = ...)`, which registers it with the injected limit.
2. **D4 overstates one point.** "nothing that works loses time" is not true for a borrow reset that fails slowly by itself (for example after
   4 s) and is followed by a slow new connection: the reset's time was not counted before, and now it is. The spec states the new rule, so
   this is only the sentence. Put it in the PR text beside the setup and rollback risk.
3. **`kill`'s fallback.** When `abort` raises a driver error, `kill` falls back to `close`. If that `close` is `SqlDriverCall.close`, it is a
   step whose expiry calls `kill` again. For an unregistered connection whose `abort` always fails and whose `close` blocks, this repeats every
   10 s. Use a plain guarded `conn.close()` in the fallback, or let `kill` act once per connection.
4. **Login classes without a recorded limit.** When no protocol was recorded, or its property set has no pinned target, the login step should
   keep today's default limit. It must not go through `targetFor`, which refuses.
5. **Fixture work the tasks do not name.** P3's mysql "query and slow fetch longer than the limits succeed" needs a delayed good answer;
   `FakeMysqlServer`'s stall ends in an error. P1's cancel login needs a fast first login and a slow second one. Both are small additions to
   test fixtures; make them as defaulted options so that existing specs stay unedited.
