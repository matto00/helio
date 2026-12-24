## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at 64907848335306dd1e8e8c8b78570093a48bb73d, with the change directory untracked and nothing implemented.

The approach (one abortable, exclusively owned connection per request, address-keyed reuse kept) is sound. Two statements the
design rests on are false in Pekko HTTP 1.1.0. Both were measured, and each would ship a defect if built as written. Both have
small fixes.

### What I verified (with evidence)

Probe: a standalone program on the pekko 1.1.3 / pekko-http 1.1.0 jars the build uses. It builds a D1 lane
(`maxConnections = 1`, pinned transport wrapped in one `SharedKillSwitch`, 10 s connect, 30 s idle, 4 s keep-alive) against raw
loopback socket servers. Source and full output: `/home/matt/Development/helio/.concertino/scratch/HEL-2253/skeptic-design-1/`
(`Probe.scala`, `run2.txt`, `run3.txt`).

- **Abort isolation (D1): holds.** `RESULT isolation: aborted=Failure(java.lang.Exception: deadline) neighbour=Success(30)`, two
  lanes to one address, one aborted while both bodies arrive.
- **Reuse after a clean read (D1): holds.** 300 back-to-back POSTs on one lane: `full-read: ok=300 failed=Map() accepted=1`.
- **"No connection can open" after an abort (D3): FALSE.** Silent server, GET, abort at 1 s. The pool's own retries of an idempotent
  request keep opening real TCP connections to the server. Repeated runs: 3 and 4 accepts, plus 4 in an earlier run.
  ```
  [  1127] abort
  [  1135]   server: accepted #2
  [  1291]   server: accepted #3
  [  1692]   server: accepted #4
  RESULT refuse=false accepted=4 connectTo=1 transportsOpened=6 ended=6
  ```
  Cause (`TcpStages.scala`): the TCP stage sends `Connect` to the IO manager as it starts, although the already-aborted kill switch
  fails the stream at once. `connectTo=1` matters too: the pool calls `ClientTransport.connectTo` once and materializes the returned
  flow once per connection, so a check in the body of `connectTo` does nothing (my first run tried it: 5 accepts). A check made when
  the flow is materialized works: `refuse=true accepted=1 transportsOpened=1`.
- **Giving a lane back after a cancelled body (D1, D3, Risks bullet 1): FALSE that the next request "waits for Pekko's slot to
  reconnect".** A cancelled entity completes the slot's termination promise as a success (`StreamUtils`, `postStop`), so the slot is
  idle, and takes the next request, before it learns that the connection is closing. A POST is not retried, so it fails:
  ```
  maxConnections=1  gap=0ms, cancel-long-body:       ok=191 failed=Map(NoMoreElementsNeeded$ -> 109)
  maxConnections=1  gap=0ms, cancel-small-remaining: ok=189 failed=Map(NoMoreElementsNeeded$ -> 111)
  maxConnections=16 gap=0ms, cancel-long-body:       ok=299 failed=Map(NoMoreElementsNeeded$ -> 1)
  maxConnections=16 gap=0ms, cancel-small-remaining: ok=300 failed=Map()
  ```
  The earlier run gave 116 and 105 of 300. About 36% fail on a lane against about 0% on today's 16-connection pool, so this is a
  regression caused by the design, and it hits the most-recently-used rule hardest: the lane just cancelled is the next one handed
  out, possibly to another user's read of the same address. The window is under 1 ms (0 of 300 with a 1 ms gap).
- **Shared kill switch on a long-lived lane:** no leak. `SharedKillSwitch` unregisters each stage's listener (`TerminationSignal`).
- **"Ended" means no byte buffered (D3):** correct for both branches as far as heap goes. A refused or late TCP connection is in pull
  mode and never registered, so it reads nothing. The false part is only the claim about new connections.
- **D6 is a real defect.** `RestPagedFetch.onDeadline` completes `result` while `loop` may be inside `issue`; `limited` passes that
  same future through `withReads` to `LargeReadGate.withPermit`, which releases when it completes. An opt-in read gets
  `ReadReservations.Off`, so nothing else covers the page. `LargeReadPermits` is 1. The default path is covered: `reserved` releases
  the hold only when `send` completes.
