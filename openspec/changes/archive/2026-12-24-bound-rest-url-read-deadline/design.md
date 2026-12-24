## Context

See proposal.md. Ground truth on 649078483: `RestRequestIssuer.send`, `RestRequestIssuer.runTest` and
`ContentSourceSupport.fetchUrl` each call `Http().singleRequest(request, settings = pinnedPoolSettings(addr))`. Only the
body is timed (30 s). Pekko has no per-request client timeout and `singleRequest` cannot be cancelled before headers. The
pinned pool has a 10 s connect timeout, 30 s idle timeout, 5 retries of idempotent requests and 16 connections, and is
shared by every request to an address. `openspec/specs/outbound-egress-guard` REQUIRES cross-request connection reuse
keyed on the validated address (HEL-1254, `PinnedPoolReuseSpec`).

## Goals / Non-Goals

**Goals:** AC1 to AC5 of ticket.md. **Non-Goals:** proposal.md's list.

## Decisions

**D1 Keep the pool, make each request own its connection ("lane").** HEL-568 used one new connection per request with no
pool. Copying that would break the reuse requirement and drop the pool's connection retries. Instead `PinnedPoolSettingsCache`
becomes a per-ActorSystem registry of lanes, still keyed by validated `InetAddress`. A lane is a `ConnectionPoolSettings`
equal to today's except `maxConnections = 1`, whose transport is today's `pinnedTransport(addr)` wrapped with that lane's
own `SharedKillSwitch`. A request checks a lane out exclusively (most recently used idle one for the address, else a new
one) and sends through `Http().singleRequest(request, settings = lane.settings)`. Pekko also keys pools on host and port,
so a lane used for two hosts of one address can hold an idle connection to the first while the second is in use.
- **Give back only after a body read to its end** (a strict entity counts), before the caller's result completes. After a
  cancelled entity (a non-2xx prefix that stopped early, an over-limit body, an unread 429 body), any failure or an abort,
  the lane is DROPPED: Pekko marks the slot idle under 1 ms before it learns the connection is closing, and a POST sent
  in that window fails and is not retried (measured, skeptic-design-1: 36% of immediate POSTs). Dropping a lane, for any
  reason, marks it and throws its switch (D3), so all its connections close at once and nothing waits for an idle timeout
  (measured, skeptic-design-2: otherwise a refused connect answered at 4.5 s because of the other host's idle connection).
- Sequential requests (pages, retries, reads) reuse a connection as today. The pool's retries, connect, idle and 4 s
  keep-alive settings and the pinning are unchanged: a lane only ever connects to its address.
- Aborting a lane closes only that request's connection.
- The 16-connection cap per destination goes. It was never a server-wide bound (pools are keyed by host and hosts are
  caller-chosen), and with it one slow read could queue others to the same host.
- Idle lanes are bounded as the cache is now (256 in total, cleared on overflow; Pekko shuts an unused pool after 30 s).

Rejected: a pool per read (breaks reuse across reads, HEL-1254's churn again); marking requests in the shared pool (the
transport sits below TLS and cannot see which request a connection carries).

**D2 One shared abort.** The kill-switch transport wrapper moves out of `GuardedObjectFetch` into one place both use.
`GuardedObjectFetch` keeps its behaviour and its specs unchanged.

**D3 `PinnedExchange` (new, next to the lane registry) is the only sender for REST and `fetchUrl`.** It takes the
request, the validated address, a timeout and a `read: HttpResponse => Future[A]` that fully reads or cancels the entity
(never a background drain: the 429/503 `discardEntityBytes` becomes a cancel). It returns TWO futures: `answer` and `ended`.
- **Abort.** At `timeout` the lane is first marked aborted, then its switch is thrown. Without the mark the pool's own
  retries of a GET keep opening TCP connections after the abort (measured: 3 to 4 accepts). The transport refuses every
  connection of a marked lane, decided when its flow is MATERIALIZED: the pool calls `connectTo` once and materializes the
  flow per connection, so a check in the body of `connectTo` does nothing.
- **`ended`.** Headers had arrived: when `read`'s future has completed (the aborted entity stream fails it). Headers had
  not arrived: when every connection the lane opened has terminated (watched per materialization). It does not wait for
  `singleRequest`'s own future, which still walks the pool's retry back-off (about 4 s). A response that turns up late is
  cancelled unread.
- **`answer`.** Completes with `ended`; after an abort it is the typed `DeadlinePassed`. If the exchange, aborted or
  failed, has not ended 5 s after its deadline, `answer` completes with `DeadlinePassed` anyway and an ERROR is logged, so
  no caller hangs; `ended` stays open and the capacity stays held. Capacity is therefore never released on a timer. The
  deadline and the 5 s mark are cancelled only when `ended` completes, never when `singleRequest` alone has failed.
Everything after the body is in (count, parse reservation, parse) runs outside the exchange, so it neither holds the lane
nor is cut by the deadline.

**D4 The numbers.** A single request gets 60 s for lookup, connect, headers and body, pool retries included. That is the
sum of the two 30 s bounds a read can legitimately use today (headers under the idle timeout, then body), so a read that
succeeds today on its first attempt keeps succeeding (except one that also spends most of the 10 s connect timeout).
30 s, the house total for SQL and BigQuery, was rejected because it would silently break slow scheduled sources.
- single reads (preview, infer, create, dry run, ephemeral): 60 s;
- unpaged run read: each attempt at most 60 s, and 60 s plus the source's `maxWaitSeconds` (default 60, max 120) in
  total, retry waits included, so HEL-597's allowance still fits. When the limit is what refuses a wait or an attempt,
  the message says "read time limit" instead of "paging time budget"; paged messages are unchanged;
- paged read: the existing 120 s budget; each page or probe at most min(60 s, time left);
- connection test: the existing 15 s, same `timeoutMessage`. It holds no capacity, so it answers at its deadline without
  the 5 s wait (15 + 5 s would meet the server's own 20 s timeout) while the abort proceeds;
- `fetchUrl`: 60 s;
- BigQuery: its own remaining time (30 s total), passed to the same issuer as it is now, so its request is aborted then.

A single or unpaged read past its deadline gets today's "Request failed"; a paged one today's budget error.

**D5 Waits for shared capacity keep their own bounds.** `bodyTimeout` today is both the body timeout and the bound of the
slot, body and parse waits. They separate: waits keep exactly today's bound (30 s for a single or unpaged read, time left
for a paged one). The first request's wait for slot and body reservation does not count against a single or unpaged read's
time (it does count against the paged budget, as `source-read-limits` says). A retry's wait counts, and is also capped by
the read's time left. An unpaged read's parse wait, the first request's included, is also capped by the read's time left.

**D6 Capacity outlives the answer when it must.** `RestPagedFetch` answers at 120 s from its timer while the loop may
still be in a request, and `LargeReadGate.withPermit` releases on that answer: AC3 is broken today for opt-in paged
reads. The answer stays immediate. The permit is released when the answer, the paging loop and every exchange of the read
have ended. A page's slot and body reservation keep today's release points (the parse reservation granted, or the page's
outcome known); that its exchange has ended is one more condition, never a replacement, so a body waiting for the parse
pool stays reserved. One mechanism serves paged and single reads
(the read registers its `ended` futures; the gate and `reserved` wait on them, the caller does not). In the ordinary case
all of them are already complete when the answer is.

**D7 The host lookup is inside the deadline.** `validateAndResolve` runs `InetAddress.getAllByName` on a server
dispatcher thread today, once per request, with the opt-in permit held. For REST and `fetchUrl` it moves to Pekko's
default blocking-IO dispatcher (nothing else in the backend names it) and the wait for it is bounded by the request's
time; time used counts. A lookup cannot be aborted: when the deadline passes, the caller is answered and all capacity is
released (no connection exists, no byte can be buffered); only one blocking-IO thread stays busy until the OS resolver
gives up, and its late answer is dropped, so no connection is ever opened. The check itself, its order (guard, then the
same-origin check, then reservations, then connect) and its messages are unchanged. Other callers of the guard are not
touched.

**D8 Scope of the client list.** `outbound-clients.md` in this change lists every outbound client (Pekko HTTP and not),
with file and line, who chooses the host, what bounds connect/headers/body today, what is held, and gap yes/no.
`fetchUrl` and the connection test hold no slot, reservation or permit; the list says so.

## Risks / Trade-offs

- [More connections to one destination under a burst] see D1; `PinnedPoolReuseSpec`'s 40-parallel case stays green.
- [Less reuse after error answers] a cancelled body costs the next request a new connection; today the pool closes that
  connection too.
- [Abort while TCP is still connecting] the kernel connect is not cancelled and a socket may complete late; it is never
  read, holds no capacity and Pekko drops it. Tests assert the answer and the free capacity there, not the accept count.
- [Blocking-IO pool full of slow lookups] lookups queue for its 16 threads inside their own deadline; before, they blocked the server's
  default dispatcher, which is worse.
- [HEL-1997] unchanged: an interactive read past 20 s is still answered 503 by the server. The read behind it now ends by
  60 s instead of running on.

## Proof plan

P1 red first, on unchanged production code, full output kept: silent server, trickled headers, trickled body, for each of
single REST GET, POST, opt-in REST read, paged read, connection test, `fetchUrl`; plus one https server that accepts TCP
and never answers the handshake. Deadlines are injected (1 to 3 s). Where no seam exists on main the red test bounds
itself with a short await. Each asserts the error text, the time, that the server saw the connection close
(`StallingServer.clientClosedWithin`), and that slot, body pool and permit are free. For a GET, the server's accept count
is watched for 5 s after the deadline (longer than the pool's back-off) and does not grow.
P2 mutations, each red: abort replaced by a timer-only answer; the aborted mark removed, or checked in the body of
`connectTo`; permit released on the paged answer; hold released at the deadline before the exchange ended; a lane given
back after a cancel (seen by repeated immediate POSTs, since a GET is retried and hides it); lanes shared by two requests;
lanes keyed by host name; pinned transport dropped; deadline started at headers; per-attempt instead of per-read limit
over 429 retries; no answer at the 5 s mark; lookup back on the caller's thread without a bound.
P3 unchanged and green without edits: `PinnedPoolReuseSpec`, `ContentSourceSupportSpec`, `RestConnectorEgressGuardSpec`,
`RestRateLimitRetrySpec`, `RestPagedFetchDeadlineSpec`, `RestApiConnectorDriver*Spec`, `DefaultRead*Spec`,
`GuardedObjectFetch*Spec`, `BigQueryRead*Spec`, `RestPagingEarlyStopSpec`, `ConnectionTestFailureWireSpec`,
`DataSourceRoutesConnectionTestErrorsSpec`, `LargeReadGateSpec`, `CsvUrlFetchSpec`. A needed edit to one of these is a
finding to report, not a fixture fix.
P4 one spec changes on purpose: `ConnectionTestLateBodySpec`. Its premise (a response arriving after the test's deadline
has its endless body cancelled) goes away, because the connection is now closed at the deadline and the late response
never arrives (measured, skeptic-design-2). Its message assertion stays; its body assertion becomes the stronger one that
a `StallingServer` sees the connection close shortly after the 200 ms deadline. D3's cancel of a response that still
races the abort is covered by a unit test of `PinnedExchange` that delivers a response after the abort.

## Planner Notes

- Self-approved: the 60 s value and the unpaged total (D4), lanes (D1), the lookup inside the deadline (D7), dropping the
  16-connection cap (D1). No new dependency, no API change.
- `RestApiConnectorDriver.scala` is 391 lines: any growth past 400 is split in this change.
- The gate-chain is not touched.