- **Existing specs.** Read in full or by requirement: `outbound-egress-guard`, `source-read-limits`, `rest-source-rate-limit`,
  `rest-source-pagination`, `bigquery-connector`. Lanes satisfy the reuse requirement (same-address reuse, never by host name, 256
  concurrent) and nothing requires a 16-connection cap. The parse-pool wait stays outside a held unread body. No contradiction found
  with the budget, probe, or 30 s BigQuery rules.
- **60 s:** acceptable. Today's successful first attempt is bounded by 30 s idle to headers plus 30 s body; the exception is disclosed.
- **Dropped cap:** acceptable, but the stated reason is partly wrong (see notes). Pekko keys pools on host, port and settings, so a
  caller with many host names was never held to 16.
- **D7:** no other code in `backend/src/main` names the blocking-IO dispatcher, so moving the lookup there starves nothing else.
- **Owner's constraints:** no change planned to the guard, `isBlockedAddress`, the 20 s server timeout, or migrations. AC1 to AC5 are
  each covered by a task.

### Stated selection criterion
"Copying that would break the reuse requirement and drop the pool's connection retries. Instead `PinnedPoolSettingsCache` becomes a
per-ActorSystem registry of lanes" (design D1). Rejected alternatives: "a pool per read (breaks reuse across reads, HEL-1254's churn
again); marking requests in the shared pool (the transport sits below TLS and cannot see which request a connection carries)".

### Verdict: REFUTE

### Change Requests

1. **D3 and `specs/outbound-egress-guard`: an aborted lane must not open another connection.** Remove "although no connection can open"
   from D3. It is false, and as designed the change breaks its own requirement ("no retry SHALL open another") on every aborted GET that
   has not had its headers. State the mechanism: the lane is marked aborted before its switch is thrown, and its transport refuses each
   new connection once marked, decided when the flow is **materialized**, not in the body of `connectTo` (called once per pool). The
   "every connection has terminated" watch must likewise count per materialization. Add a test that counts the server's accepts for
   longer than the pool's back-off (about 3 s) after a GET's deadline, and expects no more than before the abort. Add the matching P2
   mutation (refusal removed, or moved into `connectTo`). The planned "server saw the close" assertion passes with this defect.
2. **D1, D3 and Risks bullet 1: a lane whose body was cancelled must not be handed out as idle.** Give a lane back only after its body was
   read to the end. After a cancelled entity, any error-body prefix read that cancels, an over-limit body, or an abort, drop the lane (or
   give it back only once its connection has terminated, which the D3 watch can report). Correct the Risks text. Task 2.2's
   "endless 429 body" test must send an **immediate, repeated POST** to the same address after the cancelled answer; a GET is retried by
   the pool and hides the failure, and one single POST can pass by luck. Add the P2 mutation "lane given back after a cancel".
3. **D3: say what the caller gets when an aborted exchange never ends.** D3 says the returned future completes only on the end and that
   after 5 s "capacity stays held", but not whether the caller is answered. Read literally, a single read, a connection test (answered by
   its 15 s timer today) and `fetchUrl` would hang without end, against AC2. Holding capacity does not need the caller to wait: D6 already
   separates the two for paged reads. State one rule for the other paths (recommended: answer the curated error at that 5 s mark, keep the
   slot, reservation and permit until the real end) and test it.

### Non-blocking notes
- D1's reason for dropping the cap, "reads are bounded by the slots, body pool and permits", does not hold for `fetchUrl` (up to 100 MiB
  each) or the connection test: neither takes any of the three. The decision still stands on "hosts are caller-chosen". Fix the
  sentence, and record "nothing held" for them in `outbound-clients.md`.
- "A pool with one connection" is per host and port as well: one lane used for two hosts on one address has two pools. This is harmless
  under exclusive checkout, and the termination watch must cover both, but the scaladoc should say so.
- An abort while TCP is still connecting does not cancel the kernel connect. If it completes later, the socket can stay open, unread,
  until Pekko's register timeout. No capacity problem; "the connection is really closed" is slightly late there. The blackholed-connect
  test should assert the answer and the free capacity, not the absence of a late accept.
- Include one https case that accepts TCP and never answers the TLS handshake. The spec text names TLS and P1 does not.
- On an unpaged retry the slot and body waits recur (30 s each) and do count against the total limit. The spec delta excludes only the
  waits "before the first request"; say in D5 that a later wait is capped by the total time left.
